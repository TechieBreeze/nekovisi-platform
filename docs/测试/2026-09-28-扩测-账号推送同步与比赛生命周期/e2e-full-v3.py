#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""扩测：账号推送/同步 + 比赛生命周期全功能点（6 模块）
对象：新建比赛 prefix=EXTTEST9-28
覆盖：
  A 状态机  B 账号生成  C 推送/核验/修复  D OJ 同步  E 归档清理  F 房间/座位
前置：后端 :8800 + DOMjudge :12345 + nekovisi-db :5433 + dj-mariadb 都就绪
"""
import json, sys, time, urllib.request, urllib.error, urllib.parse

BASE = "http://127.0.0.1:8800"
PASS = 0; FAIL = 0
def ok(name, detail=""):
    global PASS; PASS += 1
    print(f"  ✅ {name}  {detail}")
def fail(name, detail=""):
    global FAIL; FAIL += 1
    print(f"  ❌ {name}  {detail}")
def expect(cond, name, detail=""):
    ok(name, detail) if cond else fail(name, detail)

# ─────────── HTTP 助手 ───────────
import http.cookiejar
COOKIES = http.cookiejar.CookieJar()
OPENER = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(COOKIES))
def req(method, path, data=None):
    url = BASE + path
    body = json.dumps(data).encode() if data is not None else None
    r = urllib.request.Request(url, data=body, method=method,
                               headers={"Content-Type": "application/json"})
    try:
        resp = OPENER.open(r, timeout=60)
        return resp.status, json.loads(resp.read().decode() or "{}")
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try: return e.code, json.loads(text)
        except: return e.code, {"raw": text}
    except Exception as e:
        return 0, {"err": str(e)}

def get(p): return req("GET", p)
def post(p, d=None): return req("POST", p, d)
def put(p, d=None): return req("PUT", p, d)
def delete(p): return req("DELETE", p)

# ─────────── 登录 ───────────
code, r = post("/api/auth/login", {"username": "admin", "password": "contesthelper-admin-2026"})
expect(code == 200, "登录", f"({code})")

# ─────────── 新建测试比赛 ───────────
SUFFIX = str(int(time.time()))
TEST = {
    "name": f"扩测赛-{SUFFIX}",
    "prefix": f"EXTTEST{SUFFIX[-5:]}",
    "form_id": 1,           # 校赛报名
    "oj_config_id": 4,      # 验收OJ-1790117698 (enabled)
    "oj_contest_id": f"EXTTEST{SUFFIX[-5:]}",
    "oj_warmup_id": None,
    "password_length": 8,
    "start_time": "2026-12-01T09:00:00+08:00",
    "duration": "3:00:00",
    "freeze_duration": "0:30:00",
    "penalty_time": 20,
    "is_public": True,
    "room_ids": [3],       # 验收机房-1790117698
    "group_mappings": [{"group_name": "正式组", "room_ids": [3]}],
}
code, r = post("/api/contests/", TEST)
expect(code == 200, "A0 新建测试比赛", f"({code})")
CID = r.get("id")
if not CID:
    print("无法获取 contest id，中断")
    sys.exit(1)
print(f"  📦 测试比赛 id={CID} prefix={TEST['prefix']}")

# ─────────── 模块 A：状态机 ───────────
print("\n===== A. 状态机 =====")
# A1 preparing → running（合法）
code, r = put(f"/api/contests/{CID}/status", {"status": "running"})
expect(code == 200 and r.get("status") == "running", "A1 preparing→running", f"({code})")
# A2 running → preparing（合法回退）
code, r = put(f"/api/contests/{CID}/status", {"status": "preparing"})
expect(code == 200 and r.get("status") == "preparing", "A2 running→preparing", f"({code})")
# A3 preparing → finished（非法：跳过 running）
code, r = put(f"/api/contests/{CID}/status", {"status": "finished"})
expect(code == 400, "A3 preparing→finished 拒绝", f"({code})")
# A4 preparing → archived（非法）
code, r = put(f"/api/contests/{CID}/status", {"status": "archived"})
expect(code == 400, "A4 preparing→archived 拒绝", f"({code})")
# A5 archived → anything（非法：终态）
# 先走到 archived
put(f"/api/contests/{CID}/status", {"status": "running"})
put(f"/api/contests/{CID}/status", {"status": "finished"})
# 没有 oj_entity → 直接 archived
code, r = put(f"/api/contests/{CID}/status", {"status": "archived"})
if code == 200:
    expect(r.get("status") == "archived", "A5 finished→archived（无 oj_entity 直走）", f"({code})")
    # A6 archived → running（非法：终态）
    code2, r2 = put(f"/api/contests/{CID}/status", {"status": "running"})
    expect(code2 == 400, "A6 archived→running 拒绝", f"({code2})")
else:
    fail("A5 finished→archived", f"({code})")

# 重置比赛为 preparing 继续后续模块（不能从 archived 直接走）
# 删了重建
code, r = delete(f"/api/contests/{CID}")
expect(code == 200, "清理 A 测试比赛", f"({code})")

code, r = post("/api/contests/", TEST)
CID = r.get("id")
print(f"  📦 重建比赛 id={CID}")

# ─────────── 模块 B：账号生成 ───────────
print("\n===== B. 账号生成 =====")
# B1 生成前 accounts 列表为空
code, r = get(f"/api/contests/{CID}/accounts")
expect(code == 200 and len(r) == 0, "B1 初始账号列表为空", f"({code} count={len(r)})")
# B2 生成账号
code, r = post(f"/api/contests/{CID}/generate-accounts")
expect(code == 200, "B2 生成账号", f"({code} msg={r.get('message','')})")
# B3 列表有账号
code, r = get(f"/api/contests/{CID}/accounts")
expect(code == 200 and len(r) >= 1, "B3 账号列表非空", f"({code} count={len(r)})")
ACCOUNT = r[0] if r else None
ACC_ID = ACCOUNT.get("id") if ACCOUNT else None
ACC_NAME = ACCOUNT.get("username") if ACCOUNT else None
expect(bool(ACCOUNT), "B3.1 拿到首个账号", f"({ACC_NAME})")

# ─────────── 模块 C：推送/核验/修复 ───────────
print("\n===== C. 推送/核验/修复 =====")
# 需先绑 OJ + 同步
# C0 同步比赛到 DOMjudge
code, r = post(f"/api/contests/{CID}/create-oj-contests")
expect(code == 200, "C0 同步比赛到 DOMjudge", f"({code} msg={r.get('message','')})")

# C1 推送（account_type=all，前端契约）
code, r = post(f"/api/contests/{CID}/push-to-oj?account_type=all")
expect(code == 200, "C1 推送任务启动", f"({code} msg={r.get('message','')})")

# C2 轮询状态（用 all 必须命中）
time.sleep(2)
code, r = get(f"/api/contests/{CID}/push-status?account_type=all")
expect(code == 200, "C2 推送状态查询", f"({code})")
status = r.get("status")
print(f"     状态={status} success={r.get('success')} failed={r.get('failed')}")
# 等任务完成
for i in range(30):
    code, r = get(f"/api/contests/{CID}/push-status?account_type=all")
    if r.get("status") == "completed":
        break
    time.sleep(1)
expect(r.get("status") == "completed", "C2.1 推送完成", f"(status={r.get('status')})")
expect(r.get("success", 0) >= 1 and r.get("failed", 0) == 0, "C2.2 success≥1 failed=0", f"(s={r.get('success')} f={r.get('failed')})")
expect(not r.get("errors"), "C2.3 无 errors", f"({r.get('errors')})")

# C3 核验
code, r = get(f"/api/contests/{CID}/verify-push")
expect(code == 200, "C3 推送核验", f"({code})")
consist = r.get("consistent", 0)
expect(consist >= 1, "C3.1 核验一致≥1", f"(consistent={consist})")

# C4 fix-push 幂等（无错也能调）
code, r = post(f"/api/contests/{CID}/fix-push?account_type=all")
expect(code in (200, 400), "C4 fix-push 幂等调用", f"({code})")

# C5 二次推送（幂等：DOMjudge 已存在，errors 不增长）
code, r = post(f"/api/contests/{CID}/push-to-oj?account_type=all")
expect(code == 200, "C5 二次推送幂等", f"({code})")
time.sleep(2)
for i in range(20):
    code, r = get(f"/api/contests/{CID}/push-status?account_type=all")
    if r.get("status") == "completed":
        break
    time.sleep(1)
expect(r.get("failed", 0) == 0, "C5.1 二次推送无失败", f"(failed={r.get('failed')} errors={r.get('errors')})")

# ─────────── 模块 D：OJ 同步（DOMjudge 验证） ───────────
print("\n===== D. OJ 同步验证 =====")
# D1 DOMjudge 直连：比赛存在
import urllib.request as ur2
DJ = "http://127.0.0.1:12345"
def dj_get(p):
    r = ur2.Request(DJ + p, headers={"Authorization":"Basic " + __import__("base64").b64encode(("admin:" + "Wz1bMs4jdN1E8iKC").encode()).decode()})
    return json.loads(ur2.urlopen(r, timeout=15).read().decode())
contests = dj_get("/api/v4/contests")
matches = [c for c in contests if c.get("id") == TEST["prefix"]]
expect(len(matches) >= 1, "D1 DOMjudge 比赛已创建", f"(matches={len(matches)})")
# D2 队伍存在
teams = dj_get(f"/api/contests/{matches[0]['id']}/teams")
our_teams = [t for t in teams if t.get("name", "").startswith(TEST["prefix"])]
expect(len(our_teams) >= 1, "D2 DOMjudge 出现我们的队伍", f"(count={len(our_teams)})")

# ─────────── 模块 E：归档清理 ───────────
print("\n===== E. 归档清理 =====")
# E0 推进到 finished
put(f"/api/contests/{CID}/status", {"status": "running"})
put(f"/api/contests/{CID}/status", {"status": "finished"})
# E1 finished → archived（有 oj_entity → 走 archiving + cleanup 任务）
code, r = put(f"/api/contests/{CID}/status", {"status": "archived"})
expect(code == 200, "E1 finished→archived（有 OJ）", f"({code})")
status_val = r.get("status")
expect(status_val in ("archiving", "archived"), "E1.1 状态为 archiving/archived", f"(status={status_val})")

# E2 cleanup-status 轮询
for i in range(30):
    code, r = get(f"/api/contests/{CID}/cleanup-status")
    if r.get("status") == "completed":
        break
    time.sleep(1)
expect(r.get("status") == "completed", "E2 清理完成", f"(status={r.get('status')} errors={r.get('errors')})")

# E3 archived 终态后再 cleanup 不会失败（任务已结束，清理幂等）
code, r = post(f"/api/contests/{CID}/cleanup")
expect(code in (200, 400), "E3 archived 后再 cleanup", f"({code} msg={r.get('message','')})")

# E4 archived → 任意状态都拒绝
code, r = put(f"/api/contests/{CID}/status", {"status": "running"})
expect(code == 400, "E4 archived→running 拒绝", f"({code})")

# ─────────── 模块 F：房间/座位 ───────────
print("\n===== F. 房间/座位 =====")
# 重置：先验证 rooms/group-mappings/assign-seats/export-check
# F1 rooms 关联
code, r = put(f"/api/contests/{CID}/rooms", {"room_ids": [3]})
expect(code == 200, "F1 关联房间", f"({code})")
# F2 group-mappings
code, r = put(f"/api/contests/{CID}/group-mappings", {"mappings": [{"group_name": "正式组", "room_ids": [3]}]})
expect(code == 200, "F2 关联分组", f"({code})")
# F3 assign-seats
code, r = post(f"/api/contests/{CID}/assign-seats", {})
expect(code == 200, "F3 分配座位", f"({code} msg={r.get('message','')})")
# F4 seat-assignments 列表
code, r = get(f"/api/contests/{CID}/seat-assignments")
expect(code == 200 and isinstance(r, (list, dict)), "F4 座位分配列表", f"({code})")
# F5 export-check
code, r = get(f"/api/contests/{CID}/export-check")
expect(code == 200, "F5 导出检查", f"({code})")
# F6 export-fields
code, r = put(f"/api/contests/{CID}/export-fields", {"fields": ["座位号", "账号", "密码"]})
expect(code == 200, "F6 导出字段配置", f"({code})")

# ─────────── 清理 ───────────
print("\n===== 清理 =====")
delete(f"/api/contests/{CID}")
print(f"  🧹 比赛 {CID} 已删除")

# ─────────── 汇总 ───────────
print(f"\n===== 扩测结果: pass={PASS} fail={FAIL} =====")
sys.exit(0 if FAIL == 0 else 1)