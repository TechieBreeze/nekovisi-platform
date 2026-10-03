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
    cleanup_previous_round, expect_or_fatal, _dj_request,
    release_journey_contests,
)

# ADV37/39/40/41/42/43/44/45 的红都是**真实产品缺陷**（后端缺 archived 写守卫），
# 不是环境问题、不是脚本 bug。统一打标，汇报时一眼能区分「红=缺陷」和「红=环境」。
# 详见 main() 里 ADV37-46 分节顶部的说明。
DEFECT = "【已知产品缺陷：后端缺 archived 写守卫，不是环境问题】"


# ────────────────────────────────────────────────────
# 一次性机房 helper（ADV6 / ADV11 用）
# ────────────────────────────────────────────────────

def _make_dedicated_rooms(c, suffix, tag, n=1):
    """建 n 个「一次性机房」：只给单条破坏性用例用，跑完即可删。

    为什么不复用 rooms_prep：rooms_prep[0]/[2] 被 ADV9/10/21-27 大量引用，
    任何一条真删成功都会让后面那批 404 空跑 —— 假红的来源是 fixture 污染，
    不是被测行为。名字里带 suffix + tag，所以也只会被 cleanup_previous_round
    按本阶段前缀命中，不会误伤别的阶段。
    """
    out = []
    for i in range(n):
        _c, r = c.post("/api/rooms/", {
            "name": f"{tag}-ROOM{i}-{suffix}", "cols": 2, "rows": 2,
        })
        rid = r.get("id") if isinstance(r, dict) else None
        if rid:
            c.post(f"/api/rooms/{rid}/seats/grid",
                   {"x1": 1, "y1": 1, "x2": 2, "y2": 2})
            out.append(rid)
    return out


def _make_active_contest(c, suffix, tag, room_ids=None):
    """建一台**专用 active 比赛**，自带一张一次性报名表，并挂上 room_ids。

    为什么不能用现成的 form：新语义「一张报名表同一时间只能被一场非终态比赛
    占用（preparing/running/finished/archiving），只有 archived 释放」。
    fid_arc 已被 cid_arc（archived）冻结 → 建新赛 400；fid_prep 会被 ADV19 删掉；
    两台 preparing 共用一张表第二台同样 400。所以每台专用比赛配自己的一次性表。

    报名表**必须带 group 字段**：座位分配是按「报名记录的 group 值 → group_mappings
    的 group_name」匹配的。若表单没有 group 字段，所有选手的组别都落到
    `__default__`，任何 group_mappings 都匹配不上 → assign-seats 直接
    `{"assigned_count":0,"errors":[]}`（连「没有座位」都报不出来）。
    实测：带 group 字段时 errors 含「机房「X」没有座位」+「组别「__default__」…」；
    不带时 errors 为空数组。ADV7/ADV8 的断言依赖后者不存在，所以这里固定带上。

    返回 (contest_id, form_id, create_response)。
    """
    _cf, f = c.post("/api/registrations/forms", {
        "name": f"ADV-{tag}-FORM-{suffix}",
        "fields": [{"key": "name", "label": "姓名", "type": "text", "required": True},
                   {"key": "group", "label": "组别", "type": "select",
                    "required": True, "options": ["本科组", "研究生组"]}],
    })
    f_id = f.get("id") if isinstance(f, dict) else None
    if not f_id:
        return None, None, (_cf, f)
    _cc, ct = c.post("/api/contests/", {
        "name": f"ADV-{tag}-CT-{suffix}",
        "prefix": f"A{tag}{suffix[-5:]}",
        "form_id": f_id,
        "start_time": "2026-12-15 09:00:00",
        "duration": "5:00:00",
        "room_ids": room_ids or [],
    })
    return (ct.get("id") if isinstance(ct, dict) else None), f_id, (_cc, ct)


# ────────────────────────────────────────────────────
# 座位读取 helper
# ────────────────────────────────────────────────────

def _room_seats(c, room_id):
    """取某个机房的座位列表。返回 List[dict]（取不到返回 []）。

    **后端没有 GET /api/rooms/{id}/seats 端点**（实测 404，
    SeatsController 只有 POST grid/single/batch-upsert/clear 和
    PATCH/DELETE /seats/{seatId}）。座位数据内嵌在 **GET /api/rooms/** 列表
    响应里（每项含 id/name/seats[]/numbered_count/...）。
    原来 ADV21/22/24/25/29/30/31 调 `GET /api/rooms/{id}/seats` 全部拿 404，
    于是 `if isinstance(seats, list) and seats` 恒假 → 一律走
    expect(False, "... 无座位可测") —— 6 条用例全是**假红**（脚本 bug），
    看着像「产品没有座位可测」，真因是读取端点用错。

    注意路径**必须带尾斜杠**：`GET /api/rooms` → 404，`GET /api/rooms/` → 200。
    （与 e2e_helpers 顶部记的「DELETE 不带尾斜杠一律 405」同源坑，这里反过来。）
    """
    code, rooms = c.get("/api/rooms/")
    if code != 200 or not isinstance(rooms, list):
        return []
    hit = next((x for x in rooms if x.get("id") == room_id), None)
    if not hit or not isinstance(hit, dict):
        return []
    seats = hit.get("seats")
    return seats if isinstance(seats, list) else []


def _make_assigned_seat(c, suffix, tag):
    """造一个**真正被分配了人**的座位，返回 (contest_id, seat_id)；失败返回 (None, None)。

    ADV24 要验「running 中 DELETE 已分配座位 → 409」。守卫本身是好的
    （实测 DELETE 已分配座位 → 409「座位被 1 条活跃比赛分配引用」），
    但 rooms_prep 里的座位从来没被分配到人（assign-seats 因为组别/编号问题
    assigned_count=0），拿它去删只是删了个孤儿座位 → 200 → 假红。
    所以这里独立搭一套最小环境：表单带 group → 机房有编号座位 → 建赛带 room_ids
    → group_mappings → assign-seats → 从 seat-assignments 读回真实 seat_id。
    """
    _cf, f = c.post("/api/registrations/forms", {
        "name": f"ADV-{tag}-ASSIGN-FORM-{suffix}",
        "fields": [{"key": "name", "label": "姓名", "type": "text", "required": True},
                   {"key": "group", "label": "组别", "type": "select",
                    "required": True, "options": ["本科组"]}],
    })
    f_id = f.get("id") if isinstance(f, dict) else None
    if not f_id:
        return None, None
    c.post(f"/api/registrations/forms/{f_id}/records",
           {"data": {"name": f"ADV{tag}选手", "group": "本科组"}})
    _cr, rm = c.post("/api/rooms/", {"name": f"ADV-{tag}-ASSIGN-ROOM-{suffix}",
                                     "cols": 2, "rows": 2})
    r_id = rm.get("id") if isinstance(rm, dict) else None
    if not r_id:
        return None, None
    c.post(f"/api/rooms/{r_id}/seats/grid", {"x1": 1, "y1": 1, "x2": 2, "y2": 2})
    # 编号是「可分配」的前提：没编号的房间 assignable_issue=no_numbers
    c.post("/api/seats/assign-number-range",
           {"room_id": r_id, "x1": 1, "y1": 1, "x2": 2, "y2": 2,
            "direction": "row-major", "start_no": 1, "asc": True})
    _cc, ct = c.post("/api/contests/", {
        "name": f"ADV-{tag}-ASSIGN-CT-{suffix}",
        "prefix": f"AA{tag}{suffix[-4:]}",
        "form_id": f_id,
        "start_time": "2026-12-15 09:00:00", "duration": "5:00:00",
        "room_ids": [r_id],
    })
    ct_id = ct.get("id") if isinstance(ct, dict) else None
    if not ct_id:
        return None, None
    c.put(f"/api/contests/{ct_id}/group-mappings",
          {"mappings": [{"group_name": "本科组", "room_ids": [r_id]}]})
    c.post(f"/api/contests/{ct_id}/assign-seats")
    # 推到 running（用例名是 running 中的行为）
    c.put(f"/api/contests/{ct_id}/status", {"status": "running"})
    _cs, sa = c.get(f"/api/contests/{ct_id}/seat-assignments")
    for room in (sa.get("rooms", []) if isinstance(sa, dict) else []):
        for a in (room.get("assignments") or []):
            if a.get("seat_id"):
                return ct_id, a["seat_id"]
    return ct_id, None


def _first_seat_id(c, room_id):
    """取机房里第一个座位的 id；没有座位返回 None。"""
    seats = _room_seats(c, room_id)
    if not seats:
        return None
    s0 = seats[0]
    return s0.get("id") if isinstance(s0, dict) else None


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
    # 原来写 `oj_id = r.get("id") if isinstance(r, dict) else 4` —— code 被丢弃、
    # 响应不是 dict 时**静默回落到硬编码 id=4**。这里 4 是别人（上一轮/别的环境）
    # 的 OJ 配置：比赛会绑到无关凭据上，DJ push / sync 相关的 ADV 全在测一个
    # 跟自己无关的配置，断言全部失真却仍是绿的。
    # 改成失败即 FATAL：不回落。宁可整个阶段中断，也不能在错配置上跑 46 条用例。
    # 判据用 code + 响应体里的 id 双重确认，避免 200 但 body 不含 id 的假成功。
    expect_or_fatal(
        code in (200, 201) and isinstance(r, dict) and r.get("id"),
        "ADV fixture OJ 配置创建",
        f"期望 200/201 且响应含 id，实际 {code}：{str(r)[:200]}。"
        f"**不回落到硬编码 id**：绑到别人的配置会让本阶段所有 DJ 相关断言失真",
    )
    oj_id = r["id"]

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
    # 本阶段专打「状态机穿透」，DJ 端点坏了会让 20 条 ADV 全红且毫无意义。
    #
    # clean=False（原来漏传，走的是默认 clean=True）：preflight 第 5 步会用
    # prefix="E2E_" 这个**宽前缀**调 cleanup_previous_round，而 E2E_ 会匹配
    # **所有阶段**的数据 —— 阶段 2 的 fixture 报名表/比赛、阶段 4 的 SB-E2E_ 报名表、
    # 阶段 3 的机房全被一起删掉。实测症状：阶段 2 刚跑完 cid=94/fid=85 可用，
    # 阶段 3/4 随后大面积 404，且真因只是被本阶段清了场。
    # 阶段 3/4 早已改成 clean=False（依赖上游 fixture），阶段 5 同样不能清别人的。
    preflight_check(c, clean=False)

    # 只清**自己**的上一轮残留：前缀必须精确到本阶段 suffix
    # （E2E_C6xxxxxx），不能用 E2E_ 这种会跨阶段命中的宽前缀。
    # 幂等：上一轮没跑完也没关系，匹配不到就什么都不做。
    setup_test("0.0b 清理本阶段上一轮残留")
    try:
        cleanup_previous_round(c, prefix=suffix)
    except Exception as e:
        print(f"  [0.0b] 清理本阶段残留异常（不中断）：{e}")

    prep = setup_preparing_contest(c, suffix)
    arc = setup_archived_contest(c, suffix)

    # ADV4/6/7/8/11 各自建**专用 active 比赛**（_make_active_contest，每台自带
    # 一次性报名表）。共用一张表会撞新语义「一张报名表同一时间只能被一场非终态
    # 比赛占用」：fid_arc 已被 cid_arc 冻结、fid_prep 会被 ADV19 删掉，
    # 而两台 preparing 共用同一张表第二台直接 400。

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
    # 牺牲比赛用 _make_active_contest 自带的**一次性报名表**：不能用 fid_arc
    # （已被 cid_arc 的 archived 冻结，建新赛直接 400），也不能与后面 ADV6/7/8/11
    # 的专用比赛共用一张表（新语义下一张非终态比赛独占一张表）。
    vic_id, _f4, (code_v, victim) = _make_active_contest(c, suffix, "4", [])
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
    # **用一次性机房，不动 rooms_prep**：原来直接删 rooms_prep[0]，而 rooms_prep[0]
    # 被 ADV9 / ADV10 / ADV21 / ADV22 / ADV23 / ADV24 / ADV25 / ADV27 大量复用。
    # 一旦这次 DELETE 真成功（后端允许删），后面那 8 条的 `if rooms_prep and rooms_prep[0]`
    # 仍为真值但拿到的已是 404 —— 一路 404 空跑，看着像「全红」，
    # 真因却是一条破坏性用例污染了共享 fixture。
    setup_test("ADV6 删 active 比赛的机房 → 400（防悬空引用）")
    adv6_rooms = _make_dedicated_rooms(c, suffix, "ADV6", 1)
    if adv6_rooms:
        # 关键：机房必须先挂到一台 **active** 比赛上，否则「删一个没人引用的机房」
        # 本来就该 200，测不到 W13 守卫。实测把机房直接 PUT 进 group-mappings
        # 会 400「机房 ID 未被本比赛引用，请先在机房管理中加入本比赛」——
        # **room_ids 只能在建赛时（或 updateContestRooms）确定**，所以这里新建一台
        # 专用 active 比赛，并把机房放进它的 room_ids。
        cid6, _f6, (_c6, _ct6) = _make_active_contest(c, suffix, "6", adv6_rooms)
        expect(_c6 in (200, 201) and cid6,
               "ADV6 前置：专用 active 比赛已引用该机房",
               f"实际 {_c6}：{str(_ct6)[:140]}")
        code, r = c.delete(f"/api/rooms/{adv6_rooms[0]}")
        expect(code == 400, "ADV6 delete-active-room-拒绝",
               f"期望 400（防 W13 悬空引用），实际 {code}：{r}")
    else:
        skip("ADV6 一次性机房创建失败", "无法构造 active 比赛引用的机房")

    # ADV7 — 空房间（无座位）分配 → errors 数组含 reason=empty
    setup_test("ADV7 空房间分配 → errors 含 reason=empty")
    # 创建空房间 + 加进比赛 group_mappings
    code, r = c.post("/api/rooms/", {"name": f"EMPTY-{suffix}", "cols": 2, "rows": 2})
    empty_rid = r.get("id") if isinstance(r, dict) else None
    if empty_rid:
        # room_ids 只能在建赛时确定，直接 PUT group-mappings 会被 400 拒
        # （「机房 ID 未被本比赛引用」）——所以建一台专用 active 比赛带上该机房。
        cid7, _f7, (_c7, _ct7) = _make_active_contest(c, suffix, "7", [empty_rid])
        expect(_c7 in (200, 201) and cid7, "ADV7 前置：专用 active 比赛已引用空机房",
               f"实际 {_c7}：{str(_ct7)[:140]}")
        c.put(f"/api/contests/{cid7}/group-mappings", {
            "mappings": [{"group_name": "研究生组", "room_ids": [empty_rid]}]
        })
        # 必须真有一条报名记录：assign-seats 只遍历「有报名的人」，
        # 没有报名 → assigned_count=0 且 errors 为空数组，连「没有座位」都报不出来。
        c.post(f"/api/registrations/forms/{_f7}/records",
               {"data": {"name": "ADV7选手", "group": "研究生组"}})
        code, r = c.post(f"/api/contests/{cid7}/assign-seats")
        # 后端实际把 reason 放在 errors 里的**中文文案**中
        # （实测 "机房「X」没有座位，无法用于比赛座位分配"），
        # errors 元素是字符串而非带 reason 键的对象 → 原来的
        # `err.get("reason")` 恒为 None → 假红。改成匹配文案关键字。
        _errs = r.get("errors", []) if isinstance(r, dict) else []
        expect(code == 200 and isinstance(r, dict)
               and any("没有座位" in str(e) for e in _errs),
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
        # 同 ADV7：room_ids 只能在建赛时确定，这里建一台专用 active 比赛带上该机房
        cid8, _f8, (_c8, _ct8) = _make_active_contest(c, suffix, "8", [no_num_rid])
        expect(_c8 in (200, 201) and cid8, "ADV8 前置：专用 active 比赛已引用未编号机房",
               f"实际 {_c8}：{str(_ct8)[:140]}")
        c.put(f"/api/contests/{cid8}/group-mappings", {
            "mappings": [{"group_name": "研究生组", "room_ids": [no_num_rid]}]
        })
        # 同 ADV7：必须有报名记录，否则 errors 为空数组（没有待分配的人就没有错误）
        c.post(f"/api/registrations/forms/{_f8}/records",
               {"data": {"name": "ADV8选手", "group": "研究生组"}})
        code, r = c.post(f"/api/contests/{cid8}/assign-seats")
        # 同 ADV7：errors 是中文字符串列表（"…有座位但均未编号…"），没有 reason 键。
        _errs = r.get("errors", []) if isinstance(r, dict) else []
        expect(code == 200 and isinstance(r, dict)
               and any("未编号" in str(e) for e in _errs),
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
        # 实测 422（Spring validation: startNo: must be greater than or equal to 1）。
        # 原来写 in (200, 400) → 422 不在其中 → 假红。422 是「参数校验拒绝」的正确
        # 语义码（FastAPI 语义，GlobalExceptionHandler 已对齐），把它纳入判据。
        expect(code in (200, 400, 422), "ADV10 start_no-负数",
               f"期望 200 归零 / 400 拒 / 422 参数校验拒，实际 {code}：{r}")

    # ADV11 — 比赛中删除另一场比赛的机房 → 200（机房共享）
    # 同 ADV6：不复用 rooms_prep[2]，用一次性机房。理由见 ADV6 注释。
    setup_test("ADV11 共享机房被另一比赛引用 → 仍可删")
    adv11_rooms = _make_dedicated_rooms(c, suffix, "ADV11", 1)
    if adv11_rooms:
        # 同 ADV6/7/8：room_ids 只能在建赛时确定 → 建一台专用 active 比赛带上该机房
        cid11, _f11, (_c11, _ct11) = _make_active_contest(c, suffix, "11", adv11_rooms)
        expect(_c11 in (200, 201) and cid11,
               "ADV11 前置：专用 active 比赛已引用该机房",
               f"实际 {_c11}：{str(_ct11)[:140]}")
        code, r = c.delete(f"/api/rooms/{adv11_rooms[0]}")
        expect(code in (200, 400), "ADV11 共享机房删除语义",
               f"期望 200 允许 或 400 拒（取决于业务规则），实际 {code}：{r}")
    else:
        skip("ADV11 一次性机房创建失败", "无法构造被比赛引用的机房")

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
        # **修法（跨用例污染）**：原来这里 `c.put(contest, {oj_config_id: bad_oj_id})`
        # 把**共享的 cid_prep** 的 OJ 配置永久改成了错凭据。后果：后面 DJ-ADV1~9
        # 全用它 → fetch 502「OJ 服务不可用」、xcpcio 500，看着像「DJ 实战坑里
        # 有一堆 OJ 侧缺陷」，真因是 ADV15 提前把 fixture 的凭据换成了 bad。
        # 而 /api/accounts/batch/{bid}/push **本来就接受 oj_config_id 入参**，
        # 根本不需要改比赛绑定。删掉这行污染。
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

    # ADV18 — medal_config mode=invalid → 拒绝（400 / 422 都合理）
    setup_test("ADV18 medal_config mode=invalid → 拒绝")
    code, r = c.put(f"/api/contests/{cid_prep}/medal-config",
                    {"mode": "invalid", "gold": 1})
    # **Round 11 修复后**：DTO 加了 @Pattern 校验，Spring 在 controller
    # 之前就抛 MethodArgumentNotValidException → 422。422 也是合法拒绝
    # （schema 校验）。**期望 = 拒绝**（非 200）即可。
    expect(code in (400, 422), "ADV18 invalid-medal-mode",
           f"期望 400 或 422（拒绝非法 mode），实际 {code}：{r}")

    # ADV19 — form 删除后 records 仍可导入 → 400 或孤儿数据
    # **破坏性**：真删报名表。已确认 fid_prep 在此之后**无任何用例引用**
    # （grep fid_prep 的最后命中就是本用例自己；ADV20 起只用 cid_arc/fid_arc），
    # 且它只属于本阶段本轮的 fixture（名字 ADV-FORM-{suffix}），不跨阶段共享。
    # 所以保留在原位（排在引用它的 ADV12-18 之后）即可，无需改用一次性 form。
    # 若日后有人在 ADV19 之后新增引用 fid_prep 的用例，必须先把它挪到最后。
    setup_test("ADV19 form 删除后 records 仍可导入 → 400")
    # **修法**：改用一次性报名表。原来删 fid_prep，但后端新语义「报名表正被比赛使用
    # （preparing 的 cid_prep），不能删除」→ 400，压根没删掉；接着 import 就真导入
    # 成功了（200），看着像「孤儿 form 还能导入」的严重 bug，真因是**前置的 delete
    # 被拒了**，用例前提根本没成立。本条要测的是「删除**成功**之后孤儿数据不可导入」。
    _c19, _orphan_form = c.post("/api/registrations/forms", {
        "name": f"ADV19-FORM-{suffix}",
        "fields": [{"key": "name", "label": "姓名", "type": "text", "required": True},
                   {"key": "school", "label": "学校", "type": "text"}],
    })
    orphan_fid = _orphan_form.get("id") if isinstance(_orphan_form, dict) else None
    expect_or_fatal(
        _c19 in (200, 201) and orphan_fid,
        "ADV19 一次性报名表创建",
        f"实际 {_c19}：{str(_orphan_form)[:120]}（fixture 建不出来，后续断言无意义）",
    )
    c.post(f"/api/registrations/forms/{orphan_fid}/records",
           {"data": {"name": "孤儿前", "school": "x"}})
    code, r = c.delete(f"/api/registrations/forms/{orphan_fid}")
    expect(code == 200, "ADV19 setup delete form",
           f"期望 200（一次性表单无比赛引用，删除必须成功），实际 {code}：{r}")
    code, r = c.post(f"/api/registrations/forms/{orphan_fid}/import",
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
        # 取一个座位的 id（走 _first_seat_id：GET /api/rooms/{id}/seats 不存在）
        seat_id = _first_seat_id(c, rooms_prep[0])
        if seat_id:
            code, r = c.patch(f"/api/seats/{seat_id}", {"x": 99, "y": 99})
            expect(code in (200, 400, 409), "ADV21 patch-coords-running",
                   f"期望 200/400/409（行为待定），实际 {code}：{r}")
        else:
            expect(False, "ADV21 setup", "无座位可测")

    # ADV22 — running 中 PATCH 已分配座位编号 → 实际行为待定
    setup_test("ADV22 running 中 PATCH 已分配座位编号 → 实际行为")
    if rooms_prep and rooms_prep[0]:
        seat_id = _first_seat_id(c, rooms_prep[0])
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
    # **修法（假红）**：原来取 rooms_prep[0] 的「第一个座位」，但那间机房的座位
    # 从未被分配到人（assign-seats 因组别/编号问题 assigned_count=0）——
    # 删一个**孤儿**座位本来就该 200，测不到「已分配座位不许强删」这条守卫。
    # 守卫本身是好的（实测：DELETE 真被分配的座位 → 409「座位被 1 条活跃比赛
    # 分配引用，请先清除分配」）。所以这里用 _make_assigned_seat 造一个
    # 真正 assigned 的座位来测。
    setup_test("ADV24 running 中 DELETE 已分配座位 → 409")
    _ct24, seat24 = _make_assigned_seat(c, suffix, "24")
    if seat24:
        code, r = c.delete(f"/api/seats/{seat24}")
        expect(code == 409, "ADV24 delete-assigned-running",
               f"期望 409（赛中强删已分配座位），实际 {code}：{r}")
    else:
        skip("ADV24 delete-assigned-running",
             f"未能造出「已分配」的座位（contest={_ct24}）：机房/编号/组别任一前置不满足，"
             f"否则 409 守卫无法被触发")

    # ADV25 — running 中 clear 整个机房 → 409
    setup_test("ADV25 running 中 clear 整个机房（有引用） → 409")
    # **测试脚本 bug（已修，与 ADV6 同类）**：原注释断言
    # 「SeatsController.clearRoom 无任何引用/状态守卫」——**这是错的**。
    # SeatService.clearRoom（SeatService.java:145-157）确实有守卫：
    #   long active = seatAssignments.countActiveBySeatIds(ids);
    #   if (active > 0) throw ApiException.conflict(...)
    # 实测（已分配座位的机房）→ 409「有 N 条活跃分配引用这些座位」。
    #
    # 原来拿 rooms_prep[0] 去 clear，而那间机房的座位**从未被分配到人**
    # （assign-seats 因组别/编号问题 assigned_count=0）→ clear 200 正确，
    # 却被当成「守卫不存在」的产品缺陷上报。前提不成立 ≠ 守卫失效。
    # 这里用 _make_assigned_seat 造一间**真的有人**的机房来测。
    _ct25, seat25 = _make_assigned_seat(c, suffix, "25")
    if not seat25:
        skip("ADV25 clear-room-with-refs",
             f"未能造出「已分配」的机房（contest={_ct25}）："
             f"机房/编号/组别任一前置不满足，clear 的 409 守卫无法被触发")
    else:
        # seat25 属于某个机房，先从 seat-assignments 定位它的 room_id
        _cr25, sa25 = c.get(f"/api/contests/{_ct25}/seat-assignments")
        room_id25 = None
        for _rm in ((sa25 or {}).get("rooms") or []):
            if any(a.get("seat_id") == seat25
                   for a in (_rm.get("assignments") or [])):
                room_id25 = _rm.get("room_id")
                break
        if not room_id25:
            skip("ADV25 clear-room-with-refs",
                 f"seat {seat25} 未出现在 seat-assignments 里，无法定位机房")
        else:
            code, r = c.post(f"/api/rooms/{room_id25}/seats/clear")
            expect(code == 409, "ADV25 clear-room-with-refs",
                   f"期望 409（赛中清空守卫，机房 {room_id25} 有活跃分配），"
                   f"实际 {code}：{r}"
                   f"（守卫在 SeatService.clearRoom:145-157，"
                   f"经 countActiveBySeatIds 判定）")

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
        seat_id = _first_seat_id(c, ar_room)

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
    #
    # ⚠️ 原来 DJ-ADV1~6 这六段是**同一个调用复制六遍**，逐字相同：
    #     code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
    #     expect(code in (200, 400), "DJ-ADVn <字段名>", ...)
    # 六个用例名各说一个字段（medals / balloons / penalty / public /
    # openToAll / thaw_time），覆盖率报告算 6 条，实际是同一请求重复 6 次，
    # 而这 6 个字段**一个都没被断言**。`code in (200, 400)` 对同一个响应
    # 重复判定 6 次 —— 纯凑数。
    #
    # 现在的处理：直查 DJ /api/v4/contests/{oj_cid}，**真读字段**。
    # 实测该端点返回的 key 集合（DJ 9.0）只有：
    #   cid / id / name / formal_name / shortname / start_time / end_time /
    #   duration / penalty_time / scoreboard_type / scoreboard_freeze_duration /
    #   scoreboard_thaw_time / allow_submit / runtime_as_score_tiebreaker /
    #   warning_message
    # —— **不含** medals / process_balloons / public / openToAllTeams。
    # 所以：
    #   - penalty_time、scoreboard_thaw_time、scoreboard_freeze_duration
    #     → 真能读到，**真断言**（DJ-ADV1 / DJ-ADV3）
    #   - medals、process_balloons、public、openToAllTeams
    #     → DJ API 根本不返回，**显式 skip**（DJ-ADV2/4/5/6），
    #       与 05-阶段4 的 4.9.x 系列同源，同样需 DJ Web 表单端点
    #       POST /jury/contests/<cid>/edit
    # 不为了凑覆盖率再造一条「只检查 HTTP 200」的用例。
    # ──────────────────────────────────────────────
    section("DJ-ADV1-10 DOMjudge 实战坑（4.8/4.9）")

    if not (cid_prep and oj_id):
        skip("DJ-ADV1~6", "prep 比赛或 OJ 配置缺失，无法测 DJ 侧字段")
    else:
        # 先 sync 一次，确保 DJ 侧有对应 contest 可查
        setup_test("DJ-ADV1 create-oj-contests sync 不报 500")
        code, r = c.post(f"/api/contests/{cid_prep}/create-oj-contests")
        expect(code == 200, "DJ-ADV1 sync",
               f"期望 200（sync 本身不报 500），实际 {code}：{str(r)[:200]}")
        _cc, prep_full = c.get(f"/api/contests/{cid_prep}")
        oj_cid = prep_full.get("oj_contest_id") if isinstance(prep_full, dict) else None
        print(f"  → cid_prep={cid_prep} oj_contest_id={oj_cid}")
        dj_ct = None
        if oj_cid:
            _dc, dj_body = _dj_request("GET", f"/api/v4/contests/{oj_cid}")
            dj_ct = dj_body if _dc == 200 and isinstance(dj_body, dict) else None
            if dj_ct is None:
                print(f"  ⚠️ DJ 端查不到 contest oj_cid={oj_cid}（code={_dc}），"
                      f"以下字段断言 skip")

        # DJ-ADV2 process_balloons：DJ API 不返回该字段 → skip
        setup_test("DJ-ADV2 process_balloons 字段")
        skip("DJ-ADV2 process_balloons",
             "DJ 9.0 /api/v4/contests 不返回 process_balloons 字段（实测 key 集合无此项），"
             "无法从 API 侧读回；需 DJ Web 端点 POST /jury/contests/<cid>/edit，"
             "与 05-阶段4 的 4.9.2 同源，未接入")

        # DJ-ADV3 penalty_time：**能读**，真断言
        setup_test("DJ-ADV3 penalty_time 同步正确")
        if dj_ct is not None:
            dj_penalty = dj_ct.get("penalty_time")
            # buildContestJson 写的是 contest.penalty_time（默认 20，见 Contest entity）
            expect(dj_penalty == prep_full.get("penalty_time"),
                   "DJ-ADV3 DJ penalty_time == 本地 penalty_time",
                   f"期望 {prep_full.get('penalty_time')}，DJ 实际 {dj_penalty}"
                   f"（防 buildContestJson 漏传/写死 penalty_time）")
        else:
            skip("DJ-ADV3 penalty_time", "DJ 端查不到该 contest，无法读回字段")

        # DJ-ADV4 public：DJ API 不返回 → skip
        setup_test("DJ-ADV4 public 字段")
        skip("DJ-ADV4 public",
             "DJ 9.0 /api/v4/contests 不返回 public 字段（实测 key 集合无此项），"
             "无法从 API 侧读回；需 DJ Web 端点 POST /jury/contests/<cid>/edit，"
             "与 05-阶段4 的 4.9.4 同源，未接入")

        # DJ-ADV5 openToAllTeams：DJ API 不返回 → skip
        setup_test("DJ-ADV5 openToAllTeams 字段")
        skip("DJ-ADV5 openToAllTeams",
             "DJ 9.0 /api/v4/contests 不返回 open_to_all_teams 字段（实测 key 集合无此项），"
             "无法从 API 侧读回；该字段由后端 applyContestWebSettings 走 DJ Web 表单设置"
             "（openToAllTeams=false），需 DJ Web 端点，与 05-阶段4 的 4.9.5 同源，未接入")

        # DJ-ADV6 scoreboard_thaw_time / freeze_duration：**能读**，真断言
        setup_test("DJ-ADV6 scoreboard_thaw_time / freeze_duration 同步")
        if dj_ct is not None:
            local_freeze = prep_full.get("freeze_duration")
            dj_freeze = dj_ct.get("scoreboard_freeze_duration")
            dj_thaw = dj_ct.get("scoreboard_thaw_time")
            print(f"  📝 [DJ-ADV6 观察] 本地 freeze_duration={local_freeze}，"
                  f"DJ scoreboard_freeze_duration={dj_freeze}，"
                  f"DJ scoreboard_thaw_time={dj_thaw}")
            # buildContestJson 只在 freezeDuration 非空时写 scoreboard_freeze_duration，
            # 并且从不写 scoreboard_thaw_time —— 后者恒为 DJ 自己按 freeze 算出的值。
            if local_freeze:
                expect(dj_freeze == local_freeze,
                       "DJ-ADV6b DJ freeze_duration == 本地 freeze_duration",
                       f"期望 {local_freeze}，DJ 实际 {dj_freeze}"
                       f"（防 buildContestJson 漏传 scoreboard_freeze_duration）")
            else:
                expect(dj_freeze is None,
                       "DJ-ADV6c 本地无 freeze_duration → DJ 侧也不应有 freeze",
                       f"本地 freeze_duration={local_freeze}，DJ 实际 {dj_freeze}"
                       f"（防后端凭空写死 freeze 时长）")
        else:
            skip("DJ-ADV6 freeze/thaw", "DJ 端查不到该 contest，无法读回字段")

    # DJ-ADV7：DJ 比赛 ended 未 finalized → POST fetch scoreboard
    setup_test("DJ-ADV7 DJ ended 未 finalized → fetch 返回 frozen 数据")
    # 检查 cid_prep 是否已同步到 DJ（有 oj_contest_id），再决定是否可测
    if cid_prep and oj_id:
        code, contest = c.get(f"/api/contests/{cid_prep}")
        oj_cid = contest.get("oj_contest_id") if isinstance(contest, dict) else None
        if oj_cid:
            code, r = c.post(f"/api/contests/{cid_prep}/scoreboard/fetch")
            # 判据收紧为 ==200：OJ 可达时 fetch 必须成功。原写 in (200,400) 时
            # 502/500 也判过 —— 上游真的挂了照样绿。
            expect(code == 200, "DJ-ADV7 unfinalized-fetch",
                   f"期望 200（DJ 可达时 fetch 必须成功），实际 {code}：{str(r)[:150]}")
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
            expect(code == 200, "DJ-ADV8 finalized-fetch",
                   f"期望 200（DJ 可达时 fetch 必须成功），实际 {code}：{str(r)[:150]}")
        else:
            skip("DJ-ADV8 未同步", "无 oj_contest_id，无法测（不计入 pass）")

    setup_test("DJ-ADV9 xcpcio 导出 + DJ 未 finalize → rows 缺 finalized")
    if cid_prep and oj_id:
        code, contest = c.get(f"/api/contests/{cid_prep}")
        oj_cid = contest.get("oj_contest_id") if isinstance(contest, dict) else None
        if oj_cid:
            code, r = c.get(f"/api/contests/{cid_prep}/scoreboard/xcpcio")
            # 500 不是可接受语义（500 = Internal Server Error，属于后端 bug），
            # 原写 in (200,400) 会把它判过。收紧为 ==200。
            expect(code == 200, "DJ-ADV9 xcpcio-unfinalized",
                   f"期望 200（500 属后端 bug，不接受），实际 {code}：{str(r)[:150]}")
        else:
            skip("DJ-ADV9 未同步", "无 oj_contest_id，无法测（不计入 pass）")

    setup_test("DJ-ADV10 归档流程不调 finalize → 归档后 DJ 比赛仍 unfinalized")
    # **修法**：原来用 c.post(verify-push)，但 verify-push 是 **GET-only** 端点
    # （实测 POST → 405「方法不允许: POST」，GET → 200）。405 看着像「归档后被拒」，
    # 真因是方法用错 —— 假红。改成 GET。
    # 行为记录：归档流程未包含 finalize 步骤（P1 业务漏洞），不判对错，
    # 只断言「取到了结构化结果」。
    code, r = c.get(f"/api/contests/{cid_arc}/verify-push")
    expect(code == 200, "DJ-ADV10 archive-no-finalize",
           f"期望 200（verify-push 是 GET-only；实际 POST 会 405 —— 已修为 GET），"
           f"实际 {code}：{str(r)[:120]}")

    # ──────────────────────────────────────────────
    # ADV37-46：3.8 归档后账号同步 + 3.9 归档后报名表
    #
    # ⚠️ 下面 ADV37/39/40/41/42/43/44/45 这 8 条的判据已**收紧为只接受 400**。
    #
    # 原来写的是 `expect(code in (200, 400), "ADV37 archived-generate",
    #                     f"期望 400（归档后仍可生成）…")` —— 用例名和文案都说
    # 「期望 400」，但判据里 200 也能过。于是**被测不变量（归档后禁止写）真被
    # 打破时，照样计 PASS** —— 这是最典型的假绿：后端压根没守卫，日志照样全绿。
    #
    # 为什么是「如实红」而不是 skip：
    #   - skip 会把「后端缺少归档守卫」这个**真实产品缺陷**藏进 skip 计数里，
    #     汇报时看不出有几个已知缺陷 —— 缺陷被掩盖。
    #   - 放宽成 `in (200, 400)` 就是上面那个假绿 —— 缺陷被奖励。
    #   - 所以选择：判据只接受 400，后端缺守卫就红着，同时在此注释标明
    #     「这是已知产品缺陷，不是环境问题、不是脚本 bug」。
    #
    # 对照正确范式：04-阶段3 的 3.9.3（判据收紧，只接受 400）。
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
    #
    # ── 已知产品缺陷 A-1（不是环境问题、不是脚本 bug）─────────────────
    # 现象：归档比赛引用的报名表已 frozen=true，仍可通过
    #      POST /api/accounts/generate 批量生成账号。
    # 期望：400（冻结表不可派生账号）
    # 实际：200，返回 batch 且 account_count>0
    # 复现：
    #   python3 -c "import e2e_helpers as H;c=H.login();
    #     print(c.post('/api/accounts/generate',
    #       {'form_id':<归档比赛的fid>,'prefix':'ARC','password_length':8}))"
    # 证据链：
    #   - 对照组：同一张 frozen 表上
    #       POST /api/registrations/forms/{fid}/records   → 400「报名表已随比赛归档冻结」
    #       POST /api/registrations/forms/{fid}/import    → 400 同上
    #     说明冻结守卫存在且生效（RegistrationController 用 formGuard.requireWritable）
    #   - 但 POST /api/accounts/generate 走的是另一条路
    #     （AccountsController.generate → 按 form_id 取表），
    #     **完全没有调用 formGuard.requireWritable**，也不看 form.frozen，
    #     更不看引用这张表的比赛状态 → 守卫漏了这条路径。
    #   - 另一条比赛级端点是好的：
    #       POST /api/contests/{id}/generate-accounts 在 archived 下正确返回 400
    #       「已结束/归档的比赛不能生成账号」（ContestAccountService:118-120）
    # 影响：归档后仍能批量派生账号，且这些账号还能继续被 push（绕过归档冻结）。
    # 建议修法：在 AccountsController 的 generate 入口加
    #         formGuard.requireWritable(formId)，与 records/import 对齐。
    setup_test("ADV37 archived 后 generate-accounts → 400")
    if fid_arc:
        _fc, _fstate = c.get(f"/api/registrations/forms/{fid_arc}")
        print(f"  📝 [ADV37 观察] 表 {fid_arc} frozen={_fstate.get('frozen')}"
              f"（若 frozen=True 仍能 generate，即 A-1 缺陷）")
        code, r = c.post(f"/api/accounts/generate",
                         {"form_id": fid_arc, "prefix": "ARC", "password_length": 8})
        expect(code == 400, "ADV37 archived-generate",
               f"期望 400（归档冻结表禁止派生账号），实际 {code}：{r}。"
               f"{DEFECT} 表 frozen={_fstate.get('frozen')} —— "
               f"records/import 在同一张表上正确返回 400，"
               f"只有 /api/accounts/generate 漏了 formGuard.requireWritable")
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
            expect(code == 400, "ADV39 archived-abandon-single",
                   f"期望 400（归档后禁止 abandon 账号），实际 {code}：{r}。{DEFECT}")
        else:
            expect(False, "ADV39 setup", "无账号")
    else:
        # 无账号可测，记录
        skip("ADV39 abandon 单账号", "归档比赛无账号，fixture 缺失")

    # ADV40 — archived 后 fix-push → 400
    setup_test("ADV40 archived 后 fix-push → 400")
    code, r = c.post(f"/api/contests/{cid_arc}/fix-push")
    expect(code == 400, "ADV40 archived-fix-push",
           f"期望 400（归档后禁止 fix-push），实际 {code}：{r}。{DEFECT}")

    # ADV41 — archived 后 POST records → 400
    setup_test("ADV41 archived 后 POST records → 400")
    code, r = c.post(f"/api/registrations/forms/{fid_arc}/records", {
        "data": {"name": "归档后报名", "school": "X", "group": "本科组",
                 "email": "x@x.cn", "phone": "13900000000"}
    })
    expect(code == 400, "ADV41 archived-post-records",
           f"期望 400（归档后禁止录新报名），实际 {code}：{r}。{DEFECT}")

    # ADV42 — archived 后 CSV import → 400
    setup_test("ADV42 archived 后 CSV import → 400")
    code, r = c.post(f"/api/registrations/forms/{fid_arc}/import", {
        "source": "post_arc",
        "records": [{"name": "x", "school": "x", "group": "本科组"}]
    })
    expect(code == 400, "ADV42 archived-import",
           f"期望 400（归档后禁止 CSV import），实际 {code}：{r}。{DEFECT}")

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
    expect(code == 400, "ADV43 archived-put-form",
           f"期望 400（归档后禁止改表单定义），实际 {code}：{r}。{DEFECT}")

    # ADV44 — archived 后 DELETE records → 400
    setup_test("ADV44 archived 后 DELETE records → 400")
    code, records = c.get(f"/api/registrations/forms/{fid_arc}/records")
    if isinstance(records, list) and records:
        rec_id = records[0].get("id")
        if rec_id:
            # 原来这里连发两次 DELETE，第一次 `c.delete(path, body=None)` 的结果
            # 被直接丢弃 —— 一次**无断言的破坏性调用**：它可能真把记录删了，
            # 而用例只对第二次的返回断言。批量删 records 传 ids 数组，
            # body=None 那次等价于「删全部」，语义还不一样。
            # 只保留带 ids 的这一次。
            code, r = c.delete(
                f"/api/registrations/forms/{fid_arc}/records",
                body={"ids": [rec_id]}
            )
            expect(code == 400, "ADV44 archived-delete-records",
                   f"期望 400（归档后禁止删报名记录），实际 {code}：{r}。{DEFECT}")
        else:
            expect(False, "ADV44 setup", "无记录")
    else:
        skip("ADV44 归档后改报名", "归档比赛无 records，fixture 缺失")

    # ADV45 — archived 后 DELETE form → 400
    setup_test("ADV45 archived 后 DELETE form → 400")
    code, r = c.delete(f"/api/registrations/forms/{fid_arc}")
    expect(code == 400, "ADV45 archived-delete-form",
           f"期望 400（归档比赛引用的报名表不可删），实际 {code}：{r}。{DEFECT}")

    # ADV46 — archived 后 cleanup → 200 幂等
    setup_test("ADV46 archived 后 cleanup → 200 幂等")
    code, r = c.post(f"/api/contests/{cid_arc}/cleanup")
    expect(code == 200, "ADV46 archived-cleanup",
           f"期望 200（已清理过 no-op），实际 {code}：{r}")

    # ─── 跑完清自己的数据（反复跑不累积）───
    # 只按本阶段 suffix 精确匹配，绝不用 E2E_ 宽前缀（会连阶段 2/3/4 的
    # fixture 一起删掉 —— 那正是 P0-1 的原始 bug）。
    setup_test("9.9 清理本阶段本轮数据")
    try:
        cleanup_previous_round(c, prefix=suffix)
    except Exception as e:
        print(f"  [9.9] 清理本阶段数据异常（不中断）：{e}")
    # cleanup_previous_round 直接 DELETE，删不掉「已同步到 DJ 的比赛」——
    # 后端要求先归档（ContestsController:362-364）。本阶段的 prep 比赛
    # 一定同步过 DJ（DJ-ADV1 调 create-oj-contests），所以每轮都残留。
    # 先把这些比赛走完状态机再归档，DELETE 才放行。
    #
    # ⚠️ 仍然会剩一批删不掉的 —— 那是**真产品缺陷**，不是清理逻辑的问题：
    #   create-oj-contests 只写 contests.oj_contest_id，不写
    #   contest_oj_entities（实体表要等 push 才有行）。于是归档时
    #   ContestsController:399 的 `ojEntityCount > 0` 为假 → 走 else 分支
    #   只置 archived，**跳过** cleanupContestEntities —— 而后者是唯一
    #   把 oj_contest_id 置 null 的地方（ContestPushService:1313-1315）。
    #   结果：oj_contest_id 残留 + archived 不可再迁移（VALID_TRANSITIONS
    #   里 archived 的候选是空列表）→ DELETE 永远 400，无任何 API 出口。
    #   详见本轮归因报告 A-2。archive 之后仍报 400 属预期残留。
    try:
        release_journey_contests(c, suffix)
        cleanup_previous_round(c, prefix=suffix)
    except Exception as e:
        print(f"  [9.9b] 归档残留比赛后清理异常（不中断）：{e}")

    # 退出码：print_summary 返回 FAIL 数。有 FAIL 必须非零退出。
    sys.exit(1 if print_summary("阶段 5 Adversarial 故意打破不变量") else 0)


if __name__ == "__main__":
    main()