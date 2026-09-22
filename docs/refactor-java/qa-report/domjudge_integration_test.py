#!/usr/bin/env python3
"""DOMjudge 集成全流程测试：Java(8801) vs Python(8800) 对照 — 推送/校验/成绩板/清理

前置条件:
  - DOMjudge 9.0.0 运行于 http://127.0.0.1:12345 (admin: 见 /home/ubuntu/domjudge/data/passwords)
  - Java 重构版运行于 :8801 (contesthelper_test 库)
  - 旧版 Python 运行于 :8800 (容器内 SQLite)
"""
import json, sys, time, urllib.request, urllib.error

PY = "http://127.0.0.1:8800"
JV = "http://127.0.0.1:8801"
TS = str(int(time.time()))
ADMIN_PWD = "Wz1bMs4jdN1E8iKC"  # DOMjudge initial admin password
BASE_URL = "http://127.0.0.1:12345"   # Java（本机）直连 DOMjudge
PY_BASE_URL = "http://172.17.0.1:12345"  # Python（容器内）经 docker 网关访问宿主机 DOMjudge
results = []


def req(base, method, path, body=None, raw_body=False, ctype="application/json"):
    url = base + path
    data = None
    hdrs = {"Accept": "application/json"}
    if body is not None:
        if raw_body:
            data = body
            hdrs["Content-Type"] = ctype
        else:
            data = json.dumps(body).encode()
            hdrs["Content-Type"] = "application/json"
    r = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        resp = urllib.request.urlopen(r, timeout=60)
        return resp.status, resp.read(), dict(resp.headers)
    except urllib.error.HTTPError as e:
        return e.code, e.read(), dict(e.headers)
    except Exception as e:
        return -1, str(e).encode(), {}


def j(body):
    try:
        return json.loads(body)
    except Exception:
        return {"_raw": body.decode(errors="replace")[:300]}


def record(name, ok, detail=""):
    results.append((name, ok))
    print(f"  {'✅' if ok else '❌'} {name} {detail}")


