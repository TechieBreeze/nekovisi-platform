#!/usr/bin/env python3
"""功能等价性测试 v2：Python基线(8800) vs Java重构(8801) — 正确契约负载"""
import json, sys, time, urllib.request, urllib.error

PY = "http://127.0.0.1:8800"
JV = "http://127.0.0.1:8801"
TS = str(int(time.time()))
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
        resp = urllib.request.urlopen(r, timeout=40)
        return resp.status, resp.read(), dict(resp.headers)
    except urllib.error.HTTPError as e:
        return e.code, e.read(), dict(e.headers)
    except Exception as e:
        return -1, str(e).encode(), {}

def norm_val(v):
    if isinstance(v, dict): return norm_obj(v)
    if isinstance(v, list): return sorted((norm_val(x) for x in v), key=lambda e: json.dumps(e, ensure_ascii=False, sort_keys=True))
    if isinstance(v, bool) or v is None: return v
    if isinstance(v, (int, float)): return "<NUM>"
    if isinstance(v, str):
        s = v.strip()
        if re_id.match(s): return "<ID>"
        if re_ts.match(s): return "<TS>"
        return s
    return v

import re
re_id = re.compile(r"^(id|.*_id|.*Id|batch_id|form_id|room_id|contest_id|template_id|config_id|account_id|team_id|user_id|record_id)$")
re_ts = re.compile(r"^\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}")

def norm_obj(o):
    return {k: norm_val(v) for k, v in o.items() if k not in ("id", "created_at", "updated_at", "createdAt", "updatedAt")}

def norm(raw):
    try: obj = json.loads(raw)
    except Exception: return raw.decode(errors="replace")
    if isinstance(obj, list): return sorted((norm_val(x) for x in obj), key=lambda e: json.dumps(e, ensure_ascii=False, sort_keys=True))
    return norm_obj(obj)

def check(name, method, path, body=None, body_py=None, body_jv=None, same=True, compare_body=True):
    bp = body if body_py is None else body_py
    bj = body if body_jv is None else body_jv
    s1, b1, h1 = req(PY, method, path, bp)
    s2, b2, h2 = req(JV, method, path, bj)
    ok = s1 == s2
    reason = ""
    if ok and compare_body and s1 < 400 and b1[:1] in (b"{", b"[") and b2[:1] in (b"{", b"["):
        n1, n2 = norm(b1), norm(b2)
        if n1 != n2:
            ok = False
            reason = f"\n    py: {json.dumps(n1, ensure_ascii=False)[:400]}\n    jv: {json.dumps(n2, ensure_ascii=False)[:400]}"
    results.append((name, method, path, s1, s2, ok))
    print(f"{'✅' if ok else '❌'} {name:40s} {method:6s} {path:48s} py={s1} jv={s2}{reason}")
    return (s1, b1, h1), (s2, b2, h2)


def check_one(name, base, method, path, body=None, expect=None):
    """单端断言：只请求一个后端并校验期望状态码（用于 ID 各自独立的场景，避免 ID 假象）"""
    s, b, _ = req(base, method, path, body)
    ok = expect is None or s == expect
    results.append((name, method, path, s, s if ok else f"!={expect}", ok))
    print(f"{'✅' if ok else '❌'} {name:40s} {method:6s} {path:48s} code={s}{'' if ok else f' (期望 {expect})'}")
    return s, b

print(f"=== v2 功能等价测试 ts={TS} ===\n")

# ---------- 基础 ----------
check("健康检查", "GET", "/api/health")

# ---------- 报名表单（正确 name 字段） ----------
form_payload = {
    "name": f"等价测试表单-{TS}",
    "fields": [
        {"key": "name", "label": "姓名", "type": "text", "required": True},
        {"key": "school", "label": "学校", "type": "text", "required": True},
        {"key": "grade", "label": "年级", "type": "select", "options": ["高一", "高二", "高三"]},
    ],
}
(s1, b1, _), (s2, b2, _) = check("创建报名表单", "POST", "/api/registrations/forms", form_payload)
fid_py = json.loads(b1).get("id") if b1[:1] == b"{" else None
fid_jv = json.loads(b2).get("id") if b2[:1] == b"{" else None
print(f"  -> form_id py={fid_py} jv={fid_jv}")

if fid_py and fid_jv:
    check("表单详情(py)", "GET", f"/api/registrations/forms/{fid_py}")
    check("表单详情(jv)", "GET", f"/api/registrations/forms/{fid_jv}")
    # 添加记录
    rec = {"data": {"name": "张三", "school": "测试中学", "grade": "高一"}, "source": "manual"}
    check("添加记录(py)", "POST", f"/api/registrations/forms/{fid_py}/records", rec)
    check("添加记录(jv)", "POST", f"/api/registrations/forms/{fid_jv}/records", rec)
    check("记录列表(py)", "GET", f"/api/registrations/forms/{fid_py}/records")
    check("记录列表(jv)", "GET", f"/api/registrations/forms/{fid_jv}/records")
    check("按来源查记录(py)", "GET", f"/api/registrations/forms/{fid_py}/records/by-source/manual")
    check("按来源查记录(jv)", "GET", f"/api/registrations/forms/{fid_jv}/records/by-source/manual")
    # 表单导出 xlsx
    (a1, c1, _), (a2, c2, _) = check("表单导出xlsx(py)", "GET", f"/api/registrations/forms/{fid_py}/export")
    (b1_, c1_, _), (b2_, c2_, _) = check("表单导出xlsx(jv)", "GET", f"/api/registrations/forms/{fid_jv}/export")
    print(f"  -> export bytes: py={len(c1)} jv={len(c2)} xlsx-magic: {c1[:2]==b'PK'}, {c2[:2]==b'PK'}")

