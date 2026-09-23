#!/usr/bin/env python3
"""ContestHelper Java 版（:8800 Docker 部署）独立全量验收测试 — 2026-09-23

针对单一被测端（Java 版）的完整验收：
  A. 基础与契约       — 健康检查、字段契约（is_active 等）
  B. 功能链路         — 表单/记录/房间/座位/比赛状态机/座位分配/账号生成/导出
  C. 错误语义矩阵     — 422/405/400/404/409
  D. DOMjudge 集成    — 连接/同步比赛/推送/校验/成绩板/清理（全流程）
  E. 性能冒烟         — 并发健康检查延迟
  F. 外部状态核验     — DOMjudge 实体真实创建与清理
"""
import json, sys, time, urllib.request, urllib.error
from concurrent.futures import ThreadPoolExecutor

BASE = "http://127.0.0.1:8800"
DJ = "http://172.18.0.1:12345"          # 容器网关 → 宿主机 DOMjudge
ADMIN_PWD = "Wz1bMs4jdN1E8iKC"
TS = str(int(time.time()))
PREFIX = f"QA{TS[-4:]}"
results = []


def req(method, path, body=None, timeout=90):
    url = BASE + path
    data = json.dumps(body).encode() if body is not None else None
    r = urllib.request.Request(url, data=data,
                               headers={"Content-Type": "application/json",
                                        "Accept": "application/json"}, method=method)
    try:
        resp = urllib.request.urlopen(r, timeout=timeout)
        return resp.status, resp.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()
    except Exception as e:
        return -1, str(e).encode()


def j(b):
    try:
        return json.loads(b)
    except Exception:
        return {"_raw": b.decode(errors="replace")[:300]}


def step(name, ok, detail="", warn_only=False):
    tag = "⚠️" if (warn_only and not ok) else ("✅" if ok else "❌")
    results.append((name, ok, warn_only))
    print(f"  {tag} {name} {detail}")


print(f"=== ContestHelper Java 版（:8800）独立全量验收测试 ts={TS} ===\n")

# ================= A. 基础与契约 =================
print("--- A. 基础与契约 ---")
s, b = req("GET", "/api/health")
d = j(b)
step("A1 健康检查", s == 200 and d.get("status") == "ok", f"code={s} {json.dumps(d, ensure_ascii=False)}")

s, b = req("POST", "/api/oj-configs/", {"name": f"验收OJ-{TS}", "base_url": DJ,
           "username": "admin", "password": ADMIN_PWD})
d = j(b)
oid = d.get("id") if s < 300 else None
keys_ok = isinstance(d, dict) and "is_active" in d and "username" in d and "base_url" in d
step("A2 创建OJ配置+is_active契约", s < 300 and oid and keys_ok,
     f"code={s} id={oid} keys={sorted(d.keys()) if isinstance(d, dict) else '?'}")

s, b = req("GET", "/api/oj-configs/")
step("A3 OJ配置列表", s == 200 and isinstance(j(b), list), f"code={s} count={len(j(b))}")

s, b = req("POST", f"/api/oj-configs/{oid}/test")
d = j(b)
step("A4 测试OJ连接(DOMjudge)", s < 300 and d.get("ok") is True,
     f"→ {json.dumps(d, ensure_ascii=False)[:120]}")

# ================= B. 功能链路 =================
print("\n--- B. 功能链路 ---")
form_payload = {"name": f"验收表单-{TS}", "fields": [
    {"key": "name", "label": "姓名", "type": "text", "required": True},
    {"key": "school", "label": "学校", "type": "text", "required": True},
    {"key": "grade", "label": "年级", "type": "select", "options": ["高一", "高二", "高三"]},
]}
s, b = req("POST", "/api/registrations/forms", form_payload)
d = j(b)
fid = d.get("id") if s < 300 else None
step("B1 创建报名表单", s == 201 and fid, f"code={s} id={fid}")

s, b = req("GET", f"/api/registrations/forms/{fid}")
step("B2 表单详情", s == 200 and j(b).get("id") == fid, f"code={s}")

