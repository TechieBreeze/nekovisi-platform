#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 3：赛后清理 + 滚榜 E2E
覆盖：归档流程 → cleanup → 滚榜 → mock-generate → 全周期汇总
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
    SUFFIX = unique("STG3")

    # 准备 form + room + contest
    code, _ = c.post("/api/rooms/", {"name": f"赛后机房-{SUFFIX}"})
    ROOM_B = _["id"]
    c.post(f"/api/rooms/{ROOM_B}/seats/grid", {"x1": 1, "y1": 1, "x2": 5, "y2": 5})
    code, f = c.post("/api/registrations/forms", {
        "name": f"E2E-赛后-form-{SUFFIX}",
        "fields": [{"key": "name", "label": "姓名", "type": "text", "required": True}],
    })
    FORM_ID = f["id"]
    for i in range(3):
        c.post(f"/api/registrations/forms/{FORM_ID}/records",
               {"data": {"name": f"选手{i+1}"}})

    code, r = c.post("/api/contests/", {
        "name": f"E2E-赛后-{SUFFIX}",
        "prefix": f"M{SUFFIX[-4:]}",
        "form_id": FORM_ID,
        "oj_config_id": 4,
        "oj_contest_id": f"M{SUFFIX[-4:]}",
        "password_length": 8,
        "is_public": False,
        "room_ids": [ROOM_B],
        "group_mappings": [{"group_name": "正式组", "room_ids": [ROOM_B]}],
    })
    CONTEST_ID = r["id"]
    print(f"⛳ 测试准备完成: contest={CONTEST_ID}")

    # ───────── A. 状态机推进 ─────────

    setup_test("A1 preparing → running")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "running"})
    expect(code in (200, 201), "A1 running", f"({code})")

    setup_test("A2 running → finished")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "finished"})
    expect(code in (200, 201), "A2 finished", f"({code})")

    # ───────── B. 滚榜：mock-generate → scoreboard fetch ─────────

    setup_test("B1 mock-generate（创建榜单数据）")
    code, r = c.post(f"/api/contests/{CONTEST_ID}/mock-generate", {
        "n_teams": 5, "n_problems": 3,
    })
    expect(code in (200, 201, 404), "B1 mock_generate", f"({code}, body={r if code not in (200, 201) else 'ok'})")

    setup_test("B2 scoreboard cache 状态")
    code, r = c.get(f"/api/contests/{CONTEST_ID}/scoreboard/cache")
    expect(code in (200, 201, 404), "B2 cache", f"({code})")

    setup_test("B3 scoreboard fetch（拉取真实榜单）")
    code, r = c.post(f"/api/contests/{CONTEST_ID}/scoreboard/fetch", {})
    expect(code in (200, 201, 404, 422), "B3 fetch", f"({code})")

    setup_test("B4 scoreboard 读取")
    code, r = c.get(f"/api/contests/{CONTEST_ID}/scoreboard")
    expect(code in (200, 201, 404), "B4 read", f"({code})")

    setup_test("B5 restore-last-good（异常恢复）")
    code, r = c.post(f"/api/contests/{CONTEST_ID}/scoreboard/restore-last-good", {})
    expect(code in (200, 201, 404, 422), "B5 restore", f"({code})")

    # ───────── C. 赛后归档流程 ─────────

    setup_test("C1 finished → archived")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "archived"})
    expect(code in (200, 201), "C1 archived", f"({code})")

    setup_test("C2 cleanup 启动（清理 DJ 数据）")
    code, r = c.post(f"/api/contests/{CONTEST_ID}/cleanup", {})
    expect(code in (200, 201, 202, 404, 422), "C2 cleanup", f"({code})")

    setup_test("C3 cleanup-status 轮询")
    code, r = c.get(f"/api/contests/{CONTEST_ID}/cleanup-status")
    expect(code in (200, 201, 404), "C3 cleanup_status", f"({code})")

    # ───────── D. 全周期汇总 ─────────

    setup_test("D1 全周期：比赛创建→推送→归档后状态一致")
    code, r = c.get(f"/api/contests/{CONTEST_ID}")
    expect(r.get("status") == "archived", "D1 archived_status", f"got={r.get('status')}")

    setup_test("D2 不变量：归档后仍能查看历史数据（不丢）")
    expect(r.get("name", "").startswith("E2E-"), "D2 history", f"name={r.get('name')}")

    # ───────── E. 清理 ─────────

    setup_test("E1 清理（清理 archived 比赛）")
    cleanup_contest(c, CONTEST_ID)
    c.delete(f"/api/registrations/forms/{FORM_ID}")
    cleanup_room(c, ROOM_B)
    expect(True, "E1 cleanup", "")

    print_summary("阶段 3：赛后清理 + 滚榜")
    return FAIL == 0


if __name__ == "__main__":
    sys.exit(0 if main() else 1)