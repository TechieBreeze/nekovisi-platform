"""座位分配服务 — Hamilton 最大余数法加权分配 + 机房内随机选座"""

import random
from typing import Any

from sqlalchemy import func
from sqlalchemy.orm import Session

from app.models.contest import (
    Contest,
    ContestAccount,
    GroupRoomMapping,
    Room,
    Seat,
    SeatAssignment,
)
from app.models.registration import Registration, RegistrationForm


def weighted_distribute(total: int, room_capacities: dict[int, int]) -> dict[int, int]:
    """按可用座位数加权分配人数到各机房（Hamilton 最大余数法）。

    Args:
        total: 需要分配的总人数
        room_capacities: {room_id: available_seat_count}

    Returns:
        {room_id: allocated_count}，保证 sum(values) == total
    """
    if not room_capacities or total <= 0:
        return {rid: 0 for rid in room_capacities}

    total_capacity = sum(room_capacities.values())
    if total_capacity == 0:
        return {rid: 0 for rid in room_capacities}

    # 计算精确配额
    quotas = {rid: (cap / total_capacity) * total for rid, cap in room_capacities.items()}

    # 取整数部分
    allocation = {rid: int(q) for rid, q in quotas.items()}

    # 用最大余数法分配剩余名额
    remainder = total - sum(allocation.values())
    if remainder > 0:
        fractional = sorted(
            quotas.items(),
            key=lambda x: x[1] - int(x[1]),
            reverse=True,
        )
        for i in range(remainder):
            allocation[fractional[i][0]] += 1

    return allocation


def get_unassigned_registrations(db: Session, contest: Contest) -> list[Registration]:
    """获取该比赛关联报名表中尚未分配座位的选手。"""
    # 已分配的 registration_id 集合
    assigned_ids_rows = (
        db.query(SeatAssignment.registration_id)
        .filter(
            SeatAssignment.contest_id == contest.id,
            SeatAssignment.registration_id.isnot(None),
        )
        .all()
    )
    assigned_ids = {r[0] for r in assigned_ids_rows}

    # 查询该表单下所有报名记录
    registrations = (
        db.query(Registration)
        .filter(Registration.form_id == contest.form_id)
        .order_by(Registration.id)
        .all()
    )

    return [r for r in registrations if r.id not in assigned_ids]


def get_available_seats(db: Session, contest_id: int, room_id: int) -> list[Seat]:
    """获取某机房中尚未被该比赛占用的座位。"""
    # 已占用的 seat_id
    occupied_ids_rows = (
        db.query(SeatAssignment.seat_id)
        .filter(
            SeatAssignment.contest_id == contest_id,
            SeatAssignment.seat_id.isnot(None),
        )
        .all()
    )
    occupied_ids = {r[0] for r in occupied_ids_rows}

    # 该机房所有座位
    all_seats = (
        db.query(Seat)
        .filter(Seat.room_id == room_id)
        .order_by(Seat.sort_order)
        .all()
    )

    return [s for s in all_seats if s.id not in occupied_ids]


def assign_seats_for_contest(
    db: Session, contest_id: int, force_reassign: bool = False, mode: str = "random"
) -> dict[str, Any]:
    """执行座位分配。

    1. 如果 force_reassign=True 且状态为 preparing，清除所有现有分配
    2. 获取未分配的选手，按组别分组
    3. 对每个组别，获取映射的机房和可用座位
    4. 按容量加权分配人数，机房内随机或顺序选座

    Args:
        mode: "random" 随机选座, "sequential" 按座位顺序分配

    Returns:
        {"assigned_count": int, "errors": list[str]}
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        return {"assigned_count": 0, "errors": ["比赛不存在"]}

    # force_reassign 只在 preparing 状态允许
    if force_reassign:
        if contest.status != "preparing":
            return {"assigned_count": 0, "errors": ["只有赛前状态可以全量重分配"]}
        # 清除所有现有分配
        db.query(SeatAssignment).filter(
            SeatAssignment.contest_id == contest_id
        ).delete()
        # 同时清除未推送账号的 seat_assignment_id，重新分配后再次生成账号时会重新关联
        db.query(ContestAccount).filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.push_status == "pending",
        ).update({"seat_assignment_id": None})
        db.flush()

    # 获取报名表信息（用于提取组别字段）
    form = db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
    if not form:
        return {"assigned_count": 0, "errors": ["关联的报名表不存在"]}

    source_groups = form.source_groups or {}

    # 获取未分配的选手
    unassigned = get_unassigned_registrations(db, contest)
    if not unassigned:
        return {"assigned_count": 0, "errors": []}

    # 按组别分组
    groups: dict[str, list[Registration]] = {}
    for reg in unassigned:
        group_value = source_groups.get(reg.source, "")
        if not group_value:
            group_value = "__default__"
        groups.setdefault(group_value, []).append(reg)

    # 获取组别-机房映射
    mappings = (
        db.query(GroupRoomMapping)
        .filter(GroupRoomMapping.contest_id == contest_id)
        .all()
    )
    group_rooms: dict[str, list[int]] = {}
    for m in mappings:
        group_rooms.setdefault(m.group_name, []).append(m.room_id)

    errors: list[str] = []
    assigned_count = 0

    for group_name, registrations in groups.items():
        # 查找该组别映射的机房
        room_ids = group_rooms.get(group_name)
        if not room_ids:
            if group_name == "__default__" and not source_groups:
                # 没有 source_groups 配置时，使用所有比赛关联的机房
                room_ids = [cr.room_id for cr in contest.contest_rooms]
            elif group_name == "__default__":
                # 有 source_groups 配置但某些选手的数据源不在配置中
                errors.append(f"有 {len(registrations)} 名选手的数据源未配置组别，无法分配")
                continue
            else:
                errors.append(f"组别「{group_name}」未配置机房映射，{len(registrations)} 名选手未分配")
                continue

        if not room_ids:
            errors.append(f"组别「{group_name}」没有可用机房，{len(registrations)} 名选手未分配")
            continue

        # 获取各机房可用座位数
        room_capacities: dict[int, int] = {}
        room_available_seats: dict[int, list[Seat]] = {}
        for room_id in room_ids:
            available = get_available_seats(db, contest_id, room_id)
            room_capacities[room_id] = len(available)
            room_available_seats[room_id] = available

        total_available = sum(room_capacities.values())
        need = len(registrations)

        if total_available < need:
            shortage = need - total_available
            errors.append(
                f"座位不足：「{group_name}」组还需 {shortage} 个座位。"
                f"请为该组别追加机房后重试。"
            )
            # 分配能分配的部分
            need = total_available
            if need == 0:
                continue

        # Hamilton 加权分配
        allocation = weighted_distribute(need, room_capacities)

        # 选手顺序
        to_assign = registrations[:need]
        if mode == "random":
            random.shuffle(to_assign)

        idx = 0
        for room_id, count in allocation.items():
            if count == 0:
                continue
            available_seats = room_available_seats[room_id]
            # 选座方式
            if mode == "sequential":
                selected_seats = available_seats[:count]
            else:
                selected_seats = random.sample(available_seats, min(count, len(available_seats)))

            for seat in selected_seats:
                if idx >= len(to_assign):
                    break
                reg = to_assign[idx]
                assignment = SeatAssignment(
                    contest_id=contest_id,
                    registration_id=reg.id,
                    seat_id=seat.id,
                )
                db.add(assignment)
                idx += 1
                assigned_count += 1

    db.commit()

    # 重新关联已有账号的 seat_assignment_id（通过 registration_id 匹配）
    accounts_without_seat = (
        db.query(ContestAccount)
        .filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.seat_assignment_id.is_(None),
            ContestAccount.registration_id.isnot(None),
        )
        .all()
    )
    if accounts_without_seat:
        # 构建 registration_id -> seat_assignment_id 映射
        all_assignments = (
            db.query(SeatAssignment)
            .filter(SeatAssignment.contest_id == contest_id)
            .all()
        )
        reg_to_assignment = {a.registration_id: a.id for a in all_assignments if a.registration_id}

        for acc in accounts_without_seat:
            new_sa_id = reg_to_assignment.get(acc.registration_id)
            if new_sa_id:
                acc.seat_assignment_id = new_sa_id
        db.commit()

    return {"assigned_count": assigned_count, "errors": errors}