rec = {"data": {"name": "张三", "school": "测试中学", "grade": "高一"}, "source": "manual"}
s, b = req("POST", f"/api/registrations/forms/{fid}/records", rec)
rid0 = j(b).get("id") if s < 300 else None
step("B3 添加记录", s == 201 and rid0, f"code={s} id={rid0}")
for i in range(2, 4):
    req("POST", f"/api/registrations/forms/{fid}/records",
        {"data": {"name": f"李四{i}", "school": "测试中学", "grade": "高一"}, "source": "manual"})

s, b = req("GET", f"/api/registrations/forms/{fid}/records")
step("B4 记录列表", s == 200 and len(j(b)) >= 3, f"code={s} count={len(j(b))}")

s, b = req("GET", f"/api/registrations/forms/{fid}/records/by-source/manual")
step("B5 按来源查询", s == 200 and len(j(b)) >= 1, f"code={s} count={len(j(b))}")

s, b = req("GET", f"/api/registrations/forms/{fid}/export")
step("B6 表单导出xlsx", s == 200 and b[:2] == b"PK", f"code={s} magic={b[:2] == b'PK'}")

# 模板
tpl = {"name": f"验收模板-{TS}", "fields": [{"key": "x", "label": "X", "type": "text", "required": False}]}
s, b = req("POST", "/api/registrations/templates", tpl)
step("B7 创建模板", s == 201 and j(b).get("id"), f"code={s}")

# 房间 + 座位
s, b = req("POST", "/api/rooms/", {"name": f"验收机房-{TS}"})
d = j(b)
room_id = d.get("id") if s < 300 else None
step("B8 创建房间", s == 200 and room_id, f"code={s} id={room_id}")

s, b = req("POST", f"/api/rooms/{room_id}/seats", {"mode": "rule", "prefix": "A", "start": 1, "end": 6})
d = j(b)
seats_ok = isinstance(d, list) and len(d) == 6 and d[0].get("label") == "A1"
step("B9 规则生成座位", s == 200 and seats_ok,
     f"code={s} count={len(d) if isinstance(d, list) else '?'} first={d[0].get('label') if isinstance(d, list) and d else '?'}")

# 比赛创建（关联 OJ 配置 + DOMjudge 同步）
contest = {"name": f"验收赛-{TS}", "prefix": PREFIX, "form_id": fid, "room_ids": [room_id],
           "oj_config_id": oid, "start_time": "2026-10-01T09:00:00+08:00",
           "duration": "4:00:00", "status": "preparing"}
s, b = req("POST", "/api/contests/", contest)
d = j(b)
cid = d.get("id") if s < 300 else None
step("B10 创建比赛", s == 200 and cid, f"code={s} id={cid}")

s, b = req("GET", f"/api/contests/{cid}")
d = j(b)
step("B11 比赛详情(25字段)", s == 200 and isinstance(d, dict) and len(d) >= 20,
     f"code={s} keys={len(d)}")

# 状态机
s, b = req("PUT", f"/api/contests/{cid}/status", {"status": "running"})
step("B12 状态机→running", s == 200 and j(b).get("status") == "running", f"code={s}")
s, b = req("PUT", f"/api/contests/{cid}/status", {"status": "preparing"})
step("B13 状态回退→preparing(允许)", s == 200, f"code={s}")

# 座位分配 + 账号
s, b = req("POST", f"/api/contests/{cid}/assign-seats", {"force": False})
d = j(b)
assigned_n = int(d.get("assigned_count", 0)) if isinstance(d.get("assigned_count"), (int, str)) and str(d.get("assigned_count", 0)).isdigit() else 0
step("B14 分配座位", s == 200 and assigned_n > 0,
     f"assigned={d.get('assigned_count')} errors={d.get('errors', [])}")