# ---------- 房间（正确负载；ID 各自独立，单端断言避免 ID 假象） ----------
room_payload = {"name": f"等价测试机房-{TS}"}
(_, b1, _), (_, b2, _) = check("创建房间", "POST", "/api/rooms/", room_payload)
rid_py = json.loads(b1).get("id") if b1[:1] == b"{" else None
rid_jv = json.loads(b2).get("id") if b2[:1] == b"{" else None
print(f"  -> room_id py={rid_py} jv={rid_jv}")

if rid_py and rid_jv:
    seats_payload = {"mode": "rule", "prefix": "A", "start": 1, "end": 6}
    check_one("规则生成座位(py)", PY, "POST", f"/api/rooms/{rid_py}/seats", seats_payload, 200)
    check_one("规则生成座位(jv)", JV, "POST", f"/api/rooms/{rid_jv}/seats", seats_payload, 200)
    # GET /api/rooms/{id} 两版均无此路由：Python SPA 兜底 200(非JSON)，Java 修复后正确 404 → 各自单端断言
    check_one("房间详情(py)", PY, "GET", f"/api/rooms/{rid_py}", expect=200)
    check_one("房间详情(jv)", JV, "GET", f"/api/rooms/{rid_jv}", expect=404)
    check("房间列表", "GET", "/api/rooms/", same=False, compare_body=False)

# ---------- 比赛全链路（ID 各自独立，单端断言） ----------
if fid_py and fid_jv and rid_py and rid_jv:
    c_py = {"name": f"等价测试赛-{TS}", "prefix": "TST1", "form_id": fid_py, "room_ids": [rid_py],
            "start_time": "2026-10-01T09:00:00", "end_time": "2026-10-01T13:00:00", "status": "preparing"}
    c_jv = {**c_py, "form_id": fid_jv, "room_ids": [rid_jv]}
    _, cb_py = check_one("创建比赛(py)", PY, "POST", "/api/contests/", c_py, 200)
    _, cb_jv = check_one("创建比赛(jv)", JV, "POST", "/api/contests/", c_jv, 200)
    cid_py = json.loads(cb_py).get("id") if cb_py[:1] == b"{" else None
    cid_jv = json.loads(cb_jv).get("id") if cb_jv[:1] == b"{" else None
    print(f"  -> contest_id py={cid_py} jv={cid_jv}")

    if cid_py and cid_jv:
        check("比赛列表", "GET", "/api/contests/", same=False, compare_body=False)
        # 详情/状态机/座位/账号 等均用各自 ID 单端断言，避免 ID 假象
        check_one("比赛详情(py)", PY, "GET", f"/api/contests/{cid_py}", 200)
        check_one("比赛详情(jv)", JV, "GET", f"/api/contests/{cid_jv}", 200)
        check_one("状态机->running(py)", PY, "PUT", f"/api/contests/{cid_py}/status", {"status": "running"}, 200)
        check_one("状态机->running(jv)", JV, "PUT", f"/api/contests/{cid_jv}/status", {"status": "running"}, 200)
        # running→preparing 在两端状态机中均允许（running: [preparing, finished]）
        check_one("状态回退running->preparing(py)", PY, "PUT", f"/api/contests/{cid_py}/status", {"status": "preparing"}, 200)
        check_one("状态回退running->preparing(jv)", JV, "PUT", f"/api/contests/{cid_jv}/status", {"status": "preparing"}, 200)
        check_one("分配座位(py)", PY, "POST", f"/api/contests/{cid_py}/assign-seats", {"force": False}, 200)
        check_one("分配座位(jv)", JV, "POST", f"/api/contests/{cid_jv}/assign-seats", {"force": False}, 200)
        check_one("座位分配查询(py)", PY, "GET", f"/api/contests/{cid_py}/seat-assignments", expect=200)
        check_one("座位分配查询(jv)", JV, "GET", f"/api/contests/{cid_jv}/seat-assignments", expect=200)
        check_one("生成账号(py)", PY, "POST", f"/api/contests/{cid_py}/generate-accounts", {}, 200)
        check_one("生成账号(jv)", JV, "POST", f"/api/contests/{cid_jv}/generate-accounts", {}, 200)
        check_one("账号列表(py)", PY, "GET", f"/api/contests/{cid_py}/accounts", expect=200)
        check_one("账号列表(jv)", JV, "GET", f"/api/contests/{cid_jv}/accounts", expect=200)
        # 账号批次（带 form_id，各自表单）
        check_one("账号批次(form_id=py)", PY, "GET", f"/api/accounts/batches?form_id={fid_py}", expect=200)
        check_one("账号批次(form_id=jv)", JV, "GET", f"/api/accounts/batches?form_id={fid_jv}", expect=200)
        # 导出
        s1, c1 = check_one("导出excel(py)", PY, "POST", f"/api/contests/{cid_py}/export", {"format": "excel"}, 200)
        s2, c2 = check_one("导出excel(jv)", JV, "POST", f"/api/contests/{cid_jv}/export", {"format": "excel"}, 200)
        print(f"  -> excel bytes py={len(c1)} jv={len(c2)} xlsx-magic {c1[:2]==b'PK'}/{c2[:2]==b'PK'}")
        _, p2 = check_one("导出pdf(jv)", JV, "POST", f"/api/contests/{cid_jv}/export", {"format": "pdf"}, 200)
        # Python 旧版 PDF 中文导出存在已知缺陷（fpdf 默认 helvetica 不支持中文 → 500），Java 已修复 → 仅断言 Java
        s_py_pdf, b_py_pdf, _ = req(PY, "POST", f"/api/contests/{cid_py}/export", {"format": "pdf"})
        pdf_py_ok = s_py_pdf < 300 and b_py_pdf[:4] == b"%PDF"
        results.append(("导出pdf(py)-已知基线缺陷", "POST", f"/api/contests/{cid_py}/export", s_py_pdf, "skip", pdf_py_ok))
        print(f"{'✅' if pdf_py_ok else '⚠️'} 导出pdf(py) 已知基线缺陷(fpdf中文) code={s_py_pdf} (不阻塞回归)")
        print(f"  -> pdf bytes jv={len(p2)} pdf-magic {p2[:4]==b'%PDF'}")

