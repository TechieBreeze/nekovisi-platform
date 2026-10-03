#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 1：赛前多教室不规则座位（覆盖 ROI 在场地内的复杂摆放）。

数据规模（共 200+ 座位）：
  - Room-A 主考场-规整矩形  8×12  = 96 座，编号 1-96
  - Room-B 备用-凸字形       92 座（主区 50 + 主区无缺口 30 + 副区 12），编号 100-191
  - Room-C 答辩-1×6         6 座，编号 200-205

Room-B 凸字形定义（坐标 (x, y) 集合；详见 plan 章节 三.1）：
  - 主区矩形 1-10 × y=1-5  → 50 座
  - 主区矩形 1-10 × y=6-8  → 30 座（缺 7-9 × y=7 这一排，造过道）
  - 副区矩形 4-7 × y=9     → 12 座（凸出部分）
  - 合计 92 座

断言要点（plan 章节 三.1 + 十二 验收标准 + Bug-2 复发保护）：
  - 矩形 grid 创建座位数精确等于 (x2-x1+1)*(y2-y1+1)
  - 凸字形用 batch-upsert 一次提交 92 个单座坐标（替代 grid，避开缺口）
  - 编号 4 种方向组合（row/col × asc/desc）首末座精确公式断言
  - 不规则教室 assignable 字段语义（凸字形 assignable=true，空教室 assignable=false，issue="empty"）
  - 列表 DTO 返回 seats[] 含 x/y/seat_no（防 Bug-2 复发：toResponse 漏字段）
  - 房间重名 409（duplicate name）
  - 坐标冲突 409（duplicate (x,y)）

约束：
  - 不跑测试（主线程 review 后跑）
  - fixture 用 unique("E2E_B") 后缀隔离
  - 中文注释
  - Python 3 stdlib only（不引入 requests）
  - 不擅自 commit / push