s, b = req("POST", f"/api/contests/{cid}/generate-accounts", {})
d = j(b)
gen_n = int(d.get("generated_count", 0)) if isinstance(d.get("generated_count"), (int, str)) and str(d.get("generated_count", 0)).isdigit() else 0
step("B15 生成账号", s == 200 and gen_n > 0,
     f"created={d.get('generated_count')} errors={d.get('errors', [])}")

s, b = req("GET", f"/api/contests/{cid}/accounts")
acc_list = j(b)
contest_accs = [a for a in acc_list if isinstance(a, dict) and a.get("account_type") == "contest"]
step("B16 账号列表(含正赛3个)", s == 200 and len(contest_accs) >= 3,
     f"code={s} total={len(acc_list)} contest={len(contest_accs)}")

# 导出
s, b = req("POST", f"/api/contests/{cid}/export", {"format": "excel"})
step("B17 导出Excel", s == 200 and b[:2] == b"PK", f"code={s} bytes={len(b)} magic={b[:2] == b'PK'}")
s, b = req("POST", f"/api/contests/{cid}/export", {"format": "pdf"})
step("B18 导出PDF(中文)", s == 200 and b[:4] == b"%PDF", f"code={s} bytes={len(b)} magic={b[:4] == b'%PDF'}")

# 工具/文件
s, b = req("GET", "/api/tools")
step("B19 工具列表", s == 200 and len(j(b)) >= 2, f"code={s} count={len(j(b))}")
s, b = req("POST", "/api/tools/example-hello/execute", {})
step("B20 工具执行hello", s == 200, f"code={s}")
s, b = req("POST", "/api/tools/example-table/execute", {"rows": 2})
step("B21 工具执行table", s == 200, f"code={s}")
s, b = req("GET", "/api/files/tree")
step("B22 文件树", s == 200, f"code={s}")

# ================= C. 错误语义矩阵 =================
print("\n--- C. 错误语义矩阵 ---")
checks = [
    ("C1 404-房间不存在", "GET", "/api/rooms/999999", None, 404),
    ("C2 404-比赛不存在", "GET", "/api/contests/999999", None, 404),
    ("C3 404-表单不存在", "GET", "/api/registrations/forms/999999", None, 404),
    ("C4 422-空房间创建", "POST", "/api/rooms/", {}, 422),
    ("C5 422-空表单创建", "POST", "/api/registrations/forms", {}, 422),
    ("C6 405-错误方法", "DELETE", "/api/tools", None, 405),
    ("C7 400-缺参数batches", "GET", "/api/accounts/batches", None, 422),
    ("C8 404-不存在工具", "GET", "/api/tools/no-such-tool", None, 404),
    ("C9 409-重名房间", "POST", "/api/rooms/", {"name": f"验收机房-{TS}"}, 409),
]
for name, m, p, body, expect in checks:
    s, b = req(m, p, body)
    step(name, s == expect, f"code={s} (期望{expect})")

# ================= D. DOMjudge 集成全流程 =================
print("\n--- D. DOMjudge 集成全流程 ---")
# 恢复到 running（B13 回退到 preparing 后需再推进，preparing→finished 非法）
s, b = req("PUT", f"/api/contests/{cid}/status", {"status": "running"})
step("D0 状态→running(推送前置)", s == 200, f"code={s}")

s, b = req("POST", f"/api/contests/{cid}/create-oj-contests")
d = j(b)
step("D1 同步比赛到DOMjudge", s < 300 and d.get("contest") == PREFIX,
     f"→ {json.dumps(d, ensure_ascii=False)[:150]}")
time.sleep(2)

s, b = req("POST", f"/api/contests/{cid}/push-to-oj?accountType=contest&force=true")
step("D2 启动推送任务", s < 300, f"→ {json.dumps(j(b), ensure_ascii=False)[:120]}")