# ---------- 模板 CRUD ----------
tpl = {"name": f"等价测试模板-{TS}", "fields": [{"key": "x", "label": "X", "type": "text", "required": False}]}
(s1, b1, _), (s2, b2, _) = check("创建模板", "POST", "/api/registrations/templates", tpl)
tid_py = json.loads(b1).get("id") if b1[:1] == b"{" else None
tid_jv = json.loads(b2).get("id") if b2[:1] == b"{" else None
print(f"  -> template_id py={tid_py} jv={tid_jv}")

# ---------- OJ 配置：is_active vs active 契约差异 ----------
oj = {"name": f"OJ-{TS}", "base_url": "http://localhost:12345", "username": "admin", "password": "x"}
(s1, b1, _), (s2, b2, _) = check("创建OJ配置", "POST", "/api/oj-configs/", oj)
print(f"  >>> [契约差异] py响应键: {sorted(json.loads(b1).keys()) if b1[:1]==b'{' else b1}")
print(f"  >>> [契约差异] jv响应键: {sorted(json.loads(b2).keys()) if b2[:1]==b'{' else b2}")
oid_py = json.loads(b1).get("id") if b1[:1] == b"{" else None
oid_jv = json.loads(b2).get("id") if b2[:1] == b"{" else None
if oid_py and oid_jv:
    check("OJ配置列表", "GET", "/api/oj-configs/", same=False, compare_body=False)
    check("激活OJ(py)", "POST", f"/api/oj-configs/{oid_py}/activate", {})
    check("激活OJ(jv)", "POST", f"/api/oj-configs/{oid_jv}/activate", {})

# ---------- 工具/文件 ----------
check("工具列表", "GET", "/api/tools")
check("工具执行 hello", "POST", "/api/tools/example-hello/execute", {})
check("工具执行 table", "POST", "/api/tools/example-table/execute", {"rows": 2})
check("文件树", "GET", "/api/files/tree")

# ---------- 错误场景（状态码契约） ----------
# /api/rooms/{id} 两版均无 GET 路由：Python 由 SPA 兜底返回 200，Java 修复后正确返回 404 → 单端断言 JV=404
check_one("404-房间不存在(JV)", JV, "GET", "/api/rooms/999999", expect=404)
check_one("404-房间不存在(PY-SPA兜底)", PY, "GET", "/api/rooms/999999", expect=200)
check("404-比赛不存在", "GET", "/api/contests/999999")
check("404-表单不存在", "GET", "/api/registrations/forms/999999")
check("422-空房间创建", "POST", "/api/rooms/", {})
check("422-空表单创建", "POST", "/api/registrations/forms", {})
check("405-错误方法", "DELETE", "/api/tools")
check("400-缺参数batches", "GET", "/api/accounts/batches")
check("404-不存在工具", "GET", "/api/tools/no-such-tool")
check("409-重名房间", "POST", "/api/rooms/", {"name": f"等价测试机房-{TS}"})

# ---------- 汇总 ----------
total = len(results); passed = sum(1 for r in results if r[5]); failed = total - passed
print(f"\n=== 汇总: {passed}/{total} 通过, {failed} 失败 ===")
for r in results:
    if not r[5]:
        print(f"  ❌ {r[0]} ({r[2]}) py={r[3]} jv={r[4]}")
sys.exit(1 if failed else 0)
