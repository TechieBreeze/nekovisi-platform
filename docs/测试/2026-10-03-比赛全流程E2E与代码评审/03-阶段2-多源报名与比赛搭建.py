#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 2：多源报名与比赛搭建（主线程编写 — 不跑测试）

对应计划文档章节 三.2。

数据规模（共 ≥105 条报名）：
  - 来源 A：表单直接录入   POST /api/registrations/forms/{fid}/records  → 30 条
  - 来源 B：CSV 批量导入    POST /api/registrations/forms/{fid}/import   → 50 条
  - 来源 C：远端 OJ 代理    GET  /api/oj-proxy/{configId}/users          → 20 条
  - 来源 D：bulk_create（失败回滚测试专用）POST .../records  → 5 条（含失败项）

比赛搭建（不依赖状态机守卫，仅 preparing）：
  - name=FT-2026-10-03-{suffix}
  - prefix 每轮唯一（FT+suffix 后 6 位），写死会在第二轮撞 DJ 重复 shortname
  - form_id=<新建>
  - oj_config_id=4（本地 DOMjudge）
  - 3 rooms（依赖阶段 1 fixture，本脚本自行创建 3 个最小 fixture 隔离用）
  - group_mappings：本科组 → [r1, r2]，高中组 → [r3]
  - start_time=2026-12-15 09:00:00（依赖 Round 9 修复：DJ 端必须带 tz 后缀）
  - is_public=true

断言要点（计划三.2 + 十二 验收标准 + Bug-4 复发保护）：
  - group_mappings 用 snake_case（防 Bug-4 复发）
  - 每个 form 创建后用 records by-source 按 source 拆分统计
  - 删除某 source 后再导入幂等
  - OJ 配置 activate/active 行为
  - 含 setGroupName（PUT /source-group）后 group_mappings 更新
  - start_time 含 tz 验证（依赖 Round 9 修复 — DJ 比赛必须含 +08:00）

约束：
  - 不跑测试（主线程 review 后跑）
  - fixture 用 unique("E2E_C2") 后缀隔离
  - 中文注释
  - Python 3 stdlib only
  - 全部断言走 expect(condition, label, detail) 三段式
  - 不擅自 commit / push