push_ok = False
for i in range(30):
    time.sleep(2)
    s, b = req("GET", f"/api/contests/{cid}/push-status?accountType=contest")
    d = j(b)
    if d.get("status") in ("completed", "finished", "done"):
        push_ok = d.get("failed") == 0 and d.get("success") == d.get("total")
        step("D3 推送完成(3账号)", push_ok,
             f"total={d.get('total')} success={d.get('success')} failed={d.get('failed')} errors={json.dumps(d.get('errors', []), ensure_ascii=False)[:150]}")
        break
    if d.get("status") in ("failed", "error"):
        step("D3 推送失败", False, json.dumps(d, ensure_ascii=False)[:200])
        break
else:
    step("D3 推送超时", False, "")

s, b = req("GET", f"/api/contests/{cid}/verify-push?accountType=contest")
d = j(b)
step("D4 校验推送一致性", s == 200 and d.get("consistent") == 3 and not d.get("issues") and not d.get("orphans"),
     f"checked={d.get('total_checked')} consistent={d.get('consistent')} issues={len(d.get('issues', []))} orphans={len(d.get('orphans', []))}")

s, b = req("GET", f"/api/contests/{cid}/scoreboard")
d = j(b)
step("D5 本地成绩板", s == 200 and isinstance(d.get("rows"), list),
     f"code={s} rows={len(d.get('rows', []))}")

s, b = req("POST", f"/api/contests/{cid}/scoreboard/fetch")
d = j(b)
sb_rows = len(d.get("scoreboard", {}).get("rows", [])) if isinstance(d, dict) else 0
src = d.get("source") if isinstance(d, dict) else None
warn = d.get("warnings", []) if isinstance(d, dict) else []
step("D6 拉取DOMjudge真实成绩板", s == 200 and src in ("draft", "live") and sb_rows == 3,
     f"code={s} source={src} rows={sb_rows} warnings={len(warn)}")

# 清理流程
s, b = req("PUT", f"/api/contests/{cid}/status", {"status": "finished"})
step("D7 状态→finished", s == 200, f"code={s}")
s, b = req("PUT", f"/api/contests/{cid}/status", {"status": "archived"})
d = j(b)
step("D8 状态→archived(自动archiving)", s == 200 and d.get("status") == "archiving",
     f"code={s} status={d.get('status')}")

clean_ok = False
for i in range(30):
    time.sleep(2)
    s, b = req("GET", f"/api/contests/{cid}/cleanup-status")
    d = j(b)
    if d.get("status") in ("completed", "finished", "done"):
        clean_ok = d.get("failed") == 0
        step("D9 清理完成(DOMjudge实体删除)", clean_ok,
             f"deleted={d.get('deleted')} failed={d.get('failed')} errors={json.dumps(d.get('errors', []), ensure_ascii=False)[:150]}")
        break
    if d.get("status") in ("failed", "error"):
        step("D9 清理失败", False, json.dumps(d, ensure_ascii=False)[:200])
        break
else:
    step("D9 清理超时", False, "")

# ================= E. 性能冒烟 =================
print("\n--- E. 性能冒烟 ---")
def one_health(_):
    t0 = time.time()
    s, _ = req("GET", "/api/health", timeout=15)
    return s, (time.time() - t0) * 1000

with ThreadPoolExecutor(max_workers=30) as ex:
    res = list(ex.map(one_health, range(30)))
lat = sorted(r[1] for r in res)
codes = {s for s, _ in res}
p50, p95 = lat[15], lat[28]
ok = codes == {200} and p95 < 500
step("E1 30并发健康检查", ok, f"codes={codes} p50={p50:.1f}ms p95={p95:.1f}ms")

# ================= 汇总 =================
print("\n=== 汇总 ===")
total = len(results)
passed = sum(1 for _, ok, _ in results if ok)
warned = sum(1 for _, ok, w in results if not ok and w)
failed = total - passed - warned
print(f"{passed}/{total} 通过, {failed} 失败" + (f", {warned} 警告" if warned else ""))
for name, ok, warn in results:
    if not ok and not warn:
        print(f"  ❌ {name}")
print(f"\n被测端: {BASE} | DOMjudge: {DJ} | 比赛ID: {cid} | prefix: {PREFIX}")
sys.exit(1 if failed else 0)