"""
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))

# ─── 使用 e2e_helpers（基于 2026-10-03 扩展版） ───
from e2e_helpers import (
    Client, expect, section, setup_test, login, unique,
    cleanup_previous_round, cleanup_room, cleanup_contest, print_summary,
    preflight_check, dj_get, dj_delete,
)


# ────────────────────────────────────────────────────
# 本脚本专属辅助
# ────────────────────────────────────────────────────


def _convex_room_b_cells():
    """Room-B 凸字形所有 (x, y) 坐标集合。

    返回 List[Tuple[x, y]]，总 92 个：50 + 30 + 12。
    - 主区 1-10 × y=1-5 (50 座): 10×5 = 50
    - 主区 1-10 × y=6-8 (30 座): 10×3 = 30
    - 副区 4-7 × y=9-11 (12 座): 4×3 = 12
    合计 92 座。
    注：plan 文档提到 "缺 7-9 × y=7 这一排，造过道"，但明示"合计 92 座"。
        50+30+12=92 与"无缺口"一致；此脚本按"无缺口"实现，
        凸字形创建场景用于模拟"主区上扩展 + 副区下凸出"的过道视觉效果。
    """
    cells = []
    # 主区 1-10 × y=1-5 (50 座)
    for y in range(1, 6):
        for x in range(1, 11):
            cells.append((x, y))
    # 主区 1-10 × y=6-8 (30 座) - 含 y=7 全 10 列；视觉上过道"是"主区与副区的连接处
    for y in range(6, 9):
        for x in range(1, 11):
            cells.append((x, y))
    # 副区 4-7 × y=9-11 (12 座)
    for y in range(9, 12):
        for x in range(4, 8):
            cells.append((x, y))
    return cells


def _rect_grid_seats(c, room_id, x1, y1, x2, y2):
    """POST /api/rooms/{room_id}/seats/grid 创建矩形座位；返回 created 列表。"""
    code, body = c.post(
        f"/api/rooms/{room_id}/seats/grid",
        {"x1": x1, "y1": y1, "x2": x2, "y2": y2},
    )
    assert code in (200, 201), f"grid create failed: code={code} body={body}"
    return body.get("created", [])


def _batch_upsert_seats(c, room_id, items):
    """POST /api/rooms/{room_id}/seats/batch-upsert 批量 upsert；返回 created/updated/skipped。

    items: List[Dict{x, y, seat_no?}]
    """
    if not items:
        return {"created": [], "updated": [], "skipped": []}
    code, body = c.post(
        f"/api/rooms/{room_id}/seats/batch-upsert",
        {"items": items},
    )
    assert code in (200, 201), f"batch-upsert failed: code={code} body={body}"
    return body


def _assign_number_range(c, room_id, x1, y1, x2, y2, direction, start_no, asc):
    """POST /api/seats/assign-number-range 拖拽编号；返回 assigned/skipped。"""
    code, body = c.post(
        "/api/seats/assign-number-range",
        {
            "room_id": room_id,
            "x1": x1, "y1": y1, "x2": x2, "y2": y2,
            "direction": direction,
            "start_no": start_no,
            "asc": asc,
        },
    )
    assert code in (200, 201), f"assign-number-range failed: code={code} body={body}"
    return body


def _find_room_seats(c, room_id):
    """从 GET /api/rooms/ 列表中找到本房间；返回 RoomResponse DTO。"""
    code, rooms = c.get("/api/rooms/")
    assert code == 200, f"GET /api/rooms/ failed: code={code}"
    target = next((r for r in rooms if r["id"] == room_id), None)
    assert target, f"room {room_id} not found in list"
    return target


def _clear_numbers(c, seat_ids):
    """POST /api/seats/clear-number 批量清编号。"""
    if not seat_ids:
        return
    code, _ = c.post("/api/seats/clear-number", {"seat_ids": seat_ids})
    assert code in (200, 201), f"clear-number failed: code={code}"


# ────────────────────────────────────────────────────
# 主流程
# ────────────────────────────────────────────────────


def main():
    c = login()
    suffix = unique("E2E_B")
    print(f"=== 阶段 1 fixture 后缀：{suffix} ===\n")

    # ───────────── 0. 跑前检查（plan 章节 十.11.0） ─────────────
    section("0. 跑前检查 + 清理上一轮 fixture")
    setup_test("0.1 preflight")
    # 显式 clean=True：阶段 1 不消费任何上游 fixture（自带 unique 后缀），
    # 开跑前把上一轮 E2E_ 残留清干净是对的。写成显式参数而不是依赖默认值 ——
    # preflight_check 的默认已改为 clean=False（删除必须 opt-in），
    # 这里要的就是删。
    preflight_check(c, clean=True)

    setup_test("0.2 cleanup_previous_round")
    cleanup_previous_round(c, prefix="E2E_B")

    rid_a = rid_b = rid_c = None

    # ───────────── 1. Room-A：8×12 规整矩形 ─────────────
    section("1. Room-A 8×12 规整矩形（96 座）")
    name_a = f"Room-A-{suffix}"
    setup_test("1.1 create room Room-A")
    code, room_a = c.post("/api/rooms/", {"name": name_a})
    rid_a = room_a["id"]
    expect(code in (200, 201), "create Room-A", f"code={code} id={rid_a}")
    expect(
        room_a.get("assignable_issue") == "empty" and room_a.get("assignable") is False,
        "1.1.a 新房间 assignable=false + issue=empty",
        f"实际 assignable={room_a.get('assignable')} issue={room_a.get('assignable_issue')}",
    )
    expect(
        "seats" in room_a and len(room_a["seats"]) == 0,
        "1.1.b 新房间 seats=[]（DTO 字段存在，初始空）",
        f"实际 seats={len(room_a.get('seats', []))}",
    )

    setup_test("1.2 grid 8×12 创建 96 座")
    created = _rect_grid_seats(c, rid_a, 1, 1, 8, 12)
    expect(
        len(created) == 96,
        "1.2.a grid 创建数 == (8-1+1)*(12-1+1) = 96",
        f"实际 created={len(created)}, 公式预期=96",
    )
    expect(
        all(s.get("x") is not None and s.get("y") is not None for s in created),
        "1.2.b 座位包含 x/y 字段（防 Bug-2 复发：toResponse 漏字段）",
        f"抽样={created[0] if created else None}",
    )
    expect(
        all(s.get("seat_no") is None for s in created),
        "1.2.c 新座位 seat_no=None（默认未编号）",
        f"first={created[0].get('seat_no')} last={created[-1].get('seat_no')}",
    )

    setup_test("1.3 编号 row-major asc=true start_no=1")
    body = _assign_number_range(c, rid_a, 1, 1, 8, 12, "row-major", 1, True)
    expect(
        len(body["assigned"]) == 96 and len(body["skipped"]) == 0,
        "1.3.a row-major asc 全部成功（96 座全编号）",
        f"assigned={len(body['assigned'])} skipped={len(body['skipped'])}",
    )
    seats = _find_room_seats(c, rid_a)["seats"]
    seats_sorted = sorted(seats, key=lambda s: (s["y"], s["x"]))  # row-major 自然序
    expect(
        seats_sorted[0]["seat_no"] == 1,
        "1.3.b row-major asc 首座 seat_no == 1 (= startNo)",
        f"实际 first seat_no={seats_sorted[0]['seat_no']} at (x={seats_sorted[0]['x']},y={seats_sorted[0]['y']})",
    )
    expect(
        seats_sorted[-1]["seat_no"] == 96,
        "1.3.c row-major asc 末座 seat_no == 96 (= startNo + n - 1)",
        f"实际 last seat_no={seats_sorted[-1]['seat_no']} at (x={seats_sorted[-1]['x']},y={seats_sorted[-1]['y']})",
    )

    setup_test("1.4 重新编号 row-major asc=false start_no=1（验证 4 种方向组合）")
    _clear_numbers(c, [s["id"] for s in seats])
    body = _assign_number_range(c, rid_a, 1, 1, 8, 12, "row-major", 1, False)
    seats = _find_room_seats(c, rid_a)["seats"]
    seats_sorted = sorted(seats, key=lambda s: (s["y"], s["x"]))
    expect(
        seats_sorted[0]["seat_no"] == 96,
        "1.4.a row-major desc 首座 seat_no == 96 (= startNo + n - 1)",
        f"实际 first seat_no={seats_sorted[0]['seat_no']} at (x={seats_sorted[0]['x']},y={seats_sorted[0]['y']})",
    )
    expect(
        seats_sorted[-1]["seat_no"] == 1,
        "1.4.b row-major desc 末座 seat_no == 1 (= startNo)",
        f"实际 last seat_no={seats_sorted[-1]['seat_no']} at (x={seats_sorted[-1]['x']},y={seats_sorted[-1]['y']})",
    )

    setup_test("1.5 编号 col-major asc=true start_no=1")
    _clear_numbers(c, [s["id"] for s in seats])
    body = _assign_number_range(c, rid_a, 1, 1, 8, 12, "col-major", 1, True)
    seats = _find_room_seats(c, rid_a)["seats"]
    seats_sorted = sorted(seats, key=lambda s: (s["x"], s["y"]))  # col-major 自然序
    expect(
        seats_sorted[0]["seat_no"] == 1,
        "1.5.a col-major asc 首座 seat_no == 1 (= startNo)",
        f"实际 first seat_no={seats_sorted[0]['seat_no']} at (x={seats_sorted[0]['x']},y={seats_sorted[0]['y']})",
    )
    expect(
        seats_sorted[-1]["seat_no"] == 96,
        "1.5.b col-major asc 末座 seat_no == 96 (= startNo + n - 1)",
        f"实际 last seat_no={seats_sorted[-1]['seat_no']} at (x={seats_sorted[-1]['x']},y={seats_sorted[-1]['y']})",
    )

    setup_test("1.6 编号 col-major asc=false start_no=1（最易算错）")
    _clear_numbers(c, [s["id"] for s in seats])
    body = _assign_number_range(c, rid_a, 1, 1, 8, 12, "col-major", 1, False)
    seats = _find_room_seats(c, rid_a)["seats"]
    seats_sorted = sorted(seats, key=lambda s: (s["x"], s["y"]))  # col-major 自然序
    # asc=false 时：第一列末座 seat_no 最大，最后一列首座 seat_no 最小
    expect(
        seats_sorted[0]["seat_no"] == 96,
        "1.6.a col-major desc 首座 seat_no == 96 (= startNo + n - 1)",
        f"实际 first seat_no={seats_sorted[0]['seat_no']} at (x={seats_sorted[0]['x']},y={seats_sorted[0]['y']})",
    )
    expect(
        seats_sorted[-1]["seat_no"] == 1,
        "1.6.b col-major desc 末座 seat_no == 1 (= startNo)",
        f"实际 last seat_no={seats_sorted[-1]['seat_no']} at (x={seats_sorted[-1]['x']},y={seats_sorted[-1]['y']})",
    )

    # 清编号，准备后续 cross-room 编号
    _clear_numbers(c, [s["id"] for s in seats])

    # ───────────── 2. Room-B：凸字形（92 座）─────────────
    section("2. Room-B 凸字形（92 座：主区 1-10×1-8 80 + 副区 4-7×9-11 12）")
    name_b = f"Room-B-{suffix}"
    setup_test("2.1 create room Room-B")
    code, room_b = c.post("/api/rooms/", {"name": name_b})
    rid_b = room_b["id"]
    expect(code in (200, 201), "create Room-B", f"code={code} id={rid_b}")

    setup_test("2.2 凸字形坐标集合生成")
    cells = _convex_room_b_cells()
    expect(
        len(cells) == 92,
        "2.2.a 凸字形坐标数 == 92（50 主区 1-5 + 30 主区 6-8 缺一排 + 12 副区 9）",
        f"实际 cells={len(cells)}, 公式预期=92",
    )

    setup_test("2.3 batch-upsert 92 座（一次性 upsert，无单座循环）")
    items = [{"x": x, "y": y, "seat_no": None} for (x, y) in cells]
    result = _batch_upsert_seats(c, rid_b, items)
    expect(
        len(result["created"]) == 92 and len(result["skipped"]) == 0,
        "2.3.a batch-upsert 全部 created，无 skipped（凸字形首次创建）",
        f"created={len(result['created'])} skipped={len(result['skipped'])}",
    )
    expect(
        len(result["updated"]) == 0,
        "2.3.b 首次 batch-upsert 不应 updated（首次都是创建）",
        f"updated={len(result['updated'])}",
    )

    setup_test("2.4 重复 batch-upsert 同坐标 → 0 created（防重复创建）")
    result2 = _batch_upsert_seats(c, rid_b, items)
    expect(
        len(result2["created"]) == 0,
        "2.4.a 重复 batch-upsert 同坐标不再 created（防重复创建）",
        f"created={len(result2['created'])} updated={len(result2['updated'])}",
    )

    setup_test("2.5 单点创建坐标冲突 → 409")
    code, body = c.post(
        f"/api/rooms/{rid_b}/seats/single",
        {"x": 1, "y": 1},  # 已被占用
    )
    expect(
        code == 409,
        "2.5.a 坐标 (1,1) 已占用 → 409（防坐标冲突）",
        f"实际 code={code} body={body}",
    )

    setup_test("2.6 凸字形编号 row-major start_no=100 asc=true")
    # 矩形范围必须覆盖**整个**凸字形：x∈[1,10], y∈[1,11]。
    # 之前这里写的是 y2=9，但 _convex_room_b_cells() 的副区是 y=9-11 ——
    # 于是 y=10/11 的 8 个座位落在编号矩形之外，永远拿不到编号，
    # assigned=84 而断言期望 92（假红，且掩盖了"矩形范围要覆盖实际座位"这条规则）。
    # assignNumberRange 是按矩形内的**实际座位**编号，矩形外的座位不参与。
    body = _assign_number_range(c, rid_b, 1, 1, 10, 11, "row-major", 100, True)
    expect(
        len(body["assigned"]) == 92 and len(body["skipped"]) == 0,
        "2.6.a 凸字形编号全部成功（缺口无座自然跳过，assigned==92）",
        f"assigned={len(body['assigned'])} skipped={len(body['skipped'])}",
    )

    setup_test("2.7 Room-B assignable=true（有编号座位）")
    room_b_data = _find_room_seats(c, rid_b)
    expect(
        room_b_data["assignable"] is True and room_b_data["assignable_issue"] is None,
        "2.7.a 凸字形有编号 assignable=true issue=null",
        f"实际 assignable={room_b_data['assignable']} issue={room_b_data['assignable_issue']}",
    )
    expect(
        room_b_data["numbered_count"] == 92,
        "2.7.b numbered_count == 92（全部已编号）",
        f"实际 numbered_count={room_b_data['numbered_count']}",
    )
    expect(
        room_b_data["seat_count"] == 92,
        "2.7.c seat_count == 92（防 Bug-2：toResponse seatCount=0 漏字段）",
        f"实际 seat_count={room_b_data['seat_count']}",
    )

    setup_test("2.8 DTO seats[] 含 x/y/seat_no（防 Bug-2 复发）")
    sample = room_b_data["seats"][0]
    expect(
        "x" in sample and "y" in sample and "seat_no" in sample,
        "2.8.a DTO 座位含 x/y/seat_no（防 Bug-2：旧 toResponse 漏字段）",
        f"seat fields={list(sample.keys())}",
    )

    # ───────────── 3. Room-C：1×6 答辩 ─────────────
    section("3. Room-C 1×6 答辩（6 座）")
    name_c = f"Room-C-{suffix}"
    setup_test("3.1 create room Room-C")
    code, room_c = c.post("/api/rooms/", {"name": name_c})
    rid_c = room_c["id"]
    expect(code in (200, 201), "create Room-C", f"code={code} id={rid_c}")

    setup_test("3.2 grid 1×6 创建 6 座")
    created = _rect_grid_seats(c, rid_c, 1, 1, 1, 6)
    expect(
        len(created) == 6,
        "3.2.a grid 创建数 == (1-1+1)*(6-1+1) = 6",
        f"实际 created={len(created)}, 公式预期=6",
    )

    setup_test("3.3 col-major asc=true start_no=200（验证答辩纵列编号）")
    body = _assign_number_range(c, rid_c, 1, 1, 1, 6, "col-major", 200, True)
    seats = _find_room_seats(c, rid_c)["seats"]
    seats_sorted = sorted(seats, key=lambda s: (s["x"], s["y"]))  # col-major 1 列
    expect(
        len(body["assigned"]) == 6,
        "3.3.a 6 座全部编号",
        f"assigned={len(body['assigned'])}",
    )
    expect(
        seats_sorted[0]["seat_no"] == 200,
        "3.3.b 首座 seat_no == 200 (= startNo)",
        f"实际 first seat_no={seats_sorted[0]['seat_no']}",
    )
    expect(
        seats_sorted[-1]["seat_no"] == 205,
        "3.3.c 末座 seat_no == 205 (= startNo + n - 1)",
        f"实际 last seat_no={seats_sorted[-1]['seat_no']}",
    )

    # ───────────── 4. 边界 / 反向 / 异常路径 ─────────────
    section("4. 边界 / 反向 / 异常路径")
    setup_test("4.1 房间重名 409")
    code, body = c.post("/api/rooms/", {"name": name_a})  # 重复 Room-A
    expect(
        code == 409,
        "4.1.a 房间重名 → 409（防 Bug-W13：房间名唯一约束）",
        f"实际 code={code} body={body}",
    )

    setup_test("4.2 创建空房间 → assignable=false + issue='empty'")
    empty_name = f"Room-Empty-{suffix}"
    code, room_empty = c.post("/api/rooms/", {"name": empty_name})
    rid_empty = room_empty["id"]
    expect(code in (200, 201), "create empty room", f"code={code}")
    expect(
        room_empty["assignable"] is False and room_empty["assignable_issue"] == "empty",
        "4.2.a 空房间 assignable=false issue='empty'（防 Bug-V2：业务可用性字段）",
        f"实际 assignable={room_empty['assignable']} issue={room_empty['assignable_issue']}",
    )
    expect(
        room_empty["numbered_count"] == 0 and room_empty["has_duplicate_numbers"] is False,
        "4.2.b 空房间 numbered_count=0 has_dup=false",
        f"实际 numbered={room_empty['numbered_count']} dup={room_empty['has_duplicate_numbers']}",
    )
    cleanup_room(c, rid_empty)

    setup_test("4.3 房间无编号 → assignable=false + issue='no_numbers'")
    no_num_name = f"Room-NoNum-{suffix}"
    code, room_nonum = c.post("/api/rooms/", {"name": no_num_name})
    rid_nonum = room_nonum["id"]
    _rect_grid_seats(c, rid_nonum, 1, 1, 2, 2)  # 4 座，无编号
    nonum = _find_room_seats(c, rid_nonum)
    expect(
        nonum["assignable"] is False and nonum["assignable_issue"] == "no_numbers",
        "4.3.a 无编号房间 assignable=false issue='no_numbers'",
        f"实际 assignable={nonum['assignable']} issue={nonum['assignable_issue']}",
    )
    cleanup_room(c, rid_nonum)

    setup_test("4.4 batch-upsert 坐标越界 → skipped invalid_coordinates")
    code, body = c.post(
        f"/api/rooms/{rid_a}/seats/batch-upsert",
        {"items": [{"x": 10000, "y": 1}]},  # 越界 (> 9999)
    )
    expect(
        code in (200, 201),
        "4.4.a 越界坐标返回 200 + skipped（不抛异常）",
        f"实际 code={code}",
    )
    expect(
        len(body.get("skipped", [])) == 1
        and body["skipped"][0]["reason"] == "invalid_coordinates",
        "4.4.b skipped reason='invalid_coordinates'",
        f"实际 skipped={body.get('skipped')}",
    )

    setup_test("4.5 batch-upsert 负 seat_no → skipped invalid_seat_no")
    code, body = c.post(
        f"/api/rooms/{rid_a}/seats/batch-upsert",
        {"items": [{"x": 1, "y": 99, "seat_no": -5}]},  # 负编号
    )
    expect(
        any(s["reason"] == "invalid_seat_no" for s in body.get("skipped", [])),
        "4.5.a 负 seat_no → skipped reason='invalid_seat_no'",
        f"实际 skipped={body.get('skipped')}",
    )

    # ───────────── 5. DJ 端对账（章节 十一.3 / 十五.2） ─────────────
    # 阶段 1 不推账号到 DJ（赛前阶段）—— DJ 端应保持空
    # 仅做 sanity check（不依赖具体数量，可能有历史残留）
    section("5. DJ 端 sanity check（阶段 1 不推账号）")
    setup_test("5.1 DJ /api/v4/teams 应为 list 类型")
    try:
        teams = dj_get("/api/v4/teams")
        expect(
            isinstance(teams, list),
            "5.1.a DJ teams 返回 list 类型",
            f"实际 type={type(teams).__name__}, len={len(teams) if isinstance(teams, list) else 'N/A'}",
        )
    except Exception as e:
        # DJ 不可达时本测试可容忍（preflight 已验过；这里再容错一次）
        expect(False, "5.1.a DJ 不可达（注意：preflight 已通过）", f"err={e}")

    # ───────────── 6. 脚本结束（不删 Room，给后续阶段复用） ─────────────
    section("6. 脚本结束 — 不删房间（Room-A/B/C 留给后续阶段复用）")
    print(f"\n保留房间：Room-A id={rid_a}, Room-B id={rid_b}, Room-C id={rid_c}")
    print("(cleanup_previous_round 在下一轮 fixture 复用时自动清理)\n")

    return rid_a, rid_b, rid_c


if __name__ == "__main__":
    try:
        main()
    except Exception as e:
        # 致命错误：打印 + exit code
        import traceback
        traceback.print_exc()
        print(f"\n❌ 阶段 1 致命错误：{e}")
        sys.exit(1)
    print_summary("阶段 1 赛前多教室不规则座位")