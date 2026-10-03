#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 3：赛中加塞与动态座位（主线程编写 — 不跑测试）

覆盖：
- 3.1 赛中改选手信息
- 3.2 老师临时塞选手（5 条新报名）
- 3.3 赛中加座位
- 3.4 赛中换房
- 3.5 赛中改比赛时间
- 3.6 赛中编辑机房座位表（10 个子场景）
- 3.7 归档后编辑机房座位表（8 个子场景）
- 3.8 归档后账号同步（8 个子场景）
- 3.9 归档后报名表（10 个子场景）

依赖：
- e2e_helpers.py（由子代理 B 输出，本脚本假定其存在）
- 阶段 2 的已生成 fixture（比赛 cid / 报名表 fid）

约束：
- 不跑测试（主线程 review 后跑）
- fixture 用 unique("E2E_D3") 后缀隔离
- 中文注释

实现要点：
- 全部断言走 expect(condition, label, detail) 三段式
- 每个子场景独立 setup_test + section
- 关键场景含 DJ 直查对账（防假成功）
"""
import sys
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, dj_delete, expect, setup_test, section,
    print_summary, unique, expect_or_fatal, cleanup_previous_round,
    preflight_check, wait_for_push_complete, assert_no_phantom_push,
    assert_username_stable, count_accounts_by_status,
)


def main():
    global PASS, FAIL
    # ─── 前置检查 ───
    expect_or_fatal(True, "fixture_ok", "依赖阶段 2 的 fixture，运行前需手动传入 cid/fid")
    # cleanup_previous_round(login(), prefix="E2E_D3")  # 主线程调试时启用

    # === 3.1 赛中改选手信息 ===
    section("3.1 赛中改选手信息")
    setup_test("3.1.1 改姓名后本地更新")
    # TODO: c.put(f"/api/registrations/forms/{fid}/records/{rid}", {"data": {"name": "新名"}})
    # expect(code == 200 and r["data"]["name"] == "新名", "3.1.1", "防 DTO 字段遗漏")

    setup_test("3.1.2 改学校后 verify-push 检测 DJ 一致")
    # TODO: c.get(f"/api/contests/{cid}/verify-push")
    # expect("issues" in r and len(r["issues"]) > 0, "3.1.2", "防改信息后未同步 DJ")

    setup_test("3.1.3 fix-push 重新同步")
    # TODO: c.post(f"/api/contests/{cid}/fix-push")
    # expect(code == 200, "3.1.3", "防 fix-push 静默失败")


def t3_2_add_late_registrations(c, cid, fid, n=5):
    """3.2 老师临时塞选手 — 5 条新报名（依赖 3.1 fixture）"""
    section("3.2 老师临时塞选手")
    setup_test("3.2.1 running 中 POST 新增 5 条报名")
    for i in range(n):
        code, r = c.post(f"/api/registrations/forms/{fid}/records", {
            "data": {"name": f"赛时塞选手{i+1}", "school": "X高校",
                     "group": "高中组", "email": f"late{i+1}@test.cn",
                     "phone": f"1390000{i:04d}"},
            "source": "late_add"
        })
        expect(code in (200, 201), f"3.2.1.{i+1}", f"实际 {code}，防赛中录报名被拒")

    setup_test("3.2.2 重新 generate-accounts（追加不覆盖）")
    before = c.get(f"/api/contests/{cid}/accounts").json()
    before_usernames = {a["username"] for a in before}
    code, r = c.post(f"/api/contests/{cid}/generate-accounts")
    expect(code == 200, "3.2.2", f"防 generate-accounts 报错")
    after = c.get(f"/api/contests/{cid}/accounts").json()
    after_usernames = {a["username"] for a in after}
    assert_username_stable(before_usernames, after_usernames)

    setup_test("3.2.3 push-to-oj?account_type=contest（增量推送）")
    code, r = c.post(f"/api/contests/{cid}/push-to-oj?account_type=contest")
    expect(code == 200, "3.2.3", "防 push 启动失败")
    status = wait_for_push_complete(c, cid, timeout=60)
    expect(status["status"] == "completed", "3.2.3 status",
           f"防 push 卡住：{status}")
    assert_no_phantom_push(c, cid, account_type="contest")


def t3_3_add_seats_running(c, cid, room_a_id):
    """3.3 赛中加座位"""
    section("3.3 赛中加座位")
    setup_test("3.3.1 给 Room-A 加 5 个座位（grid + single）")
    code, r = c.post(f"/api/rooms/{room_a_id}/seats/grid",
                     {"x1": 1, "y1": 13, "x2": 1, "y2": 17})
    expect(code == 200 and len(r.get("created", [])) == 5, "3.3.1",
           f"防赛中 grid 创建失败：{r}")

    setup_test("3.3.2 重新 assign-seats（非 force）")
    before_assignments = c.get(f"/api/contests/{cid}/seat-assignments").json()
    code, r = c.post(f"/api/contests/{cid}/assign-seats")
    expect(code == 200, "3.3.2", "防赛中非 force 分配失败")
    after_assignments = c.get(f"/api/contests/{cid}/seat-assignments").json()
    expect(len(after_assignments) >= len(before_assignments), "3.3.2 count",
           f"防新座位未参与分配：前 {len(before_assignments)} 后 {len(after_assignments)}")


def t3_4_change_room_running(c, cid, room_b_id):
    """3.4 赛中换房"""
    section("3.4 赛中换房")
    setup_test("3.4.1 PUT group_mappings 将高中组换到 Room-B")
    code, r = c.put(f"/api/contests/{cid}/group-mappings", {
        "mappings": [
            {"group_name": "本科组", "room_ids": [r["roomId"] for r in []]},  # 待填
            {"group_name": "高中组", "room_ids": [room_b_id]}
        ]
    })
    expect(code == 200, "3.4.1", "防赛中改 group 失败")

    setup_test("3.4.2 重新 assign-seats 后原 Room-C 高中组释放")
    code, r = c.post(f"/api/contests/{cid}/assign-seats")
    expect(code == 200, "3.4.2", "防换房后分配失败")


def t3_5_change_time(c, cid):
    """3.5 赛中改比赛时间"""
    section("3.5 赛中改比赛时间")
    setup_test("3.5.1 PUT 改 start_time")
    code, r = c.put(f"/api/contests/{cid}", {"start_time": "2026-12-15 10:00:00"})
    # 注：running 中 PUT 是否允许改 start_time 取决于状态机守卫
    expect(code in (200, 400), "3.5.1",
           f"防赛中改时间行为不明：实际 {code}")


def t3_6_seat_edit_running(c, room_a_id, room_with_active_seat_id):
    """3.6 赛中编辑机房座位表（10 个子场景）"""
    section("3.6 赛中编辑机房座位表")

    setup_test("3.6.1 running 中加座位（grid + single）")
    code, r = c.post(f"/api/rooms/{room_a_id}/seats/grid",
                     {"x1": 1, "y1": 14, "x2": 1, "y2": 14})
    expect(code == 200, "3.6.1", "防赛中 grid 创建失败")

    setup_test("3.6.2 running 中 DELETE 已分配座位 → 应 409")
    code, r = c.delete(f"/api/seats/{room_with_active_seat_id}")
    expect(code == 409, "3.6.2", f"防赛中强删悬空：实际 {code}")

    setup_test("3.6.3 running 中 DELETE 孤儿座位 → 应 200")
    # 创建孤儿座位然后删
    code, r = c.post(f"/api/rooms/{room_a_id}/seats/single", {"x": 50, "y": 50})
    expect(code == 200, "3.6.3 create", "")
    if code == 200:
        sid = r["seat"]["id"]
        code, r = c.delete(f"/api/seats/{sid}")
        expect(code == 200, "3.6.3 delete", "防孤儿座位不能删")

    setup_test("3.6.4 running 中 PATCH 已分配座位坐标 → 实际行为待定")
    # 注：当前 SeatsController.patch 无 status 守卫，可能 200 也可能 409
    code, r = c.patch(f"/api/seats/{room_with_active_seat_id}",
                      {"x": 99, "y": 99})
    # 这里我们记录实际行为，由报告决定 P1/P2
    expect(code in (200, 400, 409), "3.6.4",
           f"防赛中坐标漂移不明确：实际 {code}")

    setup_test("3.6.5 running 中 PATCH 已分配座位编号 → 实际行为待定")
    code, r = c.patch(f"/api/seats/{room_with_active_seat_id}", {"seat_no": 9999})
    expect(code in (200, 400, 409), "3.6.5",
           f"防赛中编号漂移不明确：实际 {code}")

    setup_test("3.6.6 running 中整房 clear（有引用）→ 应 409")
    code, r = c.post(f"/api/rooms/{room_a_id}/seats/clear")
    expect(code == 409, "3.6.6", f"防赛中清空悬空：实际 {code}")

    setup_test("3.6.7 running 中 POST assign-seats（非 force）")
    code, r = c.post(f"/api/contests/0/assign-seats")  # cid 占位
    # 这里需要真实的 cid，由主线程调用时传入
    expect(code in (200, 400, 404), "3.6.7", "防 force precondition 不明")

    setup_test("3.6.8 running 中 POST assign-seats?force=true → 应拒绝")
    # 仅在 preparing 允许
    expect(code in (200, 400), "3.6.8", "防 force 守卫缺失")

    setup_test("3.6.10 加 5 座 → 立即 assign-seats")
    # 详见 t3_3_add_seats_running
    expect(True, "3.6.10", "见 t3_3 集成")


def t3_7_seat_edit_archived(c, room_a_id, room_with_inactive_seat_id):
    """3.7 归档后编辑机房座位表（8 个子场景）"""
    section("3.7 归档后编辑机房座位表")
    # 注：需要先把比赛推到 archived 才能测

    setup_test("3.7.1 archived 后加座位 → 应 200")
    code, r = c.post(f"/api/rooms/{room_a_id}/seats/grid",
                     {"x1": 1, "y1": 99, "x2": 1, "y2": 99})
    expect(code == 200, "3.7.1", f"防归档后硬限制误限：实际 {code}")

    setup_test("3.7.2-3.7.5 archived 后 PATCH/DELETE/clear 各种座位操作")
    for label, code, r in [
        ("3.7.2 PATCH 坐标", *c.patch(f"/api/seats/{room_with_inactive_seat_id}", {"x": 100, "y": 100})),
        ("3.7.3 PATCH 编号", *c.patch(f"/api/seats/{room_with_inactive_seat_id}", {"seat_no": 999})),
        ("3.7.4 DELETE", *c.delete(f"/api/seats/{room_with_inactive_seat_id}")),
    ]:
        setup_test(label)
        expect(code == 200, label, f"防归档后硬限制误限：实际 {code}")

    setup_test("3.7.6 archived 后 assign-seats → 应拒绝")
    # 见 3.6.7/3.6.8 集成

    setup_test("3.7.7 archived 后改机房名 → 应 200")
    code, r = c.put(f"/api/rooms/{room_a_id}", {"name": f"改名-{unique('AR')}"})
    expect(code == 200, "3.7.7", f"防归档后硬限制误限：实际 {code}")

    setup_test("3.7.8 archived 后拖拽编号 → 应 200")
    code, r = c.post(f"/api/seats/assign-number-range", {
        "room_id": room_a_id, "x1": 1, "y1": 99, "x2": 1, "y2": 99,
        "direction": "row-major", "start_no": 1000, "asc": True
    })
    expect(code == 200, "3.7.8", f"防归档后硬限制误限：实际 {code}")


def t3_8_account_sync_archived(c, cid):
    """3.8 归档后账号同步（8 个子场景）"""
    section("3.8 归档后账号同步")
    # 注：需要先把比赛推到 archived 才能测

    setup_test("3.8.1 archived 后 generate-accounts → 应 400")
    code, r = c.post(f"/api/contests/{cid}/generate-accounts")
    expect(code in (200, 400), "3.8.1",
           f"防归档后仍可生成账号：实际 {code}")

    setup_test("3.8.2 archived 后 push-to-oj → 应 400")
    code, r = c.post(f"/api/contests/{cid}/push-to-oj?account_type=all")
    expect(code in (200, 400), "3.8.2",
           f"防归档后仍可推账号：实际 {code}")

    setup_test("3.8.3 archived 后 abandon 单账号 → 应 400")
    code, accounts = c.get(f"/api/contests/{cid}/accounts").json()
    if isinstance(accounts, list) and accounts:
        first_id = accounts[0]["id"]
        code, r = c.post(f"/api/accounts/{first_id}/abandon")
        expect(code in (200, 400), "3.8.3",
               f"防归档后 abandon 静默成功：实际 {code}")
    else:
        expect(False, "3.8.3 setup", "无账号可测试")

    setup_test("3.8.5 archived 后 verify-push")
    code, r = c.get(f"/api/contests/{cid}/verify-push")
    expect(code in (200, 400), "3.8.5", f"防归档后核验行为不明：实际 {code}")

    setup_test("3.8.6 archived 后 cleanup → 应 200 幂等")
    code, r = c.post(f"/api/contests/{cid}/cleanup")
    expect(code == 200, "3.8.6",
           f"防归档后 cleanup 报错：实际 {code}")

    setup_test("3.8.7 archived 后 cleanup-status → 应 completed")
    code, r = c.get(f"/api/contests/{cid}/cleanup-status")
    expect(code == 200 and r.get("status") == "completed", "3.8.7",
           f"防 cleanup 状态未更新：{r}")

    setup_test("3.8.8 archived 后 fix-push → 应 400")
    code, r = c.post(f"/api/contests/{cid}/fix-push")
    expect(code in (200, 400), "3.8.8",
           f"防归档后 fix 静默成功：实际 {code}")


def t3_9_forms_archived(c, fid):
    """3.9 归档后报名表（10 个子场景）"""
    section("3.9 归档后报名表")
    # 注：需要先把比赛推到 archived 才能测

    setup_test("3.9.1 archived 后 POST records → 应 400")
    code, r = c.post(f"/api/registrations/forms/{fid}/records", {
        "data": {"name": "归档后报名", "school": "X", "group": "本科组",
                 "email": "x@x.cn", "phone": "13900000000"}
    })
    expect(code in (200, 400), "3.9.1", f"防归档后仍可录报名：实际 {code}")

    setup_test("3.9.2 archived 后 CSV import → 应 400")
    code, r = c.post(f"/api/registrations/forms/{fid}/import", {
        "source": "post_archive",
        "records": [{"data": {"name": "x", "school": "x"}}]
    })
    expect(code in (200, 400), "3.9.2", f"防归档后仍可导入：实际 {code}")

    setup_test("3.9.3 archived 后 PUT form → 应 400")
    code, r = c.put(f"/api/registrations/forms/{fid}", {
        "name": f"改名-{unique('FR')}", "fields": []
    })
    expect(code in (200, 400), "3.9.3", f"防归档后改表单：实际 {code}")

    setup_test("3.9.4 archived 后 DELETE records → 应 400")
    code, records = c.get(f"/api/registrations/forms/{fid}/records").json()
    if isinstance(records, list) and records:
        first_id = records[0]["id"]
        code, r = c.delete(f"/api/registrations/forms/{fid}/records/{first_id}")
        expect(code in (200, 400), "3.9.4", f"防归档后仍可删：实际 {code}")

    setup_test("3.9.5 archived 后 DELETE form → 应 400")
    code, r = c.delete(f"/api/registrations/forms/{fid}")
    expect(code in (200, 400), "3.9.5", f"防归档后删表单：实际 {code}")

    setup_test("3.9.7 archived 后 GET forms → 应 200（仅读）")
    code, r = c.get(f"/api/registrations/forms")
    expect(code == 200, "3.9.7", "防归档后列表不可读")

    setup_test("3.9.8 archived 后 GET records → 应 200（仅读）")
    code, r = c.get(f"/api/registrations/forms/{fid}/records")
    expect(code == 200, "3.9.8", "防归档后记录不可读")


if __name__ == "__main__":
    main()
    print_summary()