# ============================================================
# 公共流程函数：给定 base + prefix，跑完整 DOMjudge 集成链路
# ============================================================
def run_full_flow(base, label, prefix, oj_config_id=None):
    print(f"\n========== {label} ({base}) prefix={prefix} ==========")
    ts = TS

    # 1. OJ 配置（如未提供则创建；容器内 Python 用网关 IP 访问 DOMjudge）
    oj_cid = oj_config_id
    if oj_cid is None:
        dj_url = PY_BASE_URL if "Python" in label else BASE_URL
        oj = {"name": f"{label}-OJ-{ts}", "base_url": dj_url,
              "username": "admin", "password": ADMIN_PWD, "oj_type": "domjudge"}
        s, b, _ = req(base, "POST", "/api/oj-configs/", oj)
        oj_cid = j(b).get("id") if s < 300 else None
        record(f"[{label}] 创建OJ配置", s < 300 and oj_cid, f"code={s} id={oj_cid}")
    else:
        print(f"  (复用 OJ 配置 id={oj_cid})")

    # 2. 测试连接
    s, b, _ = req(base, "POST", f"/api/oj-configs/{oj_cid}/test")
    info = j(b)
    ok = s < 300 and info.get("ok") is True
    record(f"[{label}] 测试OJ连接", ok,
           f"code={s} → {json.dumps(info, ensure_ascii=False)[:120]}")

    # 3. 创建报名表单
    form = {"name": f"{label}表单-{ts}", "fields": [
        {"key": "name", "label": "姓名", "type": "text", "required": True},
        {"key": "school", "label": "学校", "type": "text", "required": True},
        {"key": "grade", "label": "年级", "type": "select", "options": ["高一", "高二", "高三"]},
    ]}
    s, b, _ = req(base, "POST", "/api/registrations/forms", form)
    fid = j(b).get("id") if s < 300 else None
    record(f"[{label}] 创建表单", s < 300 and fid, f"code={s} id={fid}")
    if not fid:
        return None

    # 4. 添加 3 条报名记录
    for i in range(1, 4):
        rec = {"data": {"name": f"{prefix}选手{i}", "school": f"{prefix}中学", "grade": "高一"},
               "source": "manual"}
        s, b, _ = req(base, "POST", f"/api/registrations/forms/{fid}/records", rec)
        record(f"[{label}] 添加记录{i}", s < 300, f"code={s}")

    # 5. 创建房间 + 座位
    s, b, _ = req(base, "POST", "/api/rooms/", {"name": f"{label}机房-{ts}"})
    rid = j(b).get("id") if s < 300 else None
    record(f"[{label}] 创建房间", s < 300 and rid, f"code={s} id={rid}")
    if not rid:
        return None
    s, b, _ = req(base, "POST", f"/api/rooms/{rid}/seats",
                  {"mode": "rule", "prefix": "A", "start": 1, "end": 6})
    record(f"[{label}] 生成座位", s < 300, f"code={s}")

    # 6. 创建比赛（关联 OJ 配置；start_time 带时区，DOMjudge 9.0.0 API 要求）
    start = "2026-10-01T09:00:00+08:00"
    contest = {"name": f"{label}DOMjudge集成赛-{ts}", "prefix": prefix,
               "form_id": fid, "room_ids": [rid], "oj_config_id": oj_cid,
               "start_time": start, "duration": "4:00:00", "status": "preparing"}
    s, b, _ = req(base, "POST", "/api/contests/", contest)
    cid = j(b).get("id") if s < 300 else None
    detail = j(b)
    record(f"[{label}] 创建比赛", s < 300 and cid, f"code={s} id={cid}")
    if not cid:
        return None

    # 7. 同步到 DOMjudge（create-oj-contests）
    s, b, _ = req(base, "POST", f"/api/contests/{cid}/create-oj-contests")
    r = j(b)
    oj_contest = r.get("contest")
    ok = s < 300 and oj_contest is not None
    record(f"[{label}] 同步比赛到DOMjudge", ok,
           f"code={s} → {json.dumps(r, ensure_ascii=False)[:200]}")
    time.sleep(2)

    # 8. 状态机 → running
    s, b, _ = req(base, "PUT", f"/api/contests/{cid}/status", {"status": "running"})
    record(f"[{label}] 状态→running", s < 300, f"code={s}")

    # 9. 分配座位
    s, b, _ = req(base, "POST", f"/api/contests/{cid}/assign-seats", {"force": False})
    r = j(b)
    assigned = r.get("assigned_count") if isinstance(r, dict) else None
    assigned_n = int(assigned) if assigned is not None and str(assigned).isdigit() else 0
    record(f"[{label}] 分配座位", s < 300 and assigned_n > 0,
           f"code={s} assigned={assigned} errors={json.dumps(r.get('errors', []), ensure_ascii=False)[:100]}")

    # 10. 生成账号
    s, b, _ = req(base, "POST", f"/api/contests/{cid}/generate-accounts", {})
    r = j(b)
    created = r.get("generated_count") if isinstance(r, dict) else None
    created_n = int(created) if created is not None and str(created).isdigit() else 0
    record(f"[{label}] 生成账号", s < 300 and created_n > 0,
           f"code={s} created={created} errors={json.dumps(r.get('errors', []), ensure_ascii=False)[:100]}")

    # 11. 推送账号到 DOMjudge（异步；Python 端参数为 snake_case）
    push_params = "account_type" if "Python" in label else "accountType"
    s, b, _ = req(base, "POST", f"/api/contests/{cid}/push-to-oj?{push_params}=contest&force=true")
    r = j(b)
    record(f"[{label}] 启动推送任务", s < 300, f"code={s} → {json.dumps(r, ensure_ascii=False)[:150]}")

    # 12. 轮询 push-status 直到完成（参数名按端适配）
    push_status_params = "account_type" if "Python" in label else "accountType"
    push_ok = False
    for i in range(30):
        time.sleep(2)
        s, b, _ = req(base, "GET", f"/api/contests/{cid}/push-status?{push_status_params}=contest")
        r = j(b)
        st = r.get("status")
        total, success, failed = r.get("total"), r.get("success"), r.get("failed")
        if st in ("completed", "finished", "done"):
            push_ok = (failed == 0) and (success == total)
            record(f"[{label}] 推送完成", push_ok,
                   f"status={st} total={total} success={success} failed={failed} "
                   f"errors={json.dumps(r.get('errors', []), ensure_ascii=False)[:200]}")
            break
        if st in ("failed", "error"):
            push_ok = False
            record(f"[{label}] 推送失败", False, json.dumps(r, ensure_ascii=False)[:300])
            break
        if i == 29:
            record(f"[{label}] 推送超时", False, f"status={st}")

    # 13. 校验推送（verify-push；参数名按端适配）
    s, b, _ = req(base, "GET", f"/api/contests/{cid}/verify-push?{push_status_params}=contest")
    r = j(b)
    total_c = r.get("total_checked")
    consistent = r.get("consistent")
    issues = r.get("issues", [])
    orphans = r.get("orphans", [])
    ok = s < 300 and isinstance(total_c, int) and total_c == 3 and consistent == 3 and not issues and not orphans
    record(f"[{label}] 校验推送一致性", ok,
           f"code={s} checked={total_c} consistent={consistent} issues={len(issues)} orphans={len(orphans)}")
    if issues:
        print(f"        issues: {json.dumps(issues, ensure_ascii=False)[:300]}")

    # 14. 成绩板（本地构建）
    s, b, _ = req(base, "GET", f"/api/contests/{cid}/scoreboard")
    r = j(b)
    rows = r.get("rows", []) if isinstance(r, dict) else []
    record(f"[{label}] 本地成绩板", s < 300 and isinstance(rows, list),
           f"code={s} rows={len(rows) if isinstance(rows, list) else '?'}")

    # 15. 从 DOMjudge 拉取真实成绩板
    s, b, _ = req(base, "POST", f"/api/contests/{cid}/scoreboard/fetch")
    r = j(b)
    src = r.get("source")
    sb = r.get("scoreboard", {})
    rows2 = sb.get("rows", []) if isinstance(sb, dict) else []
    warnings = r.get("warnings", [])
    ok = s < 300 and src in ("draft", "live") and isinstance(rows2, list)
    record(f"[{label}] 拉取DOMjudge成绩板", ok,
           f"code={s} source={src} rows={len(rows2)} warnings={len(warnings)}")
    if warnings:
        print(f"        warnings: {json.dumps(warnings, ensure_ascii=False)[:300]}")

    # 16. 清理：状态机 running→finished→archived（系统检测到 OJ 实体后自动转 archiving 并启动清理）
    s, b, _ = req(base, "PUT", f"/api/contests/{cid}/status", {"status": "finished"})
    record(f"[{label}] 状态→finished", s < 300, f"code={s}")
    s, b, _ = req(base, "PUT", f"/api/contests/{cid}/status", {"status": "archived"})
    r = j(b)
    new_status = r.get("status") if isinstance(r, dict) else None
    record(f"[{label}] 状态→archived(自动archiving)", s < 300, f"code={s} status={new_status}")
    s, b, _ = req(base, "POST", f"/api/contests/{cid}/cleanup")
    r = j(b)
    record(f"[{label}] 启动清理任务", s < 300, f"code={s} → {json.dumps(r, ensure_ascii=False)[:150]}")

    cleanup_ok = False
    for i in range(30):
        time.sleep(2)
        s, b, _ = req(base, "GET", f"/api/contests/{cid}/cleanup-status")
        r = j(b)
        st = r.get("status")
        deleted, failed = r.get("deleted"), r.get("failed")
        if st in ("completed", "finished", "done"):
            cleanup_ok = (failed == 0)
            record(f"[{label}] 清理完成", cleanup_ok,
                   f"status={st} deleted={deleted} failed={failed} "
                   f"errors={json.dumps(r.get('errors', []), ensure_ascii=False)[:200]}")
            break
        if st in ("failed", "error"):
            record(f"[{label}] 清理失败", False, json.dumps(r, ensure_ascii=False)[:300])
            break
        if i == 29:
            record(f"[{label}] 清理超时", False, f"status={st}")

    return {"oj_config_id": oj_cid, "contest_id": cid, "prefix": prefix,
            "oj_contest": oj_contest, "push_ok": push_ok, "cleanup_ok": cleanup_ok}


if __name__ == "__main__":
    print(f"=== DOMjudge 集成全流程测试 ts={TS} ===\n")

    # 先跑 Java（重构版，主测试对象）
    jv = run_full_flow(JV, "Java", f"JV{TS[-4:]}")

    # 再跑 Python（旧版基线对照，独立 prefix 避免 DOMjudge 实体冲突）
    py = run_full_flow(PY, "Python", f"PY{TS[-4:]}")

    # 汇总
    print("\n=== 汇总 ===")
    total = len(results)
    passed = sum(1 for _, ok in results if ok)
    failed = total - passed
    print(f"{passed}/{total} 通过, {failed} 失败")
    for name, ok in results:
        if not ok:
            print(f"  ❌ {name}")
    sys.exit(1 if failed else 0)
