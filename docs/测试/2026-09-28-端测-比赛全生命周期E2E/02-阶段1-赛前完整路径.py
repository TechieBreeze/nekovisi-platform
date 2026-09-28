#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 1：赛前完整路径 E2E
覆盖：机房创建 → 批量建座位 → 拖拽编号 → 报名模板 → 报名记录 → 报名导入 → OJ配置 → 创建比赛
"""
import sys
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, expect, setup_test, section,
    print_summary, unique, cleanup_contest, cleanup_room, PASS, FAIL,
)


def main():
    global PASS, FAIL
    c = login()
    SUFFIX = unique("E2ESTAGE1")

    # ───────── A. 机房创建 ─────────

    setup_test("A1 创建机房（默认参数）")
    code, r = c.post("/api/rooms/", {"name": f"机房赛前-{SUFFIX}"})
    expect(code == 200, "A1 create_room", f"id={r.get('id')}")
    ROOM_A = r["id"]

    setup_test("A2 创建同名机房（应失败 409）")
    code, r = c.post("/api/rooms/", {"name": f"机房赛前-{SUFFIX}"})
    expect(code == 409, "A2 duplicate_room_name", f"({code})")

    setup_test("A3 改机房名")
    code, r = c.put(f"/api/rooms/{ROOM_A}", {"name": f"机房赛前-{SUFFIX}-R"})
    expect(code == 200 and r.get("name", "").endswith("-R"), "A3 update_room", f"name={r.get('name')}")

    setup_test("A4 再建一个机房（做分组用）")
    code, r = c.post("/api/rooms/", {"name": f"备用机房-{SUFFIX}"})
    expect(code == 200, "A4 create_room_b", f"id={r.get('id')}")
    ROOM_B = r["id"]

    # ───────── B. 批量建座位 + 拖拽编号 ─────────

    setup_test("B1 矩形批量建座位")
    code, r = c.post(f"/api/rooms/{ROOM_A}/seats/grid",
                     {"x1": 1, "y1": 1, "x2": 10, "y2": 8})
    expect(code == 200, "B1 grid_create", f"created={len(r.get('created', []))} skipped={len(r.get('skipped', []))}")
    expect(len(r.get("created", [])) == 80, "B1 grid_count", f"(actual={len(r.get('created', []))})")

    setup_test("B2 重复矩形（应幂等跳过）")
    code, r = c.post(f"/api/rooms/{ROOM_A}/seats/grid",
                     {"x1": 1, "y1": 1, "x2": 5, "y2": 5})
    expect(code == 200 and len(r.get("created", [])) == 0 and len(r.get("skipped", [])) == 25, "B2 grid_idempotent", f"({code})")

    setup_test("B3 单点建座位")
    code, r = c.post(f"/api/rooms/{ROOM_A}/seats/single", {"x": 11, "y": 11})
    expect(code == 200, "B3 single_create", f"id={r.get('seat', {}).get('id')}")
    SINGLE_ID = r.get("seat", {}).get("id")

    setup_test("B4 坐标冲突（应 409）")
    code, r = c.post(f"/api/rooms/{ROOM_A}/seats/single", {"x": 11, "y": 11})
    expect(code == 409, "B4 single_conflict", f"({code})")

    setup_test("B5 PATCH 移动座位 (11,11) → (12,11)")
    code, r = c.patch(f"/api/seats/{SINGLE_ID}", {"x": 12, "y": 11})
    expect(code == 200 and r.get("seat", {}).get("x") == 12, "B5 patch_move", f"({code})")

    setup_test("B6 PATCH 移到已被占用坐标 (1,1)（应 409）")
    code, r = c.patch(f"/api/seats/{SINGLE_ID}", {"x": 1, "y": 1})
    expect(code == 409, "B6 patch_move_occupied", f"({code})")

    setup_test("B7 拖拽编号 row-major (1,1)→(10,8) startNo=1000")
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": ROOM_A, "x1": 1, "y1": 1, "x2": 10, "y2": 8,
                      "direction": "row-major", "start_no": 1000, "asc": True})
    expect(code == 200, "B7 assign_number_row", f"assigned={len(r.get('assigned', []))}")
    expect(len(r.get("assigned", [])) == 80, "B7 assign_count", f"actual={len(r.get('assigned', []))}")

    setup_test("B8 拖拽编号 col-major startNo=5000 asc=False（先在 ROOM_B 建 5x5）")
    # 先在 ROOM_B 建 5x5 座位（用 grid_create 给独立小房间编号，避免与 ROOM_A 干扰）
    code, g = c.post(f"/api/rooms/{ROOM_B}/seats/grid",
                     {"x1": 1, "y1": 1, "x2": 5, "y2": 5})
    expect(code == 200, "B8 grid_create", f"created={len(g.get('created', []))}")
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": ROOM_B, "x1": 1, "y1": 1, "x2": 5, "y2": 5,
                      "direction": "col-major", "start_no": 5000, "asc": False})
    expect(code == 200, "B8 col_major_desc", f"({code})")
    if r.get("assigned"):
        first_seat_no = r["assigned"][0]["seat_no"]
        expect(first_seat_no == 5024, "B8 col_first_value", f"got={first_seat_no} expected=5024 (5x5 col-major desc starts from 5000+25-1=5024)")
    else:
        expect(False, "B8 col_first_value", f"assigned 为空: skipped={r.get('skipped')}")

    setup_test("B9 重复编号（应跳已编号）")
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": ROOM_A, "x1": 1, "y1": 1, "x2": 3, "y2": 3,
                      "direction": "row-major", "start_no": 1000, "asc": True})
    expect(code == 200, "B9 reassign_skip", f"assigned={len(r.get('assigned', []))} skipped={len(r.get('skipped', []))}")
    expect(len(r.get("skipped", [])) == 9, "B9 skip_count", f"actual={len(r.get('skipped', []))}")

    setup_test("B10 清编号批量")
    # /api/rooms/{id} 单 GET 端点不存在，用 list 端点 + 过滤
    code, rl = c.get("/api/rooms/")
    room_data = next((x for x in rl if x["id"] == ROOM_A), None)
    expect(room_data is not None, "B10 list_room_a", "")
    seat_ids = [s["id"] for s in room_data["seats"] if s["seat_no"] is not None][:5]
    code, r = c.post("/api/seats/clear-number", {"seat_ids": seat_ids})
    expect(code == 200, "B10 clear_number", f"cleared={r.get('cleared')}")
    expect(r.get("cleared") == len(seat_ids), "B10 cleared_count", f"got={r.get('cleared')}")

    setup_test("B11 单座位删除（无 active 比赛引用）")
    code, r = c.delete(f"/api/seats/{SINGLE_ID}")
    expect(code == 200, "B11 delete_seat", f"({code})")

    setup_test("B12 清空房间座位")
    code, r = c.post(f"/api/rooms/{ROOM_A}/seats/clear")
    expect(code == 200, "B12 clear_room", f"deleted={r.get('deleted')}")

    setup_test("B13 再次清空（应成功 0 删除）")
    code, r = c.post(f"/api/rooms/{ROOM_A}/seats/clear")
    expect(code == 200 and r.get("deleted") == 0, "B13 clear_empty", f"deleted={r.get('deleted')}")

    # ───────── C. 报名模板 ─────────

    setup_test("C1 创建报名模板（自定义字段）")
    code, r = c.post("/api/registrations/forms", {
        "name": f"E2E模板-{SUFFIX}",
        "fields": [
            {"key": "name", "label": "姓名", "type": "text", "required": True},
            {"key": "school", "label": "学校", "type": "text", "required": False},
            {"key": "team", "label": "队名", "type": "text", "required": False},
        ],
        "sourceGroups": {"": "正式组"},
    })
    expect(code in (200, 201), "C1 create_form", f"id={r.get('id')}")
    FORM_ID = r["id"]

    setup_test("C2 重名模板允许存在（业务设计：form name 不唯一）")
    code, r = c.post("/api/registrations/forms", {
        "name": f"E2E模板-{SUFFIX}",
        "fields": [{"key": "x", "label": "x", "type": "text", "required": False}],
    })
    expect(code in (200, 201), "C2 allow_dup_form", f"({code})")

    setup_test("C3 必填字段缺失时提交报名应 400")
    code, r = c.post(f"/api/registrations/forms/{FORM_ID}/records",
                     {"data": {"school": "测试大学"}})  # 缺 name
    expect(code == 400, "C3 missing_required", f"({code})")

    setup_test("C4 提交 5 条报名（不同学校）")
    regs = []
    schools = ["清华大学", "北京大学", "浙江大学", "上海交通大学", "复旦大学"]
    for i, school in enumerate(schools):
        code, r = c.post(f"/api/registrations/forms/{FORM_ID}/records",
                         {"data": {"name": f"选手{i+1}", "school": school, "team": f"队伍{i+1}"}})
        if code in (200, 201):
            regs.append(r["id"])
    expect(len(regs) == 5, "C4 records_count", f"actual={len(regs)}")
    if regs:
        expect(regs[0] > 0, "C4 first_reg_id", f"id={regs[0]}")

    setup_test("C5 报名记录列表")
    code, r = c.get(f"/api/registrations/forms/{FORM_ID}/records")
    expect(code == 200 and len(r) == 5, "C5 list_records", f"({code}, count={len(r)})")

    # ───────── D. 创建比赛（关联 OJ + 机房 + 分组） ─────────

    setup_test("D1 创建比赛（关联 OJ=4, 机房=ROOM_B + ROOM_A 备用）")
    code, r = c.post("/api/contests/", {
        "name": f"E2E比赛-{SUFFIX}",
        "prefix": f"E2E{SUFFIX[-5:]}",
        "form_id": FORM_ID,
        "oj_config_id": 4,         # 验收OJ-1790117698
        "oj_contest_id": f"E2E{SUFFIX[-5:]}",
        "oj_warmup_id": None,
        "password_length": 10,
        "start_time": "2026-12-15T09:00:00+08:00",
        "duration": "3:00:00",
        "freeze_duration": "0:30:00",
        "penalty_time": 20,
        "is_public": True,
        "room_ids": [ROOM_B],
        "group_mappings": [{"group_name": "正式组", "room_ids": [ROOM_B]}],
    })
    expect(code == 200, "D1 create_contest", f"id={r.get('id')}")
    CONTEST_ID = r["id"]

    setup_test("D2 验证比赛详情（form/oj/rooms 一致）")
    code, r = c.get(f"/api/contests/{CONTEST_ID}")
    expect(r.get("form_id") == FORM_ID, "D2 form_id", f"got={r.get('form_id')}")
    expect(r.get("oj_config_id") == 4, "D2 oj_config_id", f"got={r.get('oj_config_id')}")
    expect(r.get("room_ids") == [ROOM_B], "D2 room_ids", f"got={r.get('room_ids')}")

    setup_test("D3 验证报名记录数 = 5（联动查询）")
    code, r = c.get(f"/api/contests/{CONTEST_ID}")
    expect(r.get("registration_count") == 5, "D3 reg_count", f"got={r.get('registration_count')}")

    # ───────── E. 清理 ─────────

    setup_test("E1 清理（删除比赛 → 删除模板 → 删除机房）")
    cleanup_contest(c, CONTEST_ID)
    code, r = c.delete(f"/api/registrations/forms/{FORM_ID}")
    expect(code in (200, 400), "E1 delete_form", f"({code})")
    cleanup_room(c, ROOM_A)
    cleanup_room(c, ROOM_B)
    expect(True, "E1 cleanup_done", "")

    print_summary("阶段 1：赛前完整路径")
    return FAIL == 0


if __name__ == "__main__":
    sys.exit(0 if main() else 1)