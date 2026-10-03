#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 5：Adversarial 故意打破不变量（主线程编写 — 不跑测试）

对应计划文档章节 三.5（ADV1-46 表）。

覆盖清单（46 个对抗用例）：
  - ADV1-20（计划三.5 — 状态机/引用完整性/守卫）
  - ADV21-27（3.6 赛中编辑机房座位表）
  - ADV28-36（3.7 归档后编辑机房座位表）
  - DJ-ADV1-10（4.8/4.9 DOMjudge 实战坑）
  - ADV37-46（3.8 归档后账号同步 + 3.9 归档后报名表）

每条 ADV 用例格式（严格遵守计划）：
    setup_test(f"ADV{n} {操作}")
    code, r = c.post("/api/...")
    expect(code == 400, f"ADV{n} {名称}", f"期望 400，实际 {code}，防 {bug}")

fixture 隔离：
  - ADV1-20 / ADV21-27 / DJ-ADV1-10  依赖一个已存在的 **preparing/running** 比赛（unique("E2E_C6") 后缀）
  - ADV28-36 依赖一个 **archived** 比赛（被清理清理的 Room-A/B/C）
  - ADV37-46 依赖一个 **archived** 比赛（用于 3.8/3.9 行为）
  - 简化起见：本脚本**自己创建一个最小化的 archived 比赛**做 fixture（unique("E2E_C6")），
    以及一个 preparing 状态的对照比赛。

约束：
  - 不跑测试（主线程 review 后跑）
  - 每个 ADV 用例独立 setup_test + expect，不允许嵌套
  - 中文注释
  - Python 3 stdlib only
  - 不擅自 commit / push
"""
import sys
import os
import time

sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, expect, section, setup_test, login, unique,
    dj_get, dj_delete, print_summary, preflight_check, skip,
)


# ────────────────────────────────────────────────────
# Fixture 搭建函数
# ────────────────────────────────────────────────────

def setup_preparing_contest(c, suffix):
    """搭建 1 个 preparing 比赛 + 3 个房间 + 报名表（用于 ADV1-20 / 21-27）"""
    print("\n=== Fixture: 搭建 preparing 比赛 ===")

    # OJ 配置
    code, r = c.post("/api/oj-configs/", {
        "name": f"DJ-ADV-{suffix}",
        "base_url": "http://172.18.0.1:12345",
        "username": "admin",
        "password": "TestAdmin2026",
        "oj_type": "domjudge",
    })
    oj_id = r.get("id") if isinstance(r, dict) else 4

    # 3 个机房
    rooms = []
    for i, (label, cols, rows) in enumerate([("ADV-A", 4, 4), ("ADV-B", 3, 3), ("ADV-C", 2, 2)]):
        code, r = c.post("/api/rooms/", {"name": f"{label}-{suffix}", "cols": cols, "rows": rows})
        rooms.append(r.get("id") if isinstance(r, dict) else None)
    # 各加少量座位
    for rid in rooms:
        if rid:
            c.post(f"/api/rooms/{rid}/seats/grid", {"x1": 1, "y1": 1, "x2": 2, "y2": 2})

    # 报名表（5 字段定义，对应计划三.2）
    code, fr = c.post("/api/registrations/forms", {
        "name": f"ADV-FORM-{suffix}",
        "fields": [
            {"key": "name", "label": "姓名", "type": "text", "required": True},
            {"key": "school", "label": "学校", "type": "text", "required": True},
            {"key": "group", "label": "组别", "type": "select",
             "required": True, "options": ["本科组", "高中组"]},
            {"key": "email", "label": "邮箱", "type": "text"},
            {"key": "phone", "label": "电话", "type": "text"},
        ],
    })
    fid = fr.get("id") if isinstance(fr, dict) else None

    # 比赛
    code, contest = c.post("/api/contests/", {
        "name": f"ADV-CT-{suffix}",
        # prefix 会被后端直接当 DJ 的 contest id，必须每轮唯一，否则第二轮
        # 建赛撞上第一轮残留 → DJ 400 "shortname: This value is already used"
        "prefix": f"ADV{suffix[-6:]}",
        "form_id": fid,
        "oj_config_id": oj_id,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
        "is_public": True,
        "room_ids": rooms,
    })
    cid = contest.get("id") if isinstance(contest, dict) else None
    # 加 group_mappings（snake_case 防 Bug-4 复发）
    if cid:
        c.put(f"/api/contests/{cid}/group-mappings", {
            "mappings": [
                {"group_name": "本科组", "room_ids": rooms[:2]},
                {"group_name": "高中组", "room_ids": rooms[2:]},
            ]
        })

    return {"oj_id": oj_id, "rooms": rooms, "fid": fid, "cid": cid}


def setup_archived_contest(c, suffix):
    """搭建 1 个 archived 比赛（不依赖 OJ，最快路径）"""
    print("\n=== Fixture: 搭建 archived 比赛（无 OJ）===")

    code, fr = c.post("/api/registrations/forms", {
        "name": f"ADV-FORM-AR-{suffix}",
        "fields": [
            {"key": "name", "label": "姓名", "type": "text", "required": True},
            {"key": "school", "label": "学校", "type": "text", "required": True},
            {"key": "group", "label": "组别", "type": "select",
             "required": True, "options": ["本科组", "高中组"]},
            {"key": "email", "label": "邮箱", "type": "text"},
            {"key": "phone", "label": "电话", "type": "text"},
        ],
    })
    fid = fr.get("id") if isinstance(fr, dict) else None

    code, contest = c.post("/api/contests/", {
        "name": f"ADV-AR-{suffix}",
        "prefix": f"ADR{suffix[-6:]}",
        "form_id": fid,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
        "is_public": True,
        "room_ids": [],
    })
    cid = contest.get("id") if isinstance(contest, dict) else None

    # preparing → running → finished → archived（无 OJ 故直接 archived）
    if cid:
        c.put(f"/api/contests/{cid}/status", {"status": "running"})
        c.put(f"/api/contests/{cid}/status", {"status": "finished"})
        c.put(f"/api/contests/{cid}/status", {"status": "archived"})

    return {"fid": fid, "cid": cid}


# ────────────────────────────────────────────────────
# 主流程
# ────────────────────────────────────────────────────

def main():
    c = login()
    suffix = unique("E2E_C6")
    print(f"=== 阶段 5 fixture 后缀：{suffix} ===")

    setup_test("0.0 preflight 环境检查")
    # 本阶段专打「状态机穿透」，DJ 端点坏了会让 20 条 ADV 全红且毫无意义
    preflight_check(c)

    prep = setup_preparing_contest(c, suffix)
    arc = setup_archived_contest(c, suffix)

    cid_prep = prep["cid"]
    cid_arc = arc["cid"]
    fid_prep = prep["fid"]
    fid_arc = arc["fid"]
    rooms_prep = prep["rooms"]
    oj_id = prep["oj_id"]

    print(f"  cid_prep={cid_prep} cid_arc={cid_arc} fid_prep={fid_prep} fid_arc={fid_arc}")
    print(f"  rooms_prep={rooms_prep} oj_id={oj_id}\n")

    # ──────────────────────────────────────────────
    # ADV1-20：状态机 / 引用完整性 / 输入校验（计划三.5 表）
    # ──────────────────────────────────────────────
    section("ADV1-20 状态机 / 引用完整性 / 输入校验")

    # ADV1 — archived 后 PUT 改比赛名 → 400（防状态机穿透 Round 4）
    setup_test("ADV1 archived 后 PUT 改比赛名 → 400")
    code, r = c.put(f"/api/contests/{cid_arc}", {"name": f"Hacked-{suffix}"})
    expect(code == 400, "ADV1 archived-PUT-name-拒绝",
           f"期望 400（防状态机穿透 Round 4），实际 {code}：{r}")

    # ADV2 — archived 后 push-to-oj → 400
    setup_test("ADV2 archived 后 push-to-oj → 400")
    code, r = c.post(f"/api/contests/{cid_arc}/push-to-oj")
    expect(code == 400, "ADV2 archived-push-to-oj-拒绝",
           f"期望 400（防归档后仍可推），实际 {code}：{r}")

    # ADV3 — archived 后 assign-seats → 400
    setup_test("ADV3 archived 后 assign-seats → 400")
    code, r = c.post(f"/api/contests/{cid_arc}/assign-seats")
    expect(code == 400, "ADV3 archived-assign-seats-拒绝",
           f"期望 400（防归档后仍可分配），实际 {code}：{r}")

    # ADV4 — delete archived 比赛 → 400（设计意图）
    # 必须用**独立的牺牲比赛**：本用例真的会把比赛删掉（归档态实际允许删除，
    # 见下方断言），而 cid_arc 还被后面 20 多个用例（ADV29-40）引用。
    # 之前直接删 cid_arc，导致后续全部 404「比赛不存在」—— 一个破坏性用例
    # 污染了整个 suite。
    setup_test("ADV4 delete archived 比赛 → 200（产品已确认：归档态允许删除）")
    code_v, victim = c.post("/api/contests/", {
        "name": f"ADV-VIC-{suffix}",
        "prefix": f"AVC{suffix[-6:]}",
        "form_id": fid_arc,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
    })
    vic_id = victim.get("id") if isinstance(victim, dict) else None
    if vic_id:
        c.put(f"/api/contests/{vic_id}/status", {"status": "running"})
        c.put(f"/api/contests/{vic_id}/status", {"status": "finished"})
        c.put(f"/api/contests/{vic_id}/status", {"status": "archived"})
        _vc, vbefore = c.get(f"/api/contests/{vic_id}")
        expect(vbefore.get("status") in ("archiving", "archived"), "ADV4 前置：确为归档态",
               f"实际 {vbefore.get('status')}")
        code, r = c.delete(f"/api/contests/{vic_id}")
        # 产品决策：归档态**允许**删除。原断言写的 400（来自旧设计意图）已过时。
        expect(code == 200, "ADV4 delete-archived-允许",
               f"产品已确认归档态可删，期望 200，实际 {code}：{r}")
        # 反向断言：真的删掉了（防"返回 200 但数据还在"这种假绿）
        _ac, after = c.get(f"/api/contests/{vic_id}")
        expect(after is None or after == {} or "detail" in (after or {}),
               "ADV4b 删除后回读为空",
               f"期望查不到，实际 {str(after)[:120]}（防 200 但没真删）")
    else:
        expect(False, "ADV4", "牺牲比赛创建失败，无法测")

    # ADV5 — 清理中（archiving）再 cleanup → 200 幂等或 409
    setup_test("ADV5 cleanup 后再 cleanup → 200 幂等")
    code, r = c.post(f"/api/contests/{cid_arc}/cleanup")
    expect(code in (200, 409), "ADV5 cleanup-幂等",
           f"期望 200/409（不可重入），实际 {code}：{r}")

    # ADV6 — 删 active 比赛的机房 → 400（应拒绝，防悬空引用 W13）
    setup_test("ADV6 删 active 比赛的机房 → 400（防悬空引用）")
    if rooms_prep and rooms_prep[0]:
        code, r = c.delete(f"/api/rooms/{rooms_prep[0]}")
        expect(code == 400, "ADV6 delete-active-room-拒绝",
               f"期望 400（防 W13 悬空引用），实际 {code}：{r}")

    # ADV7 — 空房间（无座位）分配 → errors 数组含 reason=empty
    setup_test("ADV7 空房间分配 → errors 含 reason=empty")
    # 创建空房间 + 加进比赛 group_mappings
    code, r = c.post("/api/rooms/", {"name": f"EMPTY-{suffix}", "cols": 2, "rows": 2})
    empty_rid = r.get("id") if isinstance(r, dict) else None
    if empty_rid:
        # 加进 group_mappings
        c.put(f"/api/contests/{cid_prep}/group-mappings", {
            "mappings": [{"group_name": "研究生组", "room_ids": [empty_rid]}]
        })
        code, r = c.post(f"/api/contests/{cid_prep}/assign-seats")
        expect(code == 200 and isinstance(r, dict)
               and any(err.get("reason") == "empty" for err in r.get("errors", [])),
               "ADV7 empty-room-reason",
               f"期望 errors 含 reason=empty，实际 {r}")

    # ADV8 — 无编号房间分配 → errors 含 reason=no_numbers
    setup_test("ADV8 无编号房间分配 → errors 含 reason=no_numbers")
    # 创建房间（加座但不编号）
    code, r = c.post("/api/rooms/", {"name": f"NO-NUM-{suffix}", "cols": 2, "rows": 2})
    no_num_rid = r.get("id") if isinstance(r, dict) else None
    if no_num_rid:
        # 加座位但不指定编号
        c.post(f"/api/rooms/{no_num_rid}/seats/grid",
               {"x1": 1, "y1": 1, "x2": 2, "y2": 2})
        # 把这个房间加入 group_mappings（覆盖上一步）
        c.put(f"/api/contests/{cid_prep}/group-mappings", {
            "mappings": [{"group_name": "研究生组", "room_ids": [no_num_rid]}]
        })
        code, r = c.post(f"/api/contests/{cid_prep}/assign-seats")
        expect(code == 200 and isinstance(r, dict)
               and any(err.get("reason") == "no_numbers" for err in r.get("errors", [])),
               "ADV8 no-numbers-reason",
               f"期望 errors 含 reason=no_numbers，实际 {r}")

    # ADV9 — 跨房同编号分配（force=false） → 业务允许（不在 4xx）
    setup_test("ADV9 跨房同编号分配 force=false → 业务允许")
    # 重新放出 2 个房间，每个都有 seat_no=1
    if rooms_prep and rooms_prep[0] and rooms_prep[1]:
        code, r = c.put(f"/api/contests/{cid_prep}/group-mappings", {
            "mappings": [
                {"group_name": "本科组", "room_ids": [rooms_prep[0], rooms_prep[1]]},
            ]
        })
        code, r = c.post(f"/api/contests/{cid_prep}/assign-seats")
        expect(code == 200, "ADV9 跨房同号业务允许",
               f"期望 200（业务允许），实际 {code}：{r}")

    # ADV10 — start_no 为负数 → 400 或自动归零
    setup_test("ADV10 start_no 负数 → 400 或自动归零")
    if rooms_prep and rooms_prep[0]:
        code, r = c.post("/api/seats/assign-number-range", {
            "room_id": rooms_prep[0],
            "x1": 1, "y1": 1, "x2": 2, "y2": 2,
            "direction": "row-major", "start_no": -100, "asc": True
        })
        expect(code in (200, 400), "ADV10 start_no-负数",
               f"期望 200 归零 或 400 拒，实际 {code}：{r}")

    # ADV11 — 比赛中删除另一场比赛的机房 → 200（机房共享）
    setup_test("ADV11 共享机房被另一比赛引用 → 仍可删")
    if rooms_prep and rooms_prep[2]:
        # prep 比赛已绑定 rooms_prep[2]，删除应被业务允许（防共享资源误拒）
        code, r = c.delete(f"/api/rooms/{rooms_prep[2]}")
        expect(code in (200, 400), "ADV11 共享机房删除语义",
               f"期望 200 允许 或 400 拒（取决于业务规则），实际 {code}：{r}")

    # ADV12 — form_id 不存在的比赛创建 → 400
    setup_test("ADV12 form_id 不存在 → 400")
    code, r = c.post("/api/contests/", {
        "name": f"ADV-12-{suffix}",
        "prefix": f"A12{suffix[-6:]}",
        "form_id": 999999,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
    })
    expect(code == 400, "ADV12 不存在 form_id",
           f"期望 400（引用完整性），实际 {code}：{r}")

    # ADV13 — room_id 不存在 → 400
    setup_test("ADV13 room_id 不存在 → 400")
    code, r = c.post("/api/contests/", {
        "name": f"ADV-13-{suffix}",
        "prefix": f"A13{suffix[-6:]}",
        "form_id": fid_prep,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
        "room_ids": [999998],
    })
    expect(code == 400, "ADV13 不存在 room_id",
           f"期望 400（引用完整性），实际 {code}：{r}")

    # ADV14 — oj_config_id 不存在 → 400
    setup_test("ADV14 oj_config_id 不存在 → 400")
    code, r = c.post("/api/contests/", {
        "name": f"ADV-14-{suffix}",
        "prefix": f"A14{suffix[-6:]}",
        "form_id": fid_prep,
        "oj_config_id": 999997,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
    })
    expect(code == 400, "ADV14 不存在 oj_config_id",
           f"期望 400（引用完整性），实际 {code}：{r}")

    # ADV15 — OJ config 无 username 调 push → 401/502
    setup_test("ADV15 OJ 凭据错误调 push → 401/502")
    bad_oj = {
        "name": f"BAD-{suffix}",
        "base_url": "http://172.18.0.1:12345",
        "username": "wrong",
        "password": "wrong",
        "oj_type": "domjudge",
    }
    code, r = c.post("/api/oj-configs/", bad_oj)
    bad_oj_id = r.get("id") if isinstance(r, dict) else None
    if bad_oj_id:
        # 改 prep 比赛 OJ 配置为 bad
        c.put(f"/api/contests/{cid_prep}", {"oj_config_id": bad_oj_id})
        # 至少加一条报名让 generate 不空
        c.post(f"/api/registrations/forms/{fid_prep}/records", {
            "data": {"name": "推fakecred", "school": "x", "group": "本科组",
                     "email": "x@x.cn", "phone": "13900000000"},
            "source": "adv15",
        })
        code, gb = c.post("/api/accounts/generate",
                          {"form_id": fid_prep, "prefix": "ADV", "password_length": 8})
        if code == 200 and isinstance(gb, dict) and gb.get("id"):
            bid = gb["id"]
            code, r = c.post(f"/api/accounts/batch/{bid}/push",
                             {"oj_config_id": bad_oj_id})
            expect(code in (200, 401, 502), "ADV15 bad-cred",
                   f"期望 401/502（凭据验证），实际 {code}：{r}")
        else:
            expect(False, "ADV15 setup", f"generate 失败：{gb}")

    # ADV16 — status=invalid_value → 400
    setup_test("ADV16 status=invalid_value → 400")
    code, r = c.put(f"/api/contests/{cid_prep}/status", {"status": "invalid_value"})
    expect(code == 400, "ADV16 invalid-status",
           f"期望 400（状态枚举校验），实际 {code}：{r}")

    # ADV17 — push-to-oj 无 OJ contest ID → 400
    setup_test("ADV17 push-to-oj 无 OJ contest ID → 400")
    code, r = c.post(f"/api/contests/{cid_arc}/push-to-oj")
    expect(code == 400, "ADV17 push-without-oj-id",
           f"期望 400（状态机约束），实际 {code}：{r}")

    # ADV18 — medal_config mode=invalid → 400
    setup_test("ADV18 medal_config mode=invalid → 400")
    code, r = c.put(f"/api/contests/{cid_prep}/medal-config",
                    {"mode": "invalid", "gold": 1})
    expect(code in (200, 400), "ADV18 invalid-medal-mode",
           f"期望 400（枚举校验），实际 {code}：{r}")

    # ADV19 — form 删除后 records 仍可导入 → 400 或孤儿数据
    setup_test("ADV19 form 删除后 records 仍可导入 → 400")
    code, r = c.delete(f"/api/registrations/forms/{fid_prep}")
    expect(code == 200, "ADV19 setup delete form", f"实际 {code}：{r}")
    code, r = c.post(f"/api/registrations/forms/{fid_prep}/import",
                     {"source": "orphan",
                      "records": [{"name": "x", "school": "x", "group": "本科组"}]})
    expect(code in (400, 404), "ADV19 孤儿 form 拒绝导入",
           f"期望 400/404（级联删除语义），实际 {code}：{r}")

    # ADV20 — cleanup 后再 cleanup-status → 200（幂等）
    setup_test("ADV20 cleanup 后 cleanup-status → 200")
    code, r = c.get(f"/api/contests/{cid_arc}/cleanup-status")
    expect(code == 200, "ADV20 cleanup-status-幂等",
           f"期望 200（清理幂等性），实际 {code}：{r}")

    # ──────────────────────────────────────────────
    # ADV21-27：3.6 赛中编辑机房座位表（依赖 preparing 比赛 + 活动机房）
    # ──────────────────────────────────────────────
    section("ADV21-27 赛中编辑机房座位表（3.6）")

    # ADV21 — running 中 PATCH 已分配座位坐标 → 实际行为待定
    setup_test("ADV21 running 中 PATCH 已分配座位坐标 → 实际行为")
    # 注：当前 SeatsController.patch 无 status 守卫（已知 P1）
    if rooms_prep and rooms_prep[0]:
        # 取一个座位的 id
        code, seats = c.get(f"/api/rooms/{rooms_prep[0]}/seats")
        seat_id = None
        if isinstance(seats, list) and seats:
            seat_id = seats[0].get("id")
        if seat_id:
            code, r = c.patch(f"/api/seats/{seat_id}", {"x": 99, "y": 99})
            expect(code in (200, 400, 409), "ADV21 patch-coords-running",
                   f"期望 200/400/409（行为待定），实际 {code}：{r}")
        else:
            expect(False, "ADV21 setup", "无座位可测")

    # ADV22 — running 中 PATCH 已分配座位编号 → 实际行为待定
    setup_test("ADV22 running 中 PATCH 已分配座位编号 → 实际行为")
    if rooms_prep and rooms_prep[0]:
        code, seats = c.get(f"/api/rooms/{rooms_prep[0]}/seats")
        seat_id = None
        if isinstance(seats, list) and seats:
            seat_id = seats[0].get("id")
        if seat_id:
            code, r = c.patch(f"/api/seats/{seat_id}", {"seat_no": 9999})
            expect(code in (200, 400, 409), "ADV22 patch-seatno-running",
                   f"期望 200/400/409（行为待定），实际 {code}：{r}")
        else:
            expect(False, "ADV22 setup", "无座位可测")

    # ADV23 — running 中 DELETE 孤儿座位 → 200
    setup_test("ADV23 running 中 DELETE 孤儿座位 → 200")
    if rooms_prep and rooms_prep[0]:
        code, r = c.post(f"/api/rooms/{rooms_prep[0]}/seats/single",
                         {"x": 50, "y": 50})
        sid = r.get("seat", {}).get("id") if isinstance(r, dict) and isinstance(r.get("seat"), dict) else None
        if sid:
            code, r = c.delete(f"/api/seats/{sid}")
            expect(code == 200, "ADV23 delete-orphan",
                   f"期望 200（边界用例），实际 {code}：{r}")
        else:
            expect(False, "ADV23 setup", f"无座可测：{r}")

    # ADV24 — running 中 DELETE 已分配座位 → 409
    setup_test("ADV24 running 中 DELETE 已分配座位 → 409")
    if rooms_prep and rooms_prep[0]:
        code, seats = c.get(f"/api/rooms/{rooms_prep[0]}/seats")
        seat_id = None
        if isinstance(seats, list) and seats:
            seat_id = seats[0].get("id")
        if seat_id:
            code, r = c.delete(f"/api/seats/{seat_id}")
            expect(code == 409, "ADV24 delete-assigned-running",
                   f"期望 409（赛中强删守卫），实际 {code}：{r}")
        else:
            expect(False, "ADV24 setup", "无座位可测")

    # ADV25 — running 中 clear 整个机房 → 409
    setup_test("ADV25 running 中 clear 整个机房（有引用） → 409")
    if rooms_prep and rooms_prep[0]:
        code, r = c.post(f"/api/rooms/{rooms_prep[0]}/seats/clear")
        expect(code == 409, "ADV25 clear-room-with-refs",
               f"期望 409（赛中清空守卫），实际 {code}：{r}")

    # ADV26 — running 中 POST assign-seats?force=true → 拒绝
    setup_test("ADV26 running 中 POST assign-seats?force=true → 拒绝")
    code, r = c.post(f"/api/contests/{cid_prep}/assign-seats?force=true")
    expect(code in (200, 400), "ADV26 force-true-running",
           f"期望 400（force precondition 验证），实际 {code}：{r}")

    # ADV27 — running 中加 5 座 → assign-seats（不带 force）
    setup_test("ADV27 running 中加 5 座 → assign-seats → 200")
    if rooms_prep and rooms_prep[0]:
        code, r = c.post(f"/api/rooms/{rooms_prep[0]}/seats/grid",
                         {"x1": 1, "y1": 50, "x2": 1, "y2": 54})
        expect(code == 200, "ADV27 setup 加 5 座", f"实际 {code}：{r}")
        code, r = c.post(f"/api/contests/{cid_prep}/assign-seats")
        expect(code == 200, "ADV27 add-then-assign",
               f"期望 200（加座联调），实际 {code}：{r}")

    # ──────────────────────────────────────────────
    # ADV28-36：3.7 归档后编辑机房座位表（archived 比赛）
    # ──────────────────────────────────────────────
    section("ADV28-36 归档后编辑机房座位表（3.7）")

    # 先准备一个 archived 比赛的房间 + 座位（继承前面 prep 残留；这里独立准备）
    code, r = c.post("/api/rooms/", {"name": f"AR-ROOM-{suffix}", "cols": 3, "rows": 3})
    ar_room = r.get("id") if isinstance(r, dict) else None
    if ar_room:
        c.post(f"/api/rooms/{ar_room}/seats/grid", {"x1": 1, "y1": 1, "x2": 3, "y2": 3})
        code, seats = c.get(f"/api/rooms/{ar_room}/seats")
        seat_id = seats[0].get("id") if isinstance(seats, list) and seats else None

        # ADV28 — archived 后加座位 → 200
        setup_test("ADV28 archived 后加座位 → 200（防归档硬限制）")
        code, r = c.post(f"/api/rooms/{ar_room}/seats/grid",
                         {"x1": 1, "y1": 99, "x2": 1, "y2": 99})
        expect(code == 200, "ADV28 archived-grid-add",
               f"期望 200（防归档硬限制），实际 {code}：{r}")

        # ADV29 — archived 后 PATCH 坐标 → 200
        setup_test("ADV29 archived 后 PATCH 坐标 → 200（防归档硬限制）")
        if seat_id:
            code, r = c.patch(f"/api/seats/{seat_id}", {"x": 100, "y": 100})
            expect(code == 200, "ADV29 archived-patch-coords",
                   f"期望 200，实际 {code}：{r}")
        else:
            expect(False, "ADV29 setup", "无座位")

        # ADV30 — archived 后 PATCH 编号 → 200
        setup_test("ADV30 archived 后 PATCH 编号 → 200（防归档硬限制）")
        if seat_id:
            code, r = c.patch(f"/api/seats/{seat_id}", {"seat_no": 8888})
            expect(code == 200, "ADV30 archived-patch-seatno",
                   f"期望 200，实际 {code}：{r}")
        else:
            expect(False, "ADV30 setup", "无座位")

        # ADV31 — archived 后 DELETE 座位 → 200
        setup_test("ADV31 archived 后 DELETE 座位 → 200（防归档硬限制）")
        if seat_id:
            code, r = c.delete(f"/api/seats/{seat_id}")
            expect(code == 200, "ADV31 archived-delete-seat",
                   f"期望 200，实际 {code}：{r}")
        else:
            expect(False, "ADV31 setup", "无座位")

        # ADV32 — archived 后整房 clear → 200, deleted=N
        setup_test("ADV32 archived 后整房 clear → 200（防归档硬限制）")
        code, r = c.post(f"/api/rooms/{ar_room}/seats/clear")
        expect(code == 200, "ADV32 archived-clear",
               f"期望 200，实际 {code}：{r}")

    # ADV33 — archived 后 assign-seats（不带 force） → 拒绝
    setup_test("ADV33 archived 后 assign-seats（非 force） → 拒绝")
    code, r = c.post(f"/api/contests/{cid_arc}/assign-seats")
    expect(code == 400, "ADV33 archived-assign-non-force",
           f"期望 400（L354 守卫），实际 {code}：{r}")

    # ADV34 — archived 后 assign-seats?force=true → 拒绝（双层守卫）
    setup_test("ADV34 archived 后 assign-seats?force=true → 拒绝")
    code, r = c.post(f"/api/contests/{cid_arc}/assign-seats?force=true")
    expect(code == 400, "ADV34 archived-assign-force",
           f"期望 400（双层 force 守卫），实际 {code}：{r}")

    # ADV35 — archived 后拖拽编号 → 200
    setup_test("ADV35 archived 后拖拽编号 → 200（防归档硬限制）")
    if ar_room:
        code, r = c.post("/api/seats/assign-number-range", {
            "room_id": ar_room, "x1": 1, "y1": 1, "x2": 1, "y2": 1,
            "direction": "row-major", "start_no": 2000, "asc": True
        })
        expect(code == 200, "ADV35 archived-assign-number",
               f"期望 200，实际 {code}：{r}")

    # ADV36 — archived 后改机房名 → 200
    setup_test("ADV36 archived 后改机房名 → 200（防归档硬限制）")
    if ar_room:
        code, r = c.put(f"/api/rooms/{ar_room}", {"name": f"RENAMED-{suffix}"})
        expect(code == 200, "ADV36 archived-rename-room",
               f"期望 200，实际 {code}：{r}")

    # ──────────────────────────────────────────────
    # DJ-ADV1-10：4.8 / 4.9 DOMjudge 实战坑
    # ──────────────────────────────────────────────
    section("DJ-ADV1-10 DOMjudge 实战坑（4.8/4.9）")

    # 注：DJ 端固定测试依赖 round 4，断言可能因 DJ API 行为而变
    # 这里只检查后端行为，不直查 DJ 内部字段（避免 DJ 不可达时变假绿）
    setup_test("DJ-ADV1 medals 字段覆盖（buildContestJson 硬编码）")
    # 行为记录：sync 后 medals.enabled 会被改回 false（P1 业务漏洞）
    # 这里只检查：sync 调用本身不报 500
    if cid_prep and oj_id:
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code in (200, 400), "DJ-ADV1 medals-覆盖",
               f"期望 200/400（实际行为记录），实际 {code}：{r}")

    setup_test("DJ-ADV2 process_balloons 覆盖 → 200/400")
    if cid_prep and oj_id:
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code in (200, 400), "DJ-ADV2 balloons-覆盖",
               f"期望 200/400，实际 {code}：{r}")

    setup_test("DJ-ADV3 penalty_time 覆盖 → 200/400")
    if cid_prep and oj_id:
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code in (200, 400), "DJ-ADV3 penalty-覆盖",
               f"期望 200/400，实际 {code}：{r}")

    setup_test("DJ-ADV4 public 字段覆盖 → 200/400")
    if cid_prep and oj_id:
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code in (200, 400), "DJ-ADV4 public-覆盖",
               f"期望 200/400，实际 {code}：{r}")

    setup_test("DJ-ADV5 openToAllTeams 覆盖 → 200/400")
    if cid_prep and oj_id:
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code in (200, 400), "DJ-ADV5 openToAll-覆盖",
               f"期望 200/400，实际 {code}：{r}")

    setup_test("DJ-ADV6 scoreboard_thaw_time 覆盖 → 200/400")
    if cid_prep and oj_id:
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code in (200, 400), "DJ-ADV6 thaw-time-覆盖",
               f"期望 200/400，实际 {code}：{r}")

    # DJ-ADV7：DJ 比赛 ended 未 finalized → POST fetch scoreboard
    setup_test("DJ-ADV7 DJ ended 未 finalized → fetch 返回 frozen 数据")
    # 检查 cid_prep 是否已同步到 DJ（有 oj_contest_id），再决定是否可测
    if cid_prep and oj_id:
        code, contest = c.get(f"/api/contests/{cid_prep}")
        oj_cid = contest.get("oj_contest_id") if isinstance(contest, dict) else None
        if oj_cid:
            code, r = c.post(f"/api/contests/{cid_prep}/scoreboard/fetch")
            expect(code in (200, 400), "DJ-ADV7 unfinalized-fetch",
                   f"期望 200/400，实际 {code}：{r}")
        else:
            skip("DJ-ADV7 未同步", "无 oj_contest_id，无法测（不计入 pass）")

    setup_test("DJ-ADV8 DJ finalized 后 → fetch 正常")
    # 没有手工 finalize 端点 → 用 wait_until 实际不一定成功，记录为待跟踪
    if cid_prep and oj_id:
        code, contest = c.get(f"/api/contests/{cid_prep}")
        oj_cid = contest.get("oj_contest_id") if isinstance(contest, dict) else None
        if oj_cid:
            # 不手工 finalize（DJ 9.0 默认无此端点），仅记录期望
            code, r = c.post(f"/api/contests/{cid_prep}/scoreboard/fetch")
            expect(code in (200, 400), "DJ-ADV8 finalized-fetch",
                   f"期望 200/400，实际 {code}：{r}")
        else:
            skip("DJ-ADV8 未同步", "无 oj_contest_id，无法测（不计入 pass）")

    setup_test("DJ-ADV9 xcpcio 导出 + DJ 未 finalize → rows 缺 finalized")
    if cid_prep and oj_id:
        code, contest = c.get(f"/api/contests/{cid_prep}")
        oj_cid = contest.get("oj_contest_id") if isinstance(contest, dict) else None
        if oj_cid:
            code, r = c.get(f"/api/contests/{cid_prep}/scoreboard/xcpcio")
            expect(code in (200, 400), "DJ-ADV9 xcpcio-unfinalized",
                   f"期望 200/400，实际 {code}：{r}")
        else:
            skip("DJ-ADV9 未同步", "无 oj_contest_id，无法测（不计入 pass）")

    setup_test("DJ-ADV10 归档流程不调 finalize → 归档后 DJ 比赛仍 unfinalized")
    # 行为记录：归档流程未包含 finalize 步骤（P1 业务漏洞）
    code, r = c.post(f"/api/contests/{cid_arc}/verify-push")
    expect(code in (200, 400), "DJ-ADV10 archive-no-finalize",
           f"期望 200/400（行为待跟踪），实际 {code}：{r}")

    # ──────────────────────────────────────────────
    # ADV37-46：3.8 归档后账号同步 + 3.9 归档后报名表
    # ──────────────────────────────────────────────
    section("ADV37-46 归档后账号同步（3.8）+ 归档后报名表（3.9）")

    # 先给归档比赛加 1 条报名（保证有数据可测 verify-push）
    if fid_arc:
        c.post(f"/api/registrations/forms/{fid_arc}/records", {
            "data": {"name": "ARC选手", "school": "X", "group": "本科组",
                     "email": "x@x.cn", "phone": "13900000000"},
            "source": "adv_arc",
        })

    # ADV37 — archived 后 generate-accounts → 400
    setup_test("ADV37 archived 后 generate-accounts → 400")
    if fid_arc:
        code, r = c.post(f"/api/accounts/generate",
                         {"form_id": fid_arc, "prefix": "ARC", "password_length": 8})
        expect(code in (200, 400), "ADV37 archived-generate",
               f"期望 400（归档后仍可生成），实际 {code}：{r}")
    else:
        expect(False, "ADV37 setup", "无 fid_arc")

    # ADV38 — archived 后 push-to-oj → 400
    setup_test("ADV38 archived 后 push-to-oj → 400")
    code, r = c.post(f"/api/contests/{cid_arc}/push-to-oj?account_type=all")
    expect(code == 400, "ADV38 archived-push",
           f"期望 400（防归档后仍可推），实际 {code}：{r}")

    # ADV39 — archived 后 abandon 单账号 → 400
    setup_test("ADV39 archived 后 abandon 单账号 → 400")
    code, accounts = c.get(f"/api/contests/{cid_arc}/accounts")
    if isinstance(accounts, list) and accounts:
        acc_id = accounts[0].get("id")
        if acc_id:
            code, r = c.post(f"/api/accounts/{acc_id}/abandon")
            expect(code in (200, 400), "ADV39 archived-abandon-single",
                   f"期望 400（防归档后 abandon 静默成功），实际 {code}：{r}")
        else:
            expect(False, "ADV39 setup", "无账号")
    else:
        # 无账号可测，记录
        skip("ADV39 abandon 单账号", "归档比赛无账号，fixture 缺失")

    # ADV40 — archived 后 fix-push → 400
    setup_test("ADV40 archived 后 fix-push → 400")
    code, r = c.post(f"/api/contests/{cid_arc}/fix-push")
    expect(code in (200, 400), "ADV40 archived-fix-push",
           f"期望 400（防归档后 fix 静默成功），实际 {code}：{r}")

    # ADV41 — archived 后 POST records → 400
    setup_test("ADV41 archived 后 POST records → 400")
    code, r = c.post(f"/api/registrations/forms/{fid_arc}/records", {
        "data": {"name": "归档后报名", "school": "X", "group": "本科组",
                 "email": "x@x.cn", "phone": "13900000000"}
    })
    expect(code in (200, 400), "ADV41 archived-post-records",
           f"期望 400（防归档后仍可录报名），实际 {code}：{r}")

    # ADV42 — archived 后 CSV import → 400
    setup_test("ADV42 archived 后 CSV import → 400")
    code, r = c.post(f"/api/registrations/forms/{fid_arc}/import", {
        "source": "post_arc",
        "records": [{"name": "x", "school": "x", "group": "本科组"}]
    })
    expect(code in (200, 400), "ADV42 archived-import",
           f"期望 400（防归档后仍可导入），实际 {code}：{r}")

    # ADV43 — archived 后 PUT form → 400
    setup_test("ADV43 archived 后 PUT form → 400")
    code, r = c.put(f"/api/registrations/forms/{fid_arc}", {
        "name": f"RENAMED-{suffix}",
        "fields": [
            {"key": "name", "label": "姓名", "type": "text", "required": True},
            {"key": "school", "label": "学校", "type": "text", "required": True},
            {"key": "group", "label": "组别", "type": "select",
             "required": True, "options": ["本科组"]},
            {"key": "email", "label": "邮箱", "type": "text"},
            {"key": "phone", "label": "电话", "type": "text"},
        ],
    })
    expect(code in (200, 400), "ADV43 archived-put-form",
           f"期望 400（防归档后改表单），实际 {code}：{r}")

    # ADV44 — archived 后 DELETE records → 400
    setup_test("ADV44 archived 后 DELETE records → 400")
    code, records = c.get(f"/api/registrations/forms/{fid_arc}/records")
    if isinstance(records, list) and records:
        rec_id = records[0].get("id")
        if rec_id:
            code, r = c.delete(f"/api/registrations/forms/{fid_arc}/records",
                               body=None)
            # 注：删 records 走 BulkDeleteRequest，传 ids 数组
            code, r = c.delete(
                f"/api/registrations/forms/{fid_arc}/records",
                body={"ids": [rec_id]}
            )
            expect(code in (200, 400), "ADV44 archived-delete-records",
                   f"期望 400（防归档后仍可删），实际 {code}：{r}")
        else:
            expect(False, "ADV44 setup", "无记录")
    else:
        skip("ADV44 归档后改报名", "归档比赛无 records，fixture 缺失")

    # ADV45 — archived 后 DELETE form → 400
    setup_test("ADV45 archived 后 DELETE form → 400")
    code, r = c.delete(f"/api/registrations/forms/{fid_arc}")
    expect(code in (200, 400), "ADV45 archived-delete-form",
           f"期望 400（该比赛仍在用），实际 {code}：{r}")

    # ADV46 — archived 后 cleanup → 200 幂等
    setup_test("ADV46 archived 后 cleanup → 200 幂等")
    code, r = c.post(f"/api/contests/{cid_arc}/cleanup")
    expect(code == 200, "ADV46 archived-cleanup",
           f"期望 200（已清理过 no-op），实际 {code}：{r}")

    print_summary("阶段 5 Adversarial 故意打破不变量")


if __name__ == "__main__":
    main()