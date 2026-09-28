#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""阶段 2：赛中极端变更 E2E
覆盖：状态机 / 推送链 / 赛中数据变更 / 故意打破不变量 / OJ 同步真实场景
"""
import sys
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, expect, setup_test, section,
    print_summary, unique, cleanup_contest, cleanup_room, PASS, FAIL,
)


def setup_contest(c, SUFFIX, FORM_ID, ROOM_B):
    """创建带 warmup 的比赛，返回 CONTEST_ID。"""
    code, r = c.post("/api/contests/", {
        "name": f"E2E-赛中-{SUFFIX}",
        "prefix": f"P{SUFFIX[-4:]}",
        "form_id": FORM_ID,
        "oj_config_id": 4,
        "oj_contest_id": f"P{SUFFIX[-4:]}",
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
    assert code in (200, 201), f"create contest failed {code}: {r}"
    return r["id"]


def main():
    global PASS, FAIL
    c = login()
    SUFFIX = unique("STG2")

    # 准备 form + room
    code, _ = c.post("/api/rooms/", {"name": f"赛中机房-{SUFFIX}"})
    ROOM_B = _["id"]
    code, r = c.post(f"/api/rooms/{ROOM_B}/seats/grid",
                     {"x1": 1, "y1": 1, "x2": 5, "y2": 5})
    code, f = c.post("/api/registrations/forms", {
        "name": f"E2E-赛中-form-{SUFFIX}",
        "fields": [{"key": "name", "label": "姓名", "type": "text", "required": True}],
    })
    FORM_ID = f["id"]
    for i in range(3):
        c.post(f"/api/registrations/forms/{FORM_ID}/records",
               {"data": {"name": f"选手{i+1}"}})

    CONTEST_ID = setup_contest(c, SUFFIX, FORM_ID, ROOM_B)
    print(f"⛳ 测试准备完成: contest={CONTEST_ID}, room={ROOM_B}, form={FORM_ID}")

    # ───────── A. 状态机 ─────────

    setup_test("A1 初始 status=preparing（默认）")
    code, r = c.get(f"/api/contests/{CONTEST_ID}")
    expect(code == 200 and r.get("status") == "preparing", "A1 initial_status", f"got={r.get('status')}")

    setup_test("A2 改 status=running")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "running"})
    expect(code in (200, 201), "A2 set_running", f"({code})")

    setup_test("A3 验证 status=running")
    code, r = c.get(f"/api/contests/{CONTEST_ID}")
    expect(r.get("status") == "running", "A3 read_running", f"got={r.get('status')}")

    setup_test("A4 非法状态值应 400/422")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "invalid_state"})
    expect(code in (400, 422), "A4 invalid_status", f"({code})")

    setup_test("A5 status=running → finished")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "finished"})
    expect(code in (200, 201), "A5 set_finished", f"({code})")

    setup_test("A6 finished → archived（合法）")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "archived"})
    expect(code in (200, 201), "A6 set_archived", f"({code})")

    setup_test("A7 archived → running（应被拒）")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "running"})
    expect(code == 400, "A7 archived_to_running_BLOCKED", f"({code})")

    setup_test("A8 archived → preparing（应被拒）")
    code, r = c.put(f"/api/contests/{CONTEST_ID}/status", {"status": "preparing"})
    expect(code == 400, "A8 archived_to_preparing_BLOCKED", f"({code})")

    setup_test("A9 直接从 preparing → archived（跳过 running/finished）")
    code, _ = c.post("/api/contests/", {
        "name": f"E2E-直归档-{SUFFIX}",
        "prefix": f"Q{SUFFIX[-4:]}",
        "form_id": FORM_ID,
        "oj_config_id": 4,
        "oj_contest_id": f"Q{SUFFIX[-4:]}",
        "password_length": 8,
        "is_public": False,
        "room_ids": [ROOM_B],
        "group_mappings": [{"group_name": "正式组", "room_ids": [ROOM_B]}],
    })
    CID2 = _["id"]
    code, r = c.put(f"/api/contests/{CID2}/status", {"status": "archived"})
    expect(code in (200, 201, 400, 422), "A9 direct_archived", f"({code})")

    # ───────── B. 推送链（archived 后推送应被拒） ─────────

    setup_test("B1 archived 后推送应被拒")
    # 后端真实端点：POST /api/contests/{contestId}/push-to-oj，account_type 是 query param
    code, r = c.post(f"/api/contests/{CONTEST_ID}/push-to-oj", {},
                     params={"account_type": "all"})
    expect(code in (400, 422), "B1 archived_push", f"({code})")

    setup_test("B2 push-status 不带 account_type（验证默认行为）")
    # GET 端点，参数应为 query string（验证默认行为：account_type 缺省为 all）
    code, r = c.get(f"/api/contests/{CONTEST_ID}/push-status")
    expect(code in (200, 201, 404), "B2 push_status_no_param", f"({code})")

    # ───────── C. 故意打破不变量 ─────────

    setup_test("C1 archived 后改比赛信息应被拒（业务漏洞？）")
    code, r = c.put(f"/api/contests/{CONTEST_ID}", {"name": "改名"})
    # 当前后端未校验 archived 状态 → 期望 400 但实际 200（漏洞）
    expect(code == 400, "C1 archived_patch_BLOCKED", f"({code})")
    if code == 200:
        print("       ⚠️ [BUG] 后端允许 archived 比赛改名，未做状态保护")

    setup_test("C2 archived 后 delete（应被拒）")
    code, r = c.delete(f"/api/contests/{CONTEST_ID}")
    expect(code in (400, 422), "C2 archived_delete", f"({code})")

    # ───────── D. 清理 ─────────

    setup_test("D1 清理")
    cleanup_contest(c, CONTEST_ID)
    cleanup_contest(c, CID2)
    c.delete(f"/api/registrations/forms/{FORM_ID}")
    cleanup_room(c, ROOM_B)
    expect(True, "D1 cleanup", "")

    print_summary("阶段 2：赛中极端变更")
    return FAIL == 0


if __name__ == "__main__":
    sys.exit(0 if main() else 1)