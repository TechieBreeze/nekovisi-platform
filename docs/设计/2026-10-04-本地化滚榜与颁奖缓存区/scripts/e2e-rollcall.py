#!/usr/bin/env python3
"""滚榜后端 E2E：缓存 → 组装 → 槽位 → 读回，并校验滚榜业务语义。

不连 OJ：直接用预置的 last-good-event-feed.ndjson，验证转换器与槽位服务。
"""
import os
import json
import pathlib
import sys
import urllib.error
import urllib.request
from http.cookiejar import CookieJar

BASE = "http://127.0.0.1:8800"
CONTEST_ID = int(pathlib.Path("/tmp/rc-contest-id").read_text().strip())
SLOT = 3

jar = CookieJar()
op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


def call(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(BASE + path, data=data, method=method,
                                 headers={"Content-Type": "application/json"})

    def parse(raw):
        # 204 No Content 没有响应体，不能直接 json.loads
        s = raw.decode().strip()
        return json.loads(s) if s else None

    try:
        with op.open(req) as r:
            return r.status, parse(r.read())
    except urllib.error.HTTPError as e:
        return e.code, parse(e.read())


checks = []


def check(name, ok, detail=""):
    checks.append((name, ok, detail))


st, _ = call("POST", "/api/auth/login",
             {"username": "admin", "password": os.environ.get("ROLLCALL_PASSWORD", "")})
check("登录", st == 200, f"HTTP {st}")

# ── 1. 存快照（第一次应成功）──
st, r = call("POST", f"/api/rollcall/snapshot-from-cache/{CONTEST_ID}"
                     f"?slot={SLOT}&source=last_good")
check("首次存入槽位", st == 200, f"HTTP {st} {r.get('detail', '')}")
if st != 200:
    for n, ok, d in checks:
        print(f"  {'✓' if ok else '✗'} {n} {d}")
    sys.exit(1)

meta = r["slot"]
check("元数据带比赛名", meta.get("contest_name") == "E2E 验证赛", str(meta.get("contest_name")))
check("元数据队伍数 = 4", meta.get("team_count") == 4, f"{meta.get('team_count')} 队")
check("元数据题目数 = 3", meta.get("problem_count") == 3, f"{meta.get('problem_count')} 题")
check("冻结期已启用", meta.get("freeze_enabled") is True, str(meta.get("freeze_enabled")))
# 冻结期内 2 条提交（T1/B 和 T3/C）
check("待揭晓数 = 2", meta.get("pending_count") == 2, f"{meta.get('pending_count')} 条")

# ── 2. 覆盖保护 ──
st, r = call("POST", f"/api/rollcall/snapshot-from-cache/{CONTEST_ID}"
                     f"?slot={SLOT}&source=last_good")
check("未加 overwrite 时拒绝覆盖（409）", st == 409, f"HTTP {st}: {r.get('detail', '')[:60]}")

# ── 3. 显式覆盖 ──
st, r = call("POST", f"/api/rollcall/snapshot-from-cache/{CONTEST_ID}"
                     f"?slot={SLOT}&source=last_good&overwrite=true")
check("overwrite=true 可覆盖", st == 200, f"HTTP {st}")

# ── 4. 读回并校验滚榜语义 ──
st, r = call("GET", f"/api/rollcall/slots/{SLOT}")
check("读回槽位", st == 200, f"HTTP {st}")
d = r["data"]

teams = d["teams"]
check("完整榜单：4 支队伍（含零提交）", len(teams) == 4, f"{len(teams)} 队: {[t['id'] for t in teams]}")
check("T4 零提交队伍在榜", any(t["id"] == "T4" for t in teams), "「哈尔滨工业大学」应在榜")

res = d["results"]
check("T4 的 3 个格子都是 null", all(res["T4"][p] is None for p in ["A", "B", "C"]),
      str({p: res["T4"][p] for p in "ABC"}))

# 初始名次（按**当前已揭晓**的结果排，封榜后的格子仍是 PENDING 不计分）：
#   T1: A 1 次 AC                        → 1 解
#   T2: A 错了两次才过（罚时 80+20=100）  → 1 解
#   T3: 只有封榜后的 C(WA)                → 0 解
#   T4: 零提交                            → 0 解
# 排序：解题降序 → 罚时升序 → 队名升序
#   T1(1/30) < T2(1/100) < 解题同为 0 的 T3/T4 → 队名「哈尔滨工业大学」<「浙江大学」
order = d["initialOrder"]
check("初始名次 = T1,T2,T4,T3（0 解按队名排）",
      order == ["T1", "T2", "T4", "T3"], str(order))

# T1: A 1次AC@30分 + B 1次AC@4:10=250分(封榜后PENDING)
t1a = res["T1"]["A"]
check("T1-A 状态 SOLVED", t1a["status"] == "SOLVED", str(t1a))
check("T1-A 用时 30 分钟", t1a["time"] == 30, str(t1a["time"]))
check("T1-A 尝试 1 次", t1a["attempts"] == 1, str(t1a["attempts"]))
t1b = res["T1"]["B"]
check("T1-B 封榜后为 PENDING", t1b["status"] == "PENDING", str(t1b))
check("T1-B 用时 250 分钟（4:10）", t1b["time"] == 250, str(t1b["time"]))

# T2: A 错了两次才过 → attempts=2, time=80分钟(1:20), 罚时=80+20=100
t2a = res["T2"]["A"]
check("T2-A attempts=2（累计错误+正确）", t2a["attempts"] == 2, str(t2a["attempts"]))
check("T2-A time=80 分钟（AC 那次）", t2a["time"] == 80, str(t2a["time"]))
check("T2-A 状态 SOLVED", t2a["status"] == "SOLVED", str(t2a["status"]))

# T3: C 封榜后 WA → PENDING（**失败的也要占步数**）
t3c = res["T3"]["C"]
check("T3-C 封榜后 PENDING（最终 WA）", t3c["status"] == "PENDING", str(t3c))

pend = d["pending"]
check("pending 队列 = 2 条", len(pend) == 2, str(pend))
by_key = {(p["team"], p["problem"]): p for p in pend}
check("pending 含 T1/B（AC）", ("T1", "B") in by_key and by_key[("T1", "B")]["solved"] is True,
      str(by_key.get(("T1", "B"))))
check("pending 含 T3/C（最终失败也要占步数）",
      ("T3", "C") in by_key and by_key[("T3", "C")]["solved"] is False,
      str(by_key.get(("T3", "C"))))
check("pending 不含冻结前的 T1/A、T2/A",
      ("T1", "A") not in by_key and ("T2", "A") not in by_key, str(sorted(by_key)))
check("pending.time 是分钟", by_key[("T1", "B")]["time"] == 250,
      str(by_key[("T1", "B")]["time"]))

# 首杀
fts = d.get("first_to_solve") or d.get("firstToSolve") or {}
check("首杀归 T1/A（30 分钟）", isinstance(fts, dict) and "A" in fts
      and fts["A"]["team"] == "T1" and fts["A"]["time"] == 30, str(fts))
check("封榜前的首杀标记在 cell 上", t1a.get("fts") is True, str(t1a.get("fts")))
check("封榜后的 B 不提前标首杀（滚榜揭晓时才判）",
      "B" not in fts and t1b.get("fts") is False,
      f"firstToSolve={list(fts.keys())}, T1-B.fts={t1b.get('fts')}")

# 题目顺序
check("题目顺序 A,B,C", d["problems"] == ["A", "B", "C"], str(d["problems"]))

# ── 5. 槽位列表 ──
st, slots = call("GET", "/api/rollcall/slots")
check("列出 4 个槽位", st == 200 and len(slots) == 4, f"{len(slots) if isinstance(slots,list) else '?'} 个")
s3 = next((s for s in slots if s["slot"] == SLOT), None)
check(f"槽位 {SLOT} 标记为已占用", s3 and s3["occupied"] is True, str(s3))

# ── 6. 清空 ──
st, _ = call("DELETE", f"/api/rollcall/slots/{SLOT}")
check("清空槽位", st == 204, f"HTTP {st}")
st, r = call("GET", f"/api/rollcall/slots/{SLOT}")
check("清空后读回 404", st == 404, f"HTTP {st}")

# ── 汇总 ──
print("\n================ E2E 验收 ================")
bad = 0
for n, ok, det in checks:
    if not ok:
        bad += 1
    print(f"  {'✓' if ok else '✗'} {n:38} {det}")
print(f"\n{len(checks)-bad}/{len(checks)} 通过")
sys.exit(1 if bad else 0)