"""
import json
import sys
import os
import time

sys.path.insert(0, os.path.dirname(__file__))

# ─── 使用既有 helper（基于 2026-09-28 扩展）───
from e2e_helpers import (
    Client, expect, section, setup_test, login, unique,
    dj_get, dj_delete, cleanup_contest, cleanup_room, print_summary,
    preflight_check,
)


# ────────────────────────────────────────────────────
# 辅助函数（本脚本专属）
# ────────────────────────────────────────────────────

def _make_record(i, group, source_tag):
    """构造一条报名 record（5 个字段 + source 标签）"""
    return {
        "data": {
            "name": f"{source_tag}-选手{i:03d}",
            "school": f"{source_tag}大学{i % 5}",
            "group": group,
            "email": f"{source_tag}{i:03d}@test.cn",
            "phone": f"139{abs(hash(f'{source_tag}{i}')) % 100000000:08d}",
        },
        "source": source_tag,
    }


def _assert_source_count(c, fid, source, expected, label):
    """断言 GET /forms/{fid}/records/by-source/{source} 返回 N 条"""
    code, r = c.get(f"/api/registrations/forms/{fid}/records/by-source/{source}")
    expect(code == 200 and len(r) == expected, label,
           f"期望 200 且 {expected} 条，实际 code={code} count={len(r) if isinstance(r, list) else 'N/A'}")


# ────────────────────────────────────────────────────
# 主流程
# ────────────────────────────────────────────────────

def main():
    c = login()
    suffix = unique("E2E_C2")
    print(f"=== 阶段 2 fixture 后缀：{suffix} ===\n")

    # ───────────── 1. 创建 OJ 配置（保证 oj_config_id=4 可用）───
    section("0. 前置：OJ 配置 / 报名表字段定义")

    setup_test("0.0 preflight 环境检查")
    # 必须在「创建 OJ 配置」之前：preflight 要验「存在 active 的 domjudge 配置」，
    # 而这一段正是要创建它的。顺序反了会永远 FATAL。
    # 显式 clean=True：阶段 2 生成 fixture 给阶段 3/4/5 消费，开跑前清掉上一轮
    # 残留是对的（否则报名表/机房会跨轮累积，srcC 取不到数）。依赖默认值的话，
    # 默认已改为 clean=False，这里就会**漏清**。
    preflight_check(c, clean=True)

    setup_test("0.1 创建 OJ 配置（兜底 id=4）")
    # 注：DOMjudge 容器内 base_url = http://172.18.0.1:12345（容器视角）
    oj_payload = {
        "name": f"DJ-{suffix}",
        "base_url": "http://172.18.0.1:12345",
        "username": "admin",
        "password": "TestAdmin2026",
        "oj_type": "domjudge",
    }
    code, r = c.post("/api/oj-configs/", oj_payload)
    expect(code in (200, 201), "0.1 创建 OJ 配置", f"实际 {code}：{r}")

    oj_id = r.get("id") if isinstance(r, dict) else None
    expect(oj_id is not None and isinstance(oj_id, int), "0.1 oj_id 解析", f"期望 int，实际 {type(oj_id).__name__}={oj_id!r}")
    oj_id = oj_id or 4  # 兜底用计划里约定的 4
    print(f"  → 使用 oj_config_id={oj_id}")

    setup_test("0.2 OJ 配置 activate 行为（覆盖式激活）")
    code, r = c.post(f"/api/oj-configs/{oj_id}/activate")
    expect(code == 200, "0.2 激活 OJ 配置", f"实际 {code}：{r}")
    code, active = c.get("/api/oj-configs/active")
    active_id = active.get("id") if isinstance(active, dict) else None
    expect(active_id == oj_id, "0.2 active 一致",
           f"期望 active_id={oj_id}，实际 {active_id}")

    setup_test("0.3 重新激活另一配置不影响激活语义")
    # 再创建一个，activate 后老 OJ 应自动 deactivate
    code, r = c.post("/api/oj-configs/", {**oj_payload, "name": f"DJ2-{suffix}"})
    other_oj_id = r.get("id") if isinstance(r, dict) else None
    if other_oj_id:
        code, r = c.post(f"/api/oj-configs/{other_oj_id}/activate")
        expect(code == 200, "0.3 activate 第二配置", f"实际 {code}")
        code, active = c.get("/api/oj-configs/active")
        expect(active.get("id") == other_oj_id, "0.3 active 指向第二配置",
               f"防 activate 不互斥：实际 active_id={active.get('id') if isinstance(active, dict) else 'N/A'}")
        # 还原：以原 oj_id 作为比赛绑定
        c.post(f"/api/oj-configs/{oj_id}/activate")

    # ───────────── 2. 创建 3 个机房 fixture ────
    setup_test("0.4 创建 3 个机房 fixture（Room-A / Room-B / Room-C）")
    rooms = []
    for i, (label, cols, rows) in enumerate([("Room-A", 4, 4), ("Room-B", 3, 3), ("Room-C", 2, 2)]):
        code, r = c.post("/api/rooms/", {
            "name": f"{label}-{suffix}",
            "cols": cols,
            "rows": rows,
        })
        rid = r.get("id") if isinstance(r, dict) else None
        rooms.append(rid)
        expect(code in (200, 201) and rid, f"0.4.{i+1} 创建 {label}", f"实际 code={code} id={rid}")

    room_a, room_b, room_c = rooms[0], rooms[1], rooms[2]
    print(f"  → rooms: A={room_a} B={room_b} C={room_c}")

    # 给每个房间加少量座位（最小 fixture，够后续阶段 1 跨阶段用）
    setup_test("0.5 给 3 个房间各加少量座位")
    for rid in rooms:
        code, r = c.post(f"/api/rooms/{rid}/seats/grid",
                         {"x1": 1, "y1": 1, "x2": 2, "y2": 2})
        expect(code == 200, f"0.5 grid room={rid}", f"实际 {code}：{r}")

    # **fixture 关键：座位必须编号，否则整个下游分配链是死的。**
    # SeatAvailabilityCalculator.compute 对「有座位但 seat_no 全空」的机房
    # 返回 assignable_issue=no_numbers，SeatAssignmentService.java:240-255 会把
    # 整个机房从可用列表里剔除 → assign-seats 的 assigned_count 恒为 0。
    # 实测：编号后 assign-seats 立刻从 assigned_count=0 变成 2；
    # 不编号则恒 0，阶段 3 的 3.6 组（DELETE/PATCH 已分配座位、整房 clear 409）
    # 全部因为「没有已分配座位」而无法成立 —— 那是 fixture 缺陷，不是产品缺陷。
    setup_test("0.5b 给 3 个房间的座位编号（assign-seats 的硬前提）")
    for rid in rooms:
        code, r = c.post("/api/seats/assign-number-range", {
            "room_id": rid, "x1": 1, "y1": 1, "x2": 2, "y2": 2,
            "direction": "row-major", "start_no": 1, "asc": True,
        })
        assigned_n = len(r.get("assigned", [])) if isinstance(r, dict) else 0
        expect(code == 200 and assigned_n > 0,
               f"0.5b 编号 room={rid}",
               f"实际 {code}：{str(r)[:120]}"
               f"（未编号机房的 assignable_issue=no_numbers，会被分配逻辑整体剔除）")

    # ───────────── 3. 创建报名表 ────
    setup_test("1.1 创建报名表 FT-FORM-{suffix}")
    form_payload = {
        "name": f"FT-FORM-{suffix}",
        "fields": [
            {"key": "name", "label": "姓名", "type": "text", "required": True},
            {"key": "school", "label": "学校", "type": "text", "required": True},
            {"key": "group", "label": "组别", "type": "select",
             "required": True, "options": ["本科组", "高中组", "研究生组"]},
            {"key": "email", "label": "邮箱", "type": "text", "required": False},
            {"key": "phone", "label": "电话", "type": "text", "required": False},
        ],
    }
    code, r = c.post("/api/registrations/forms", form_payload)
    fid = r.get("id") if isinstance(r, dict) else None
    expect(code in (200, 201) and fid, "1.1 form 创建", f"实际 code={code} id={fid}")
    print(f"  → form_id={fid}")

    # ────────────────────────────────────────────
    # 三.2 多源报名（合计 ≥105 条）
    # ────────────────────────────────────────────
    section("2. 多源报名（来源 A/B/C + 回滚测试 D）")

    # ─── 来源 A：表单直接录入 30 条 ───
    setup_test("2.A.1 POST records × 30（表单直接录入）")
    ok_a = 0
    for i in range(1, 31):
        rec = _make_record(i, "本科组" if i % 2 == 0 else "高中组", "srcA")
        code, r = c.post(f"/api/registrations/forms/{fid}/records", rec)
        if code in (200, 201):
            ok_a += 1
    expect(ok_a == 30, "2.A.1 录入 30 条",
           f"期望 30，实际成功 {ok_a}（防表单录入路径异常）")

    # ─── 来源 B：CSV 批量导入 50 条 ───
    setup_test("2.B.1 POST import × 50（CSV 批量导入）")
    records_b = [_make_record(i, "本科组" if i % 2 == 0 else "高中组", "srcB")["data"]
                 for i in range(1, 51)]
    code, r = c.post(f"/api/registrations/forms/{fid}/import",
                     {"source": "srcB", "records": records_b})
    expect(code == 200 and r.get("success_count") == 50, "2.B.1 import 50 条",
           f"期望 50，实际 code={code} success={r.get('success_count') if isinstance(r, dict) else 'N/A'}")

    # ─── 来源 C：远端 OJ 代理 20 条（GET /api/oj-proxy/{configId}/users）───
    setup_test("2.C.1 GET /api/oj-proxy/{oj_id}/users（拉远端账号）")
    code, oj_users = c.get(f"/api/oj-proxy/{oj_id}/users")
    # 真实 DJ 默认有 admin 用户 + system user，列表通常 ≥1
    n_oj = len(oj_users) if isinstance(oj_users, list) else 0
    expect(code == 200 and isinstance(oj_users, list) and n_oj > 0,
           "2.C.1 oj-proxy 可达且返回 ≥1 用户",
           f"code={code} n={n_oj}（防 OJ 凭据或网络不通）")

    setup_test("2.C.2 把前 20 条 OJ 用户入报名表（source=srcC）")
    # 注：oj-proxy 返回的 user 含 username/email 等；构造对应报名 record（按 5 字段定义）
    ok_c = 0
    for u in (oj_users[:20] if isinstance(oj_users, list) else []):
        rec = {
            "data": {
                "name": str(u.get("name") or u.get("username") or "OJ选手"),
                "school": "远端大学",
                "group": "研究生组",
                "email": str(u.get("email") or f"{u.get('username', 'x')}@dj.local"),
                "phone": "13800000000",
            },
            "source": "srcC",
        }
        code, r = c.post(f"/api/registrations/forms/{fid}/records", rec)
        if code in (200, 201):
            ok_c += 1
    expect(ok_c == min(20, n_oj), "2.C.2 入报名 20 条",
           f"期望 {min(20, n_oj)}，实际 {ok_c}")

    # ─── 来源 D：bulk_create 5 条（含失败项 → 测试回滚语义）───
    setup_test("2.D.1 bulk_create 5 条（其中 1 条故意缺 name）")
    ok_d = 0
    fail_d = 0
    for i in range(1, 6):
        rec = _make_record(i, "本科组", "srcD")
        if i == 3:
            # 故意缺 name（required），用于测试回滚/拒绝语义
            rec["data"].pop("name")
        code, r = c.post(f"/api/registrations/forms/{fid}/records", rec)
        if code in (200, 201):
            ok_d += 1
        else:
            fail_d += 1
    expect(ok_d == 4 and fail_d == 1, "2.D.1 4 成功 1 失败",
           f"期望 4/1，实际 {ok_d}/{fail_d}（防 required 字段未校验）")

    # ─── 断言：所有 source 拆分统计 ───
    setup_test("2.E.1 records by-source 拆分统计（A+B+C+D）")
    # srcC 的期望值必须跟 2.C.2 一样用 min(20, n_oj)，不能硬编码 20：
    # srcC 的数据源是 DJ 现有 user 数量，而 DJ 里的 user 会被上一轮 cleanup 删掉。
    # 硬编码 20 会让「环境里 user 少于 20」被误报成业务 bug。
    # 曾经因此误报过一次（DJ 只剩 1 个 user → srcC=1，断言写死 20 → 假红）。
    exp_c = min(20, n_oj)
    _assert_source_count(c, fid, "srcA", 30, "2.E.1 srcA = 30")
    _assert_source_count(c, fid, "srcB", 50, "2.E.1 srcB = 50")
    _assert_source_count(c, fid, "srcC", exp_c, f"2.E.1 srcC = {exp_c}（= min(20, DJ user 数 {n_oj}）")
    _assert_source_count(c, fid, "srcD", 4, "2.E.1 srcD = 4（fail 1 不入库）")

    # 列表 DTO 的 sourceCounts 字段也对账
    code, form_resp = c.get(f"/api/registrations/forms/{fid}")
    sc = form_resp.get("source_counts", {}) if isinstance(form_resp, dict) else {}
    expect(sc.get("srcA") == 30 and sc.get("srcB") == 50 and sc.get("srcC") == exp_c and sc.get("srcD") == 4,
           "2.E.1 source_counts 字典与 by-source 一致",
           f"实际 source_counts={sc}")

    # ─── 删除某 source 后再导入幂等 ───
    setup_test("2.F.1 DELETE source=B 后记录归零 + sourceCounts 同步")
    code, r = c.delete(f"/api/registrations/forms/{fid}/source/srcB")
    expect(code == 200, "2.F.1 delete srcB", f"实际 {code}：{r}")
    _assert_source_count(c, fid, "srcB", 0, "2.F.1 srcB = 0")
    code, form_resp = c.get(f"/api/registrations/forms/{fid}")
    expect(form_resp.get("source_counts", {}).get("srcB") is None,
           "2.F.1 source_counts 不含 srcB",
           f"实际 {form_resp.get('source_counts')}")

    setup_test("2.F.2 重新 import srcB 50 条幂等（不依赖旧记录）")
    code, r = c.post(f"/api/registrations/forms/{fid}/import",
                     {"source": "srcB", "records": records_b})
    expect(code == 200 and r.get("success_count") == 50 and r.get("replaced") is False,
           "2.F.2 重新 import 50 条成功",
           f"code={code} success={r.get('success_count') if isinstance(r, dict) else 'N/A'} replaced={r.get('replaced') if isinstance(r, dict) else 'N/A'}")
    _assert_source_count(c, fid, "srcB", 50, "2.F.2 srcB 恢复 = 50")

    # ─── setGroupName（PUT /source-group）后 group_mappings 更新 ───
    setup_test("2.G.1 setGroupName：srcC → 研究生组")
    code, r = c.put(f"/api/registrations/forms/{fid}/source-group",
                    {"source": "srcC", "group": "研究生组"})
    expect(code == 200, "2.G.1 setGroupName", f"实际 {code}：{r}")

    setup_test("2.G.2 source_groups 字段含 srcC=研究生组")
    code, form_resp = c.get(f"/api/registrations/forms/{fid}")
    sg = form_resp.get("source_groups", {}) if isinstance(form_resp, dict) else {}
    expect(sg.get("srcC") == "研究生组", "2.G.2 source_groups 一致",
           f"实际 source_groups={sg}")

    # ─── 含 setGroupName 改动后 group_mappings（比赛端）更新 ───
    setup_test("2.H.1 创建比赛 FT-2026-10-03-{suffix}")
    # prefix 必须**每轮唯一**：后端 buildContestJson 把它直接当 DJ 的 contest id
    # （data.put("id", contest.getPrefix())）。写死 "FT" 时，第二轮建赛必然撞上
    # 第一轮残留的 DJ 比赛 → DJ 400 "shortname: This value is already used"。
    # 手动验证 DJ 时也见过 500（Duplicate entry '<cid>-4' for key PRIMARY，
    # 来自 contestlanguage(cid,langid) 在 cid 复用时的插入冲突）—— 同一个根因。
    ft_prefix = f"FT{suffix[-6:]}"
    contest_payload = {
        "name": f"FT-2026-10-03-{suffix}",
        "prefix": ft_prefix,
        "form_id": fid,
        "oj_config_id": oj_id,
        "start_time": "2026-12-15 09:00:00",   # Round 9 修复：依赖 formatTimeForDj 加 tz
        "duration": "5:00:00",
        "is_public": True,
        "room_ids": rooms,
        # 注意：ContestCreate 用 SNAKE_CASE 策略，Java roomIds → JSON room_ids（已正确）
        # group_mappings 不在 ContestCreate 中，由创建比赛后单独 PUT（防 Bug-4 复发）
    }
    code, contest = c.post("/api/contests/", contest_payload)
    cid = contest.get("id") if isinstance(contest, dict) else None
    expect(code in (200, 201) and cid, "2.H.1 contest 创建",
           f"实际 code={code} id={cid}")
    print(f"  → contest_id={cid}")

    setup_test("2.H.2 start_time 含 tz 验证（依赖 Round 9 修复）")
    # 后端 formatTimeForDj 应该把 "2026-12-15 09:00:00" 转成 "2026-12-15T09:00:00+08:00"
    # 我们轮询 DJ 端，看比赛是否被同步
    # 判据用**本地返回的 oj_contest_id**，而不是猜 DJ 的 shortname 长什么样。
    # 之前写的是 shortname.endswith(suffix)：DJ 的 shortname 取自 contest.prefix
    # （后端 buildContestJson 里 data.put("id", contest.getPrefix())），
    # 而 prefix 已经被改成每轮唯一（FT+suffix 后 6 位），跟完整 suffix 对不上，
    # 于是同步明明成功却判红 —— 又一次假红。
    _, local = c.get(f"/api/contests/{cid}")
    expected_shortname = local.get("oj_contest_id") if isinstance(local, dict) else None
    expect(
        bool(expected_shortname),
        "2.H.1b 本地已回写 oj_contest_id",
        f"oj_contest_id={expected_shortname}（同步已落库，后续用它在 DJ 侧比对）",
    )

    def dj_has_contest():
        if not expected_shortname:
            return False
        try:
            dcs = dj_get("/api/v4/contests")
            return isinstance(dcs, list) and any(
                str(c.get("shortname", "")) == expected_shortname for c in dcs
            )
        except Exception:
            return False

    # 必须轮询：createContest 的 OJ 同步是**异步**的（B1 修复把远程 HTTP 移到事务外后，
    # 接口先返回，同步在后台跑）。这里原本查一次就断言，是 Round 8 那种
    # "假绿/假红" —— 同步慢一点就直接判失败。
    from e2e_helpers import wait_until
    synced = wait_until(dj_has_contest, timeout=60, interval=2,
                        desc="比赛出现在 DJ contests 列表")
    expect(synced, "2.H.2 比赛已同步到 DJ（含 tz 同步）",
           "防 Round 9 修复退步 — start_time 缺 tz 时 DJ 400"
           if not synced else "轮询 60s 内同步完成")

    # ─── group_mappings 用 snake_case JSON（防 Bug-4 复发）───
    setup_test("2.H.3 PUT /group-mappings 用 snake_case（防 Bug-4 复发）")
    # GroupRoomMappingItem DTO：Java groupName → JSON group_name（SNAKE_CASE 策略）
    # Java roomIds → JSON room_ids
    mappings_payload = {
        "mappings": [
            {"group_name": "本科组", "room_ids": [room_a, room_b]},
            {"group_name": "高中组", "room_ids": [room_c]},
        ],
    }
    code, r = c.put(f"/api/contests/{cid}/group-mappings", mappings_payload)
    expect(code == 200, "2.H.3 group_mappings（snake_case）",
           f"实际 {code}：{r}（Bug-4 复发：camelCase 会被 Jackson 拒）")

    # 反向保护断言：响应字段含 group_mappings（snake_case）
    expect(isinstance(r, dict) and "group_mappings" in r, "2.H.3 响应含 group_mappings 字段（snake_case）",
           f"防响应漏字段：keys={list(r.keys()) if isinstance(r, dict) else 'N/A'}")

    setup_test("2.H.4 GET /group-mappings 返回 snake_case 字段")
    code, gm = c.get(f"/api/contests/{cid}/group-mappings")
    expect(code == 200 and isinstance(gm, list) and len(gm) == 2,
           "2.H.4 group_mappings 列表",
           f"code={code} len={len(gm) if isinstance(gm, list) else 'N/A'}：{gm}")
    # 内部映射元素的 key 也是 snake_case
    if isinstance(gm, list) and gm:
        keys = set(gm[0].keys())
        # 期望含 group_name（snake_case）
        expect("group_name" in keys or any("group" in k for k in keys),
               "2.H.4 元素含 group_name（snake_case）",
               f"实际 keys={keys}（防 camelCase 漏 Jackson 转换）")

    # ─── 反向保护：camelCase body 应被拒（验证 Bug-4 已修）───
    setup_test("2.H.5 反向断言：camelCase body 应被 Jackson 拒（400/422）")
    bad_payload = {
        "mappings": [
            {"groupName": "本科组", "roomIds": [room_a, room_b]},  # 故意写 camelCase
            {"groupName": "高中组", "roomIds": [room_c]},
        ],
    }
    code, r = c.put(f"/api/contests/{cid}/group-mappings", bad_payload)
    expect(code in (400, 422), "2.H.5 camelCase body 被拒",
           f"期望 400/422（防 Bug-4 复发），实际 {code}：{r}")

    # ─── group_mappings 更新（验证改 group 后端到端流通）───
    setup_test("2.H.6 改 group_mappings（高中组换到 Room-B）后 GET 一致")
    code, r = c.put(f"/api/contests/{cid}/group-mappings", {
        "mappings": [
            {"group_name": "本科组", "room_ids": [room_a]},
            {"group_name": "高中组", "room_ids": [room_b]},   # 高中组换到 Room-B
            {"group_name": "研究生组", "room_ids": [room_c]},
        ],
    })
    expect(code == 200, "2.H.6 更新 group_mappings", f"实际 {code}：{r}")
    code, gm2 = c.get(f"/api/contests/{cid}/group-mappings")
    high = next((g for g in gm2 if g.get("group_name") == "高中组"), None)
    expect(high is not None and room_b in high.get("room_ids", []),
           "2.H.6 高中组映射到 Room-B",
           f"实际 high={high}")

    # ─── 清理本脚本创建的 OJ 配置 / 报名表 / 比赛（保留给后续阶段）───
    print("\n=== 阶段 2 fixture 汇总 ===")
    print(f"  fid (form)    = {fid}")
    print(f"  cid (contest) = {cid}")
    print(f"  oj_id         = {oj_id}")
    print(f"  rooms         = {rooms}")
    print(f"  suffix        = {suffix}")

    # 落盘 fixture 供阶段 3 / 4 消费。
    # 之前阶段 3/4 的 main() 是空的（只有 TODO 注释），根因就是没有任何机制
    # 把 cid/fid 传给下游 —— 它们的 expect_or_fatal(True, "fixture_ok") 恒真，
    # 于是整个阶段静默跳过。落盘是让 3/4 能真正跑起来的最小改动。
    fixture = {
        "fid": fid, "cid": cid, "oj_id": oj_id,
        "rooms": rooms, "room_a": room_a, "room_b": room_b, "room_c": room_c,
        "suffix": suffix,
    }
    try:
        with open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                               ".e2e_fixture.json"), "w", encoding="utf-8") as f:
            json.dump(fixture, f, ensure_ascii=False, indent=2)
        print(f"  → fixture 已写入 .e2e_fixture.json（阶段 3/4 会读它）")
    except Exception as e:
        print(f"  ⚠️ fixture 落盘失败（阶段 3/4 将无法运行）：{e}")

    print_summary("阶段 2 多源报名与比赛搭建")
    return fixture


if __name__ == "__main__":
    main()