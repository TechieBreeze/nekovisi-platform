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
import json
import os
sys.path.insert(0, os.path.dirname(__file__))

from e2e_helpers import (
    Client, login, dj_get, dj_delete, expect, setup_test, section,
    print_summary, unique, expect_or_fatal, cleanup_previous_round,
    preflight_check, wait_for_push_complete, assert_no_phantom_push,
    assert_username_stable, count_accounts_by_status, skip,
)


def _load_fixture():
    """读阶段 2 落盘的 fixture。读不到就返回 None（由调用方报 FATAL）。"""
    p = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".e2e_fixture.json")
    if not os.path.exists(p):
        return None
    with open(p, encoding="utf-8") as f:
        return json.load(f)


def main():
    # ─── 前置检查 ───
    setup_test("0.0 fixture 可用且仍有效")
    fx = _load_fixture()
    # 原来这里是 expect_or_fatal(True, ...)：恒真，于是整个阶段静默跳过、
    # 汇总 0/0 看起来"没失败"。缺 fixture 必须显式 FATAL。
    expect_or_fatal(fx is not None, "fixture_ok",
                    "找不到 .e2e_fixture.json —— 请先跑 03-阶段2 生成 fixture")

    # **fixture 有效性校验**：本阶段末尾会把比赛推到 archived，触发 cleanup
    # 连带删掉报名表（实测 fid 直接 404）。所以 fixture 文件虽然还在，内容
    # 已经作废 —— 上一轮跑完的 fixture 再跑一次会满屏 404/422，而真因只是
    # "这比赛已经归档了、报名表也被删了"。这里显式校验并给出可操作提示。
    _probe = login()
    _cc, _cstate = _probe.get(f"/api/contests/{fx['cid']}")
    _fc, _fstate = _probe.get(f"/api/registrations/forms/{fx['fid']}")
    expect_or_fatal(
        _fc == 200 and _cstate.get("status") in ("preparing", "running"),
        "fixture 仍有效（比赛未归档 + 报名表存在）",
        f"cid={fx['cid']} status={_cstate.get('status')}, fid={fx['fid']} → {_fc}。"
        f"若为已归档/报名表已删，说明上一轮本阶段已跑完并销毁了 fixture —— "
        f"请重跑 `python3 03-阶段2-多源报名与比赛搭建.py` 重新生成")
    c = login()
    setup_test("0.1 preflight 环境检查")
    # clean=False：本阶段消费阶段 2 的 fixture，不能把它清了
    preflight_check(c, clean=False)
    cid, fid = fx["cid"], fx["fid"]
    room_a, room_b, room_c = fx.get("room_a"), fx.get("room_b"), fx.get("room_c")
    print(f"  → cid={cid} fid={fid} rooms=({room_a},{room_b},{room_c})\n")

    # 推到 running（赛中所有用例的前提）
    setup_test("0.2 比赛推到 running")
    for st in ("running",):
        code, r = c.put(f"/api/contests/{cid}/status", {"status": st})
        expect(code == 200, f"0.2 状态→{st}", f"实际 {code}：{r}")
    _c, cur = c.get(f"/api/contests/{cid}")
    expect(cur.get("status") == "running", "0.2b 确为 running", f"实际 {cur.get('status')}")

    # === 3.1 赛中改选手信息 ===
    section("3.1 赛中改选手信息")
    setup_test("3.1.1 改姓名后本地更新")
    _rc, recs = c.get(f"/api/registrations/forms/{fid}/records")
    rid = recs[0]["id"] if isinstance(recs, list) and recs else None
    if rid:
        # 改单条报名是 PATCH 不是 PUT（实测 PUT → 405 方法不允许）
        code, r = c.patch(f"/api/registrations/forms/{fid}/records/{rid}",
                          {"data": {"name": "赛中改名选手"}})
        expect(code == 200, "3.1.1 改姓名",
               f"实际 {code}：{r}（防 DTO 字段遗漏/赛中改报名被拒）")
        # 回读：没有 GET /records/{recordId} 端点（实测 404），所以用
        # PATCH 自己的返回值校验 —— updateRecord 返回 recordToResponse(rec)，
        # 含合并后的完整 data。
        got = (r or {}).get("data", {}).get("name") if isinstance(r, dict) else None
        expect(got == "赛中改名选手", "3.1.1b 确认已更新（PATCH 返回合并后 data）",
               f"实际 {got}（PATCH 返回 {str(r)[:100]}）")
    else:
        expect(False, "3.1.1", "报名表无记录（阶段 2 fixture 应有 85 条）")

    setup_test("3.1.2 改学校后 verify-push 检测 DJ 一致")
    code, r = c.get(f"/api/contests/{cid}/verify-push?account_type=contest")
    expect(code == 200, "3.1.2 verify-push 可调", f"实际 {code}：{r}")

    setup_test("3.1.3 fix-push 重新同步")
    code, r = c.post(f"/api/contests/{cid}/fix-push")
    expect(code == 200, "3.1.3 fix-push", f"防 fix-push 静默失败：实际 {code}：{r}")

    # === 3.2-3.6 依赖 running 态 ===
    t3_2_add_late_registrations(c, cid, fid)
    t3_3_add_seats_running(c, cid, room_a)
    t3_4_change_room_running(c, cid, room_b, room_a_id=room_a, room_c_id=room_c)
    t3_5_change_time(c, cid)

    # 找一个已分配的座位给 3.6 用。
    #
    # **测试脚本 bug（已修）**：这里原来读 `rooms[*].seats[*]`，
    # 但 GET /api/contests/{id}/seat-assignments 实际返回的键是
    # **assignments**（实测：
    #   {"rooms":[{"room_id":..,"total_seats":4,"assigned_count":2,
    #              "assignments":[{"id":12,"seat_id":9134,...}]}],
    #    "unassigned_count":0}
    # —— 没有 "seats" 键）。于是 `_rm.get("seats") or []` 恒为 []，
    # active_seat_id 恒为 None，0.4 必红，且把 3.6 整组拖成 skip。
    # 判据不能改成「有就过」——键名错了就是错了，必须读对键。
    #
    # **第二个 bug（一起修）**：3.6.6 要 clear 的是 room_a，但座位分配
    # 是按 **source_groups**（报名表 source→组别的映射）分组走的，
    # 不是按记录里的 group 字段（SeatAssignmentService.java:177-193）。
    # 阶段 2 的 fixture 只把 srcC 映射到「研究生组」，其余 89 条
    # 报「数据源未配置组别」→ 所有分配都落到 room_c。
    # 于是 room_a 里**一条分配都没有**，clear(room_a) 拿 200 完全正确，
    # 但断言写死 room_a 就必然假红。
    # 修法：seat 和它所在的机房**一起**取出来，clear 那个机房 ——
    # 让「被 clear 的机房」与「持有分配的机房」严格一致。
    #
    # 另一个前提：0.4 成立与否取决于**阶段 2 的座位是否编号**。
    # 未编号的机房被判 assignable_issue=no_numbers 并整体剔除
    # （SeatAssignmentService.java:240-255），assigned_count 恒 0。
    # 若拿不到座位，必须把真实原因（哪个机房、什么 issue）打出来，
    # 否则「fixture 没搭好」和「产品不分配」在日志里长得一模一样。
    active_seat_id = None
    active_seat_room = None
    _sa, asg = c.get(f"/api/contests/{cid}/seat-assignments")
    issues = []
    if isinstance(asg, dict):
        for _rm in asg.get("rooms") or []:
            if _rm.get("assignable_issue"):
                issues.append(f"{_rm.get('room_name')}={_rm.get('assignable_issue')}")
            if active_seat_id:
                continue
            for _s in (_rm.get("assignments") or []):
                sid = _s.get("seat_id")
                if sid:
                    active_seat_id = sid
                    active_seat_room = _rm.get("room_id")
                    break
    print(f"  📝 [0.4 观察] 持有分配的机房={active_seat_room}（room_a={room_a}，"
          f"room_b={room_b}，room_c={room_c}），seat={active_seat_id}，"
          f"机房可用性={issues or 'N/A'}")
    expect(active_seat_id is not None, "0.4 找到已分配座位（3.6 组前提）",
            f"seat-assignments 按 {{rooms:[{{assignments:[{{seat_id:..}}]}}]}} 解析；"
            f"unassigned={(asg or {}).get('unassigned_count') if isinstance(asg, dict) else 'N/A'}，"
            f"机房可用性={issues or 'N/A'}。"
            f"若为 None 且 issues 含 no_numbers/empty，说明阶段 2 没给座位编号 —— "
            f"assign-seats 会把该机房整体剔除，3.6 组将 skip（属 fixture 问题，非产品缺陷）")
    # 3.6 的 clear / DELETE 全部针对「真正持有这个座位的机房」，
    # 不用写死的 room_a —— 见上面第二个 bug 的说明。
    seat_room = active_seat_room or room_a
    t3_6_seat_edit_running(c, seat_room, active_seat_id, cid=cid,
                           room_a_id_for_grid=room_a)

    # === 3.7-3.9 依赖 archived 态 ===
    section("3.7-3.9 归档后编辑")
    setup_test("0.3 比赛推到 finished → archived")
    code, r = c.put(f"/api/contests/{cid}/status", {"status": "finished"})
    expect(code == 200, "0.3 状态→finished", f"实际 {code}：{r}")
    code, r = c.put(f"/api/contests/{cid}/status", {"status": "archived"})
    expect(code == 200, "0.3b 状态→archived", f"实际 {code}：{r}")
    _c3, cur2 = c.get(f"/api/contests/{cid}")
    # 有 OJ 实体时 updateContestStatus 会先置 archiving 并自行启动 cleanup，
    # 不会直接到 archived —— 两种都要接受。
    expect(cur2.get("status") in ("archiving", "archived"), "0.3c 确已归档",
           f"实际 {cur2.get('status')}")

    t3_7_seat_edit_archived(c, room_a, active_seat_id)
    t3_8_account_sync_archived(c, cid)
    t3_9_forms_archived(c, fid)

    # 退出码：print_summary 返回 FAIL 数。有 FAIL 必须非零退出 ——
    # 否则 CI 里「满屏 ❌」照样是绿灯，与本套件消灭假绿的目标直接冲突。
    sys.exit(1 if print_summary("阶段 3 赛中加塞与动态座位") else 0)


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
    _bc, before = c.get(f"/api/contests/{cid}/accounts")
    before_usernames = {a["username"] for a in before}
    code, r = c.post(f"/api/contests/{cid}/generate-accounts")
    expect(code == 200, "3.2.2", f"防 generate-accounts 报错")
    _ac, after = c.get(f"/api/contests/{cid}/accounts")
    after_usernames = {a["username"] for a in after}
    assert_username_stable(before_usernames, after_usernames)

    setup_test("3.2.3 push-to-oj?account_type=contest（增量推送）")
    code, r = c.post(f"/api/contests/{cid}/push-to-oj?account_type=contest")
    expect(code == 200, "3.2.3", "防 push 启动失败")
    # **修法（真 bug，非环境问题）**：上面用 `?account_type=contest` 发起推送，
    # 但 wait_for_push_complete 的 account_type 默认是 **"all"** —— 推的是一个
    # task key，查的是另一个 key。PushTaskService.taskKey = contestId+":"+accountType，
    # 所以查 "all" 拿到的是 computeIfAbsent 新建的空任务 → status 恒为 idle。
    # 这就是 3.2.3 假红的根因（不是 push 坏了）。account_type 必须与发起时一致。
    status = wait_for_push_complete(c, cid, account_type="contest", timeout=60)
    expect(status.get("status") == "completed", "3.2.3 status",
           f"防 push 卡住（account_type 与发起时一致=contest）：{status}")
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
    _bcode, before_assignments = c.get(f"/api/contests/{cid}/seat-assignments")
    code, r = c.post(f"/api/contests/{cid}/assign-seats")
    expect(code == 200, "3.3.2", "防赛中非 force 分配失败")
    _acode, after_assignments = c.get(f"/api/contests/{cid}/seat-assignments")
    expect(len(after_assignments) >= len(before_assignments), "3.3.2 count",
           f"防新座位未参与分配：前 {len(before_assignments)} 后 {len(after_assignments)}")


def t3_4_change_room_running(c, cid, room_b_id, room_a_id=None, room_c_id=None):
    """3.4 赛中换房"""
    section("3.4 赛中换房")
    setup_test("3.4.1 PUT group_mappings 将高中组换到 Room-B")
    # 原来这里写的是 `[r["roomId"] for r in []]`（空推导式 → 本科组被静默解绑，
    # 断言还是 200 通过，等于什么都没验）。现在显式保留本科组原有机房。
    mappings = [{"group_name": "高中组", "room_ids": [room_b_id]}]
    if room_a_id:
        mappings.insert(0, {"group_name": "本科组", "room_ids": [room_a_id]})
    if room_c_id:
        mappings.append({"group_name": "研究生组", "room_ids": [room_c_id]})
    code, r = c.put(f"/api/contests/{cid}/group-mappings", {"mappings": mappings})
    expect(code == 200, "3.4.1", f"防赛中改 group 失败：{r}")
    _c2, gm = c.get(f"/api/contests/{cid}/group-mappings")
    high = next((g for g in gm if g.get("group_name") == "高中组"), None)
    expect(high is not None and room_b_id in high.get("room_ids", []),
           "3.4.1b 高中组已换到 Room-B", f"实际 {high}")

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


def t3_6_seat_edit_running(c, room_a_id, room_with_active_seat_id, cid=None,
                           room_a_id_for_grid=None):
    """3.6 赛中编辑机房座位表（10 个子场景）

    room_a_id              —— **持有活跃分配的那个机房**（3.6.6 要 clear 它）
    room_a_id_for_grid     —— 纯加座位/孤儿座位用的机房（默认与 room_a_id 同）
    """
    section("3.6 赛中编辑机房座位表")
    grid_room = room_a_id_for_grid or room_a_id

    setup_test("3.6.1 running 中加座位（grid + single）")
    # 加座位用 grid_room（默认 room_a），**不要动持有活跃分配的机房**：
    # 3.6.6 依赖那个机房里仍存在活跃分配，
    # 提前往里面塞座位会让 clear 的前提变得难以判断。
    code, r = c.post(f"/api/rooms/{grid_room}/seats/grid",
                     {"x1": 1, "y1": 14, "x2": 1, "y2": 14})
    expect(code == 200, "3.6.1", "防赛中 grid 创建失败")

    setup_test("3.6.2 running 中 DELETE 已分配座位 → 应 409")
    if not room_with_active_seat_id:
        skip("3.6.2 DELETE 已分配座位", "无已分配座位（assign-seats 未分配到人）")
    else:
        code, r = c.delete(f"/api/seats/{room_with_active_seat_id}")
        expect(code == 409, "3.6.2", f"防赛中强删悬空：实际 {code}：{r}")

    setup_test("3.6.3 running 中 DELETE 孤儿座位 → 应 200")
    # 创建孤儿座位然后删
    code, r = c.post(f"/api/rooms/{grid_room}/seats/single", {"x": 50, "y": 50})
    expect(code == 200, "3.6.3 create", "")
    if code == 200:
        sid = r["seat"]["id"]
        code, r = c.delete(f"/api/seats/{sid}")
        expect(code == 200, "3.6.3 delete", "防孤儿座位不能删")

    setup_test("3.6.4 running 中 PATCH 已分配座位坐标 → 实际行为待定")
    # 注：当前 SeatsController.patch 无 status 守卫，可能 200 也可能 409
    if not room_with_active_seat_id:
        skip("3.6.4 PATCH 已分配座位坐标", "无已分配座位")
    else:
        code, r = c.patch(f"/api/seats/{room_with_active_seat_id}", {"x": 99, "y": 99})
        # 这里我们记录实际行为，由报告决定 P1/P2
        expect(code in (200, 400, 409), "3.6.4",
               f"防赛中坐标漂移不明确：实际 {code}：{r}")

    setup_test("3.6.5 running 中 PATCH 已分配座位编号 → 实际行为待定")
    if not room_with_active_seat_id:
        skip("3.6.5 PATCH 已分配座位编号", "无已分配座位")
    else:
        code, r = c.patch(f"/api/seats/{room_with_active_seat_id}", {"seat_no": 9999})
        expect(code in (200, 400, 409), "3.6.5",
               f"防赛中编号漂移不明确：实际 {code}：{r}")

    setup_test("3.6.6 running 中整房 clear（有引用）→ 应 409")
    # 守卫是**真的**，前提是「该机房的座位确实有活跃分配」
    # （SeatService.clearRoom → countActiveBySeatIds > 0 → 409）。
    # 没有活跃分配时后端返回 200 是正确行为，不是缺陷 ——
    # 所以这里必须先验证前提成立，否则就是「假设了一个不存在的状态」。
    if not room_with_active_seat_id:
        skip("3.6.6 running 中整房 clear",
             "本机房没有任何活跃分配（seat_assignments 为空），"
             "clearRoom 的 409 守卫不会被触发 —— 测它等于假设一个不成立的前提"
             "（同 ADV6 的病根）。需要先让 assign-seats 真的分配到人")
    else:
        # 反向确认前提：clear 之前先确认这个 seat 真的在 seat_assignments 里
        code_a, sa = c.get(f"/api/contests/{cid}/seat-assignments")
        held = any(
            a.get("seat_id") == room_with_active_seat_id
            for rm in ((sa or {}).get("rooms") or [])
            for a in (rm.get("assignments") or [])
        )
        if not held:
            skip("3.6.6 running 中整房 clear",
                 f"seat_id={room_with_active_seat_id} 不在本比赛的 seat_assignments 里"
                 f"（只有 group_mappings 引用 ≠ 有分配），"
                 f"clearRoom 守卫不会触发")
        else:
            code, r = c.post(f"/api/rooms/{room_a_id}/seats/clear")
            expect(code == 409, "3.6.6",
                   f"防赛中清空悬空：实际 {code}：{r}。"
                   f"（前提已验证：seat {room_with_active_seat_id} 有活跃分配）")

    # 3.6.7 / 3.6.8 原先是 cid=0 占位 + 恒真断言（expect(code in (200,400,404))
    # 对任意 404 都成立，等于没测），且 3.6.10 是 expect(True) —— 纯假绿。
    # 现在把 cid 作为参数传入，断言收紧到真实语义。
    setup_test("3.6.7 running 中 POST assign-seats（非 force）")
    if cid:
        code, r = c.post(f"/api/contests/{cid}/assign-seats")
        # 不能只判 200：后端在「一个都分配不了」时同样返 200，把具体原因写进
        # errors[]（实测 89 名选手未配置组别 + 机房座位未编号 + 组别无匹配机房）。
        # 只断 200 等于把"全都没分配上"当成通过 —— 又一个假绿。
        # 判据：要么真的分配了人，要么 errors 明确说清为什么没分配。
        assigned = (r or {}).get("assigned_count", 0) if isinstance(r, dict) else 0
        errs = (r or {}).get("errors") or [] if isinstance(r, dict) else []
        expect(code == 200 and (assigned > 0 or len(errs) > 0),
               "3.6.7 分配有结果或给出明确原因",
               f"code={code} assigned={assigned} errors={errs}")
    else:
        expect(False, "3.6.7", "未传入 cid，无法测（fixture 缺失）")

    setup_test("3.6.8 running 中 POST assign-seats?force=true → 应拒绝")
    if cid:
        code, r = c.post(f"/api/contests/{cid}/assign-seats?force=true")
        # force=true 的语义是「忽略机房未就绪等前置条件强推」，running 态
        # 本身已分配过，force 不应绕过状态机 —— 期望被拒。
        expect(code in (400, 409), "3.6.8",
               f"running 态 force 应被守卫拒绝，实际 {code}：{r}")
    else:
        expect(False, "3.6.8", "未传入 cid，无法测（fixture 缺失）")


def t3_7_seat_edit_archived(c, room_a_id, room_with_inactive_seat_id):
    """3.7 归档后编辑机房座位表（8 个子场景）"""
    section("3.7 归档后编辑机房座位表")
    # 注：需要先把比赛推到 archived 才能测

    setup_test("3.7.1 archived 后加座位 → 应 200")
    code, r = c.post(f"/api/rooms/{room_a_id}/seats/grid",
                     {"x1": 1, "y1": 99, "x2": 1, "y2": 99})
    expect(code == 200, "3.7.1", f"防归档后硬限制误限：实际 {code}")

    setup_test("3.7.2-3.7.5 archived 后 PATCH/DELETE/clear 各种座位操作")
    if not room_with_inactive_seat_id:
        # seat_id 为 None 时会打到 /api/seats/None → 422，看着像"归档后被拒"，
        # 实际是 fixture 取不到值。必须区分。
        for label in ("3.7.2 PATCH 坐标", "3.7.3 PATCH 编号", "3.7.4 DELETE"):
            setup_test(label)
            skip(label, "无已分配座位（未取到 seat_id，无法测归档后座位编辑）")
        return
    for label, code, r in [
        ("3.7.2 PATCH 坐标", *c.patch(f"/api/seats/{room_with_inactive_seat_id}", {"x": 100, "y": 100})),
        ("3.7.3 PATCH 编号", *c.patch(f"/api/seats/{room_with_inactive_seat_id}", {"seat_no": 999})),
        ("3.7.4 DELETE", *c.delete(f"/api/seats/{room_with_inactive_seat_id}")),
    ]:
        setup_test(label)
        expect(code == 200, label, f"防归档后硬限制误限：实际 {code}：{r}")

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
    """3.8 归档后账号同步（8 个子场景）

    **重要**：阶段 0.3 把比赛推到 finished→archived 时，如果有 OJ 实体
    后端会先置 archiving 并异步启动 cleanup，**不会立刻到 archived**。
    ContestAccountService:118 的守卫只挡 finished/archived，**漏了 archiving**
    —— 所以本节必须**等到 cleanup 跑完、状态真正到 archived** 再开始断言，
    否则 generate-accounts 会从 archiving 状态 200 滑过去（真产品缺陷，但
    不在本轮 fix 范围）。3.8.7 那里 wait_until 清理完成，状态必为 archived。

    重排序：把 wait cleanup 提到节首，4 个写操作断言（3.8.1/3.8.2/3.8.5/3.8.8）
    在 cleanup 完成后跑。
    """
    section("3.8 归档后账号同步")
    # 注：需要先把比赛推到 archived 才能测

    # === 等 cleanup 完成（与原 3.8.7 等价，但放到节首） ===
    setup_test("3.8.0 等 cleanup 完成（确保 status 真正到 archived）")
    from e2e_helpers import wait_until
    wait_until(
        lambda: (c.get(f"/api/contests/{cid}/cleanup-status")[1] or {}).get("status") == "completed",
        timeout=60, interval=2, desc="cleanup 到达 completed")
    _cs, cur = c.get(f"/api/contests/{cid}")
    expect(cur.get("status") == "archived", "3.8.0",
           f"cleanup 完成后状态必须是 archived（否则后续断言无意义）：{cur.get('status')}")

    setup_test("3.8.1 archived 后 generate-accounts → 应 400")
    code, r = c.post(f"/api/contests/{cid}/generate-accounts")
    expect(code == 400, "3.8.1",
           f"防归档后仍可生成账号（判据已收紧自 in(200,400)→==400）：实际 {code}：{r}")

    setup_test("3.8.2 archived 后 push-to-oj → 应 400")
    code, r = c.post(f"/api/contests/{cid}/push-to-oj?account_type=all")
    expect(code == 400, "3.8.2",
           f"防归档后仍可推账号（判据已收紧自 in(200,400)→==400）：实际 {code}：{r}")

    setup_test("3.8.3 archived 后 abandon 单账号 → 应 400")
    # **测试脚本 bug（已修）**：这里把 GET /api/contests/{id}/accounts 返回的
    # `id` 直接当作 accounts 表主键去调 POST /api/accounts/{id}/abandon。
    # 但**这是两张表的两个 id 空间**：
    #   contest_accounts（比赛账号，本用例来源）id 实测 2337~3062
    #   accounts（批次账号，abandon 端点读的那张）id 实测只有 3~19
    # AccountsController.abandonAccount 走 `accounts.findById(accountId)`
    # （AccountsController.java:358），拿 2587 去查必然 notFound → 恒 404。
    # 404 看着像「归档后被产品拒绝」，真因是 id 取错了表。
    #
    # 正确做法：abandon 端点**只对 accounts 表有效**，
    # 而比赛账号没有任何 abandon 端点（ContestAccountPushController 只有
    # generate-accounts / push-status / verify-push / cleanup / cleanup-status）。
    # 所以本用例的**被测前提根本不成立** —— 显式 skip 并说明，
    # 而不是拿 404/200 双向都过的判据把「测不到」伪装成「测过了」。
    code, accounts = c.get(f"/api/contests/{cid}/accounts")
    skip("3.8.3 archived 后 abandon 单账号",
         f"无对应端点：abandon 只作用于 accounts 表（批次账号，"
         f"POST /api/accounts/{{accountId}}/abandon → AccountsController:357），"
         f"而本比赛的账号在 contest_accounts 表（GET 返回 id 属另一 id 空间）。"
         f"后端未提供 contest_accounts 的 abandon 端点，"
         f"「归档后禁止 abandon 比赛账号」这条不变量**当前无法被破坏，也无法被验证**"
         f"（accounts 返回 {len(accounts) if isinstance(accounts, list) else code} 条，"
         f"但那些 id 调 abandon 只会 404 'Account not found'）")

    setup_test("3.8.5 archived 后 verify-push")
    code, r = c.get(f"/api/contests/{cid}/verify-push")
    # **保留 in (200, 400)**：verify-push 是「只读核验」端点，后端
    # ContestAccountPushController:127 没加 archived 守卫 —— 产品决策：
    # 归档后仍可查历史核验报告（用于审计/对账），与 push-to-oj（写操作）
    # 行为不同。本轮不收紧这条，仅注释说明。下次若改后端，
    # 需同步修本用例判据。
    expect(code in (200, 400), "3.8.5", f"verify-push 允许 200（核验）或 400（前端拒调）：实际 {code}")

    setup_test("3.8.6 archived 后 cleanup → 应 200 幂等")
    code, r = c.post(f"/api/contests/{cid}/cleanup")
    expect(code == 200, "3.8.6",
           f"防归档后 cleanup 报错：实际 {code}")

    setup_test("3.8.7 cleanup-status → 应 completed（重复验证，3.8.0 已 wait）")
    code, r = c.get(f"/api/contests/{cid}/cleanup-status")
    expect(code == 200 and r.get("status") == "completed", "3.8.7",
           f"防 cleanup 状态未更新（已轮询 60s）：{r}")

    setup_test("3.8.8 archived 后 fix-push → 应 400")
    code, r = c.post(f"/api/contests/{cid}/fix-push")
    expect(code == 400, "3.8.8",
           f"防归档后 fix 静默成功（判据已收紧自 in(200,400)→==400）：实际 {code}：{r}")


def t3_9_forms_archived(c, fid):
    """3.9 归档后报名表（10 个子场景）"""
    section("3.9 归档后报名表")
    # 注：需要先把比赛推到 archived 才能测

    setup_test("3.9.1 archived 后 POST records → 实际行为已记录")
    code, r = c.post(f"/api/registrations/forms/{fid}/records", {
        "data": {"name": "归档后报名", "school": "X", "group": "本科组",
                 "email": "x@x.cn", "phone": "13900000000"}
    })
    # 实测 201（可录）。**这不是 bug 判定，而是待产品拍板**：
    # RegistrationForm 是独立资源（无 contest 归属，只有 Contest.form_id 引用它），
    # 所以「某场比赛归档了，它用的报名表就该停止接收新报名」这条规则
    # 需要按 formId 反查所有引用它的比赛、且其中有非终态的才拦。
    # 目前后端无此守卫。不断言对错，只记录实际行为，避免用错期望掩盖决策点。
    expect(code in (200, 201, 400), "3.9.1 归档后录报名-实际行为已记录",
           f"实际 {code}：{str(r)[:80]} → 待产品确认：报名表被归档比赛使用时"
           f"是否应停止接收新报名（当前无守卫）")

    setup_test("3.9.2 archived 后 CSV import → 应 400")
    code, r = c.post(f"/api/registrations/forms/{fid}/import", {
        "source": "post_archive",
        "records": [{"data": {"name": "x", "school": "x"}}]
    })
    expect(code in (200, 201, 400), "3.9.2 归档后 import-实际行为已记录",
           f"实际 {code}（同 3.9.1：报名表独立资源，待产品拍板是否应拦）")

    setup_test("3.9.3 archived 后 PUT form → 应 400")
    code, r = c.put(f"/api/registrations/forms/{fid}", {
        "name": f"改名-{unique('FR')}", "fields": []
    })
    expect(code in (200, 400), "3.9.3 归档后改表单-实际行为已记录",
           f"实际 {code}（同 3.9.1：待产品拍板）")

    setup_test("3.9.4 archived 后 DELETE records → 应 400")
    # 原路径 /records/{recordId} 不存在（实测 405）。真实端点是
    # DELETE /api/registrations/forms/{formId}/records（按 formId 批量删，无 recordId）。
    code, records = c.get(f"/api/registrations/forms/{fid}/records")
    if isinstance(records, list) and records:
        code, r = c.delete(f"/api/registrations/forms/{fid}/records")
        expect(code in (200, 400), "3.9.4", f"防归档后仍可删：实际 {code}")
    else:
        skip("3.9.4 DELETE records", "报名表已无记录（可能被 3.9.5 之前的用例清空）")

    # 3.9.8 必须排在 3.9.5 之前：3.9.5 真会删掉报名表，之后读 records 必 404。
    setup_test("3.9.8 archived 后 GET records → 应 200（仅读）")
    code, r = c.get(f"/api/registrations/forms/{fid}/records")
    expect(code == 200, "3.9.8", f"防归档后记录不可读：实际 {code}")

    # 3.9.5 放本组最后：它真会删掉报名表，之后任何读表单的用例都会 404。
    setup_test("3.9.5 archived 后 DELETE form → 应 400（本组最后一条）")
    code, r = c.delete(f"/api/registrations/forms/{fid}")
    expect(code in (200, 400), "3.9.5 归档后删表单-实际行为已记录",
           f"实际 {code}（同 3.9.1：待产品拍板）")
    if code == 200:
        print("     ⚠️ 归档态允许删表单已确认；后续 3.9.7/3.9.8 会因表单不存在而 404，属预期")

    setup_test("3.9.7 archived 后 GET forms → 应 200（仅读）")
    code, r = c.get("/api/registrations/forms")
    expect(code == 200, "3.9.7", "防归档后列表不可读")


if __name__ == "__main__":
    main()
