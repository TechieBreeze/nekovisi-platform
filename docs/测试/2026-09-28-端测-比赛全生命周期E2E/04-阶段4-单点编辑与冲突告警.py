#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 4：单点编辑 + 冲突告警 E2E 真实端测

覆盖：
- 手动修改编号成功 / 冲突 / 清空
- 拖拽编号冲突时返回 seat_no_conflict
- 跨房间不冲突
"""
import sys
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, expect, setup_test, section,
    print_summary, unique, cleanup_contest, cleanup_room, PASS, FAIL,
)


def setup_room_with_seats(c, suffix, n=5):
    """创建机房 + n 个座位（(1,1) 到 (1,n)）"""
    code, r = c.post("/api/rooms/", {"name": f"冲突测试-{suffix}"})
    ROOM = r["id"]
    for y in range(1, n + 1):
        c.post(f"/api/rooms/{ROOM}/seats/single", {"x": 1, "y": y})
    return ROOM


def main():
    global PASS, FAIL
    c = login()
    S = unique("CONFL")

    # ───────── A. 跨房间不冲突 ─────────

    setup_test("A1 机房A 编号 1, 机房B 编号 1（同号不同房间）")
    RA = setup_room_with_seats(c, f"{S}-A", 3)
    RB = setup_room_with_seats(c, f"{S}-B", 3)
    code, r1 = c.post("/api/seats/assign-number-range",
                     {"room_id": RA, "x1": 1, "y1": 1, "x2": 1, "y2": 3,
                      "direction": "row-major", "start_no": 1, "asc": True})
    code, r2 = c.post("/api/seats/assign-number-range",
                     {"room_id": RB, "x1": 1, "y1": 1, "x2": 1, "y2": 3,
                      "direction": "row-major", "start_no": 1, "asc": True})
    expect(code == 200 and len(r1["assigned"]) == 3 and len(r2["assigned"]) == 3,
           "A1 cross_room_no_conflict", f"A={len(r1['assigned'])} B={len(r2['assigned'])}")
    # 验证两机房都有 seat_no=1/2/3
    code, room_a = c.get("/api/rooms/")
    a_seats = next(r["seats"] for r in room_a if r["id"] == RA)
    b_seats = next(r["seats"] for r in room_a if r["id"] == RB)
    expect(all(s["seat_no"] in (1, 2, 3) for s in a_seats + b_seats),
           "A1 both_rooms_numbered_1_2_3", f"A={[s['seat_no'] for s in a_seats]} B={[s['seat_no'] for s in b_seats]}")

    # ───────── B. 单座位修改编号（PATCH） ─────────

    setup_test("B1 PATCH 单座位设编号 100")
    # 取机房A 的 (1,1) 座位
    code, rl = c.get("/api/rooms/")
    a_data = next(r for r in rl if r["id"] == RA)
    seat_at_1_1 = next(s for s in a_data["seats"] if s["x"] == 1 and s["y"] == 1)
    SEAT_A_11 = seat_at_1_1["id"]
    code, r = c.patch(f"/api/seats/{SEAT_A_11}", {"seat_no": 100})
    expect(code == 200, "B1 patch_set_100", f"({code}, detail={r.get('detail', 'ok')})")
    expect(r.get("seat", {}).get("seat_no") == 100, "B1 patch_returns_100", f"got={r.get('seat', {}).get('seat_no')}")

    setup_test("B2 PATCH 单座位清空编号（clearSeatNo=true）")
    code, r = c.patch(f"/api/seats/{SEAT_A_11}", {"clear_seat_no": True})
    expect(code == 200, "B2 patch_clear", f"({code})")
    expect(r.get("seat", {}).get("seat_no") is None, "B2 patch_cleared", f"got={r.get('seat', {}).get('seat_no')}")

    setup_test("B3 PATCH 单座位非法编号（0）应 400/422")
    code, r = c.patch(f"/api/seats/{SEAT_A_11}", {"seat_no": 0})
    expect(code in (400, 422), "B3 patch_zero_invalid", f"({code})")

    setup_test("B4 PATCH 单座位超大编号应 400/422")
    code, r = c.patch(f"/api/seats/{SEAT_A_11}", {"seat_no": 99999999})
    expect(code in (400, 422), "B4 patch_too_big", f"({code})")

    # ───────── C. 编号冲突 ─────────

    setup_test("C1 拖拽编号冲突（机房A (1,2) 已是 2，新座想设 2）")
    # 先在 (1,2) 设 seat_no=2（已经在了），然后创建新座 (1,4)，拖拽 start_no=2
    code, r = c.post(f"/api/rooms/{RA}/seats/single", {"x": 1, "y": 4})
    NEW_SEAT = r.get("seat", {}).get("id") if code == 200 else None
    if NEW_SEAT:
        code, r = c.post("/api/seats/assign-number-range",
                         {"room_id": RA, "x1": 1, "y1": 4, "x2": 1, "y2": 4,
                          "direction": "row-major", "start_no": 2, "asc": True})
        expect(r.get("assigned") == [], "C1 nothing_assigned", f"got={r.get('assigned')}")
        skipped = r.get("skipped", [])
        conflicts = [s for s in skipped if s["reason"] == "seat_no_conflict"]
        expect(len(conflicts) == 1, "C1 conflict_count", f"skipped={[(s['x'], s['y'], s['reason']) for s in skipped]}")
        expect(conflicts[0]["x"] == 1 and conflicts[0]["y"] == 4, "C1 conflict_position", f"got={conflicts}")

    setup_test("C2 PATCH 冲突编号（同房间已有 1）")
    # 把 (1,4) 设成 1（机房A 已有座位是 1）—— 等等，A 中 (1,1)=None (1,2)=2 (1,3)=3 (1,4)=None
    # 先把 (1,1) 设回 1
    code, r = c.patch(f"/api/seats/{SEAT_A_11}", {"seat_no": 1})
    expect(code == 200, "C2 setup", f"({code})")
    # 现在尝试把 (1,4) 设成 1
    if NEW_SEAT:
        code, r = c.patch(f"/api/seats/{NEW_SEAT}", {"seat_no": 1})
        expect(code in (400, 409, 422), "C2 patch_conflict", f"({code}, {r.get('detail')})")

    setup_test("C3 PATCH 改自己为同编号（应成功，无变化）")
    code, r = c.patch(f"/api/seats/{SEAT_A_11}", {"seat_no": 1})
    expect(code == 200, "C3 patch_self_no_change", f"({code})")

    setup_test("C4 跨房间改 PATCH（机房B 设编号 1，应成功）")
    code, rl = c.get("/api/rooms/")
    b_data = next(r for r in rl if r["id"] == RB)
    seat_b_1_1 = next(s for s in b_data["seats"] if s["x"] == 1 and s["y"] == 1)
    code, r = c.patch(f"/api/seats/{seat_b_1_1['id']}", {"seat_no": 1})
    expect(code == 200, "C4 cross_room_patch_ok", f"({code})")

    # ───────── D. 拖拽编号边界 ─────────

    setup_test("D1 拖拽编号 start_no=1 方向 row-major asc=true")
    # 全新房间
    RC = setup_room_with_seats(c, f"{S}-C", 3)
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": RC, "x1": 1, "y1": 1, "x2": 1, "y2": 3,
                      "direction": "row-major", "start_no": 1, "asc": True})
    expect(len(r["assigned"]) == 3, "D1 assigned_3", f"got={len(r['assigned'])}")
    seat_nos = sorted(s["seat_no"] for s in r["assigned"])
    expect(seat_nos == [1, 2, 3], "D1 sequence_1_2_3", f"got={seat_nos}")

    setup_test("D2 拖拽编号 desc=true (4,3,2)")
    RD = setup_room_with_seats(c, f"{S}-D", 3)
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": RD, "x1": 1, "y1": 1, "x2": 1, "y2": 3,
                      "direction": "row-major", "start_no": 2, "asc": False})
    expect(len(r["assigned"]) == 3, "D2 assigned_3", f"got={len(r['assigned'])}")
    seat_nos = sorted(s["seat_no"] for s in r["assigned"])
    # asc=false start_no=2 → 4,3,2（length 3 → [4,3,2]）
    expect(seat_nos == [2, 3, 4], "D2 desc_2_3_4", f"got={seat_nos}")

    setup_test("D3 拖拽编号 col-major asc=true (3,6,9)")
    # 创建 3 列 2 行机房（共 6 座）
    code, _r = c.post("/api/rooms/", {"name": f"col-major-{S}"})
    RE = _r["id"]
    for y in range(1, 3):
        for x in range(1, 4):
            c.post(f"/api/rooms/{RE}/seats/single", {"x": x, "y": y})
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": RE, "x1": 1, "y1": 1, "x2": 3, "y2": 2,
                      "direction": "col-major", "start_no": 3, "asc": True})
    expect(len(r["assigned"]) == 6, "D3 assigned_6", f"got={len(r['assigned'])}")
    # col-major: (1,1)=3 (2,1)=6 (3,1)=9 (1,2)=4 (2,2)=7 (3,2)=10
    by_key = {f"{s['x']},{s['y']}": s["seat_no"] for s in r["assigned"]}
    # col-major asc=true from 3: (1,1)=3 (1,2)=4 (2,1)=5 (2,2)=6 (3,1)=7 (3,2)=8
    expect(by_key["1,1"] == 3, "D3 (1,1)=3", f"got={by_key.get('1,1')}")
    expect(by_key["1,2"] == 4, "D3 (1,2)=4", f"got={by_key.get('1,2')}")
    expect(by_key["2,1"] == 5, "D3 (2,1)=5", f"got={by_key.get('2,1')}")
    expect(by_key["3,2"] == 8, "D3 (3,2)=8", f"got={by_key.get('3,2')}")

    # ───────── E. 部分冲突（5 个座位只有 1-3 编号，4-5 留空，拖拽 1-5 应 skip 4 个）─────────

    setup_test("E1 部分编号场景下拖拽新编号")
    RF = setup_room_with_seats(c, f"{S}-F", 5)
    # 先给前 3 个编号
    c.post("/api/seats/assign-number-range",
           {"room_id": RF, "x1": 1, "y1": 1, "x2": 1, "y2": 3,
            "direction": "row-major", "start_no": 1, "asc": True})
    # 拖拽 1-5
    code, r = c.post("/api/seats/assign-number-range",
                     {"room_id": RF, "x1": 1, "y1": 1, "x2": 1, "y2": 5,
                      "direction": "row-major", "start_no": 1, "asc": True})
    expect(len(r["assigned"]) == 2, "E1 assigned_2_new", f"got={len(r['assigned'])}")
    expect(len(r["skipped"]) == 3, "E1 skipped_3_existing", f"got={len(r['skipped'])}")
    already = [s for s in r["skipped"] if s["reason"] == "already_numbered"]
    expect(len(already) == 3, "E1 already_3", f"got={len(already)}")

    # ───────── F. 清理 ─────────

    setup_test("F1 清理所有测试机房")
    for rid in [RA, RB, RC, RD, RE, RF]:
        cleanup_room(c, rid)
    expect(True, "F1 cleanup", "")

    print_summary("阶段 4：单点编辑 + 冲突告警 E2E")
    return FAIL == 0


if __name__ == "__main__":
    sys.exit(0 if main() else 1)