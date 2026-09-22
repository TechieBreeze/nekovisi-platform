"""比赛管理路由 — 比赛 CRUD + 状态管理 + 组别映射 + 导出"""

from datetime import datetime
from io import BytesIO
from typing import Literal, Optional
from urllib.parse import quote

import httpx
from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.database import get_db
from app.models.account import OjConfig
from app.models.contest import (
    Contest,
    ContestAccount,
    ContestOjEntity,
    ContestRoom,
    GroupRoomMapping,
    Room,
    Seat,
    SeatAssignment,
)
from app.models.registration import Registration, RegistrationForm
from app.schemas.contest import (
    AssignSeatsResult,
    ContestAccountResponse,
    ContestCreate,
    ContestListItem,
    ContestResponse,
    ContestStatusUpdate,
    ContestUpdate,
    GroupRoomMappingUpdate,
    RoomAssignmentGroup,
    SeatAssignmentItem,
    SeatAssignmentsResponse,
)
from app.database import SessionLocal
from app.services.contest_account import generate_contest_accounts
from app.services.contest_export import export_print_table_excel, export_print_table_pdf
from app.services.contest_push import cleanup_contest_entities
from app.services.contest_scoreboard import (
    build_grouped_awards,
    build_resolver_data,
    build_scoreboard_data,
    build_team_group_mapping,
    build_xcpcio_data,
    calculate_medals,
    export_scoreboard_excel,
    fetch_scoreboard_from_oj,
)
from app.services.event_feed import render_event_feed
from app.services.push_task import get_push_status, start_push_task
from app.services.push_verify import verify_push_status
from app.services.scoreboard_cache import (
    load_cache_status,
    restore_last_good_scoreboard,
    save_draft,
)
from app.services.seat_assignment import assign_seats_for_contest

router = APIRouter(prefix="/contests", tags=["contests"])

# Valid state transitions
VALID_TRANSITIONS = {
    "preparing": ["running"],
    "running": ["preparing", "finished"],
    "finished": ["running", "archived"],
    "archiving": ["finished"],  # 允许中止清理回退
    "archived": [],  # 归档不可逆
}


# ==================== Helper Functions ====================


def _build_contest_response(contest: Contest, db: Session) -> dict:
    """Build a full contest response dict with computed fields."""
    room_ids = [cr.room_id for cr in contest.contest_rooms]

    # Build group mappings as list of dicts
    mappings_raw: dict[str, list[int]] = {}
    for gm in contest.group_mappings:
        mappings_raw.setdefault(gm.group_name, []).append(gm.room_id)
    group_mappings = [
        {"group_name": name, "room_ids": rids}
        for name, rids in mappings_raw.items()
    ]

    # Counts
    registration_count = (
        db.query(func.count(Registration.id))
        .filter(Registration.form_id == contest.form_id)
        .scalar()
        or 0
    )
    assigned_count = (
        db.query(func.count(SeatAssignment.id))
        .filter(SeatAssignment.contest_id == contest.id)
        .scalar()
        or 0
    )
    account_count = (
        db.query(func.count(ContestAccount.id))
        .filter(ContestAccount.contest_id == contest.id)
        .scalar()
        or 0
    )

    return {
        "id": contest.id,
        "name": contest.name,
        "prefix": contest.prefix,
        "status": contest.status,
        "form_id": contest.form_id,
        "oj_config_id": contest.oj_config_id,
        "oj_contest_id": contest.oj_contest_id,
        "oj_warmup_id": contest.oj_warmup_id,
        "password_length": contest.password_length,
        "start_time": contest.start_time,
        "duration": contest.duration,
        "freeze_duration": contest.freeze_duration,
        "penalty_time": contest.penalty_time,
        "warmup_start_time": contest.warmup_start_time,
        "warmup_duration": contest.warmup_duration,
        "is_public": contest.is_public,
        "export_fields": contest.export_fields or [],
        "medal_config": contest.medal_config,
        "room_ids": room_ids,
        "group_mappings": group_mappings,
        "registration_count": registration_count,
        "assigned_count": assigned_count,
        "account_count": account_count,
        "created_at": contest.created_at,
        "updated_at": contest.updated_at,
    }


# ==================== Contest CRUD ====================


@router.get("/", response_model=list[ContestListItem])
def list_contests(db: Session = Depends(get_db)):
    """列出所有比赛"""
    contests = db.query(Contest).order_by(Contest.id.desc()).all()
    result = []
    for c in contests:
        form = db.query(RegistrationForm).filter(RegistrationForm.id == c.form_id).first()
        reg_count = (
            db.query(func.count(Registration.id))
            .filter(Registration.form_id == c.form_id)
            .scalar()
            or 0
        )
        result.append({
            "id": c.id,
            "name": c.name,
            "status": c.status,
            "form_name": form.name if form else "",
            "registration_count": reg_count,
            "created_at": c.created_at,
        })
    return result


@router.post("/", response_model=ContestResponse)
def create_contest(data: ContestCreate, db: Session = Depends(get_db)):
    """创建比赛"""
    # Validate form_id exists
    form = db.query(RegistrationForm).filter(RegistrationForm.id == data.form_id).first()
    if not form:
        raise HTTPException(status_code=400, detail="关联的报名表不存在")

    # Validate room_ids exist
    if data.room_ids:
        existing_rooms = (
            db.query(Room.id).filter(Room.id.in_(data.room_ids)).all()
        )
        existing_ids = {r[0] for r in existing_rooms}
        missing = set(data.room_ids) - existing_ids
        if missing:
            raise HTTPException(status_code=400, detail=f"机房 ID {missing} 不存在")

    now = datetime.utcnow()
    contest = Contest(
        name=data.name,
        prefix=data.prefix,
        status="preparing",
        form_id=data.form_id,
        oj_config_id=data.oj_config_id,
        oj_contest_id=data.oj_contest_id,
        oj_warmup_id=data.oj_warmup_id,
        password_length=data.password_length,
        start_time=data.start_time,
        duration=data.duration,
        freeze_duration=data.freeze_duration,
        penalty_time=data.penalty_time,
        warmup_start_time=data.warmup_start_time,
        warmup_duration=data.warmup_duration,
        is_public=data.is_public,
        export_fields=[],
        created_at=now,
        updated_at=now,
    )
    db.add(contest)
    db.flush()  # Get contest.id

    # Create contest_rooms
    for room_id in data.room_ids:
        db.add(ContestRoom(contest_id=contest.id, room_id=room_id))

    db.commit()
    db.refresh(contest)

    # 自动同步到 DOMjudge（如果有 OJ 配置和时间信息）
    if contest.oj_config_id and contest.start_time and contest.duration:
        try:
            _sync_contest_to_oj(contest, db)
        except Exception:
            pass  # 同步失败不影响创建

    return _build_contest_response(contest, db)


@router.get("/{contest_id}", response_model=ContestResponse)
def get_contest(contest_id: int, db: Session = Depends(get_db)):
    """获取比赛详情"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")
    return _build_contest_response(contest, db)


@router.put("/{contest_id}", response_model=ContestResponse)
def update_contest(contest_id: int, data: ContestUpdate, db: Session = Depends(get_db)):
    """更新比赛基本信息"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    # 状态校验：finished/archived 禁止修改基本信息（但 OJ 比赛 ID 始终可改）
    if contest.status in ("finished", "archived"):
        if data.name is not None or data.prefix is not None or data.oj_config_id is not None or data.password_length is not None:
            raise HTTPException(status_code=400, detail="已结束/归档的比赛不允许修改基本信息")

    if data.name is not None:
        contest.name = data.name
    if data.prefix is not None:
        contest.prefix = data.prefix
    if data.oj_config_id is not None:
        contest.oj_config_id = data.oj_config_id
    if data.oj_contest_id is not None:
        contest.oj_contest_id = data.oj_contest_id if data.oj_contest_id else None
    if data.oj_warmup_id is not None:
        contest.oj_warmup_id = data.oj_warmup_id if data.oj_warmup_id else None
    if data.password_length is not None:
        contest.password_length = data.password_length
    if data.start_time is not None:
        contest.start_time = data.start_time if data.start_time else None
    if data.duration is not None:
        contest.duration = data.duration if data.duration else None
    if data.freeze_duration is not None:
        contest.freeze_duration = data.freeze_duration if data.freeze_duration else None
    if data.penalty_time is not None:
        contest.penalty_time = data.penalty_time
    if data.warmup_start_time is not None:
        contest.warmup_start_time = data.warmup_start_time if data.warmup_start_time else None
    if data.warmup_duration is not None:
        contest.warmup_duration = data.warmup_duration if data.warmup_duration else None
    if data.is_public is not None:
        contest.is_public = data.is_public

    contest.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(contest)
    return _build_contest_response(contest, db)


@router.delete("/{contest_id}")
def delete_contest(contest_id: int, db: Session = Depends(get_db)):
    """删除比赛（CASCADE 删除所有关联数据）。

    如果比赛已同步到 OJ（有 oj_contest_id 或已推送实体），拒绝删除并提示先归档清理。
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    # 归档清理进行中：禁止删除，避免后台任务失败
    if contest.status == "archiving":
        raise HTTPException(
            status_code=400,
            detail="比赛正在归档清理中，请等待归档完成后再删除",
        )

    # 检查是否已同步到 DOMjudge
    if contest.oj_contest_id or contest.oj_warmup_id:
        raise HTTPException(
            status_code=400,
            detail="该比赛已同步到 DOMjudge，请先将比赛归档（会自动清理 OJ 数据）后再删除",
        )

    # 检查是否有已推送的 OJ 实体
    oj_entity_count = (
        db.query(func.count(ContestOjEntity.id))
        .filter(ContestOjEntity.contest_id == contest_id)
        .scalar()
        or 0
    )
    if oj_entity_count > 0:
        raise HTTPException(
            status_code=400,
            detail="该比赛有已推送到 OJ 的实体，请先将比赛归档并执行清理操作后再删除",
        )

    db.delete(contest)
    db.commit()
    return {"ok": True}


# ==================== Status Management ====================


@router.put("/{contest_id}/status", response_model=ContestResponse)
def update_contest_status(
    contest_id: int, data: ContestStatusUpdate, db: Session = Depends(get_db)
):
    """切换比赛状态（严格单向流转）

    特殊处理：目标为 archived 时自动触发归档清理流程。
    """
    from app.services.push_task import start_cleanup_task
    from app.database import SessionLocal

    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    allowed = VALID_TRANSITIONS.get(contest.status, [])
    if data.status not in allowed:
        raise HTTPException(
            status_code=400,
            detail=f"不允许从「{contest.status}」切换到「{data.status}」",
        )

    if data.status == "archived":
        # 检查是否有已推送的 OJ 实体需要清理
        oj_entity_count = (
            db.query(func.count(ContestOjEntity.id))
            .filter(ContestOjEntity.contest_id == contest_id)
            .scalar()
            or 0
        )
        if oj_entity_count > 0 and contest.oj_config_id:
            # 有 OJ 实体需要清理 → 进入 archiving 状态，启动后台清理
            contest.status = "archiving"
            contest.updated_at = datetime.utcnow()
            db.commit()
            db.refresh(contest)
            start_cleanup_task(contest_id, SessionLocal)
            return _build_contest_response(contest, db)
        else:
            # 无需清理，直接归档
            contest.status = "archived"
            contest.updated_at = datetime.utcnow()
            db.commit()
            db.refresh(contest)
            return _build_contest_response(contest, db)

    contest.status = data.status
    contest.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(contest)
    return _build_contest_response(contest, db)


# ==================== Room Association ====================


@router.put("/{contest_id}/rooms", response_model=ContestResponse)
def update_contest_rooms(
    contest_id: int, room_ids: list[int], db: Session = Depends(get_db)
):
    """更新比赛关联的机房列表。

    状态校验：
    - preparing: 允许全量替换
    - running: 只允许添加新机房，不允许移除已有的
    - finished/archived: 不允许修改
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    # 状态校验
    if contest.status in ("finished", "archived"):
        raise HTTPException(status_code=400, detail="已结束/归档的比赛不允许修改机房配置")

    if contest.status == "running":
        # running 状态只允许添加，不允许移除
        current_room_ids = {cr.room_id for cr in contest.contest_rooms}
        new_room_ids = set(room_ids)
        removed = current_room_ids - new_room_ids
        if removed:
            raise HTTPException(
                status_code=400,
                detail=f"比赛进行中不允许移除已有机房（尝试移除: {removed}），只能添加新机房",
            )

    # Validate room_ids
    if room_ids:
        existing_rooms = db.query(Room.id).filter(Room.id.in_(room_ids)).all()
        existing_ids = {r[0] for r in existing_rooms}
        missing = set(room_ids) - existing_ids
        if missing:
            raise HTTPException(status_code=400, detail=f"机房 ID {missing} 不存在")

    # Replace contest_rooms
    db.query(ContestRoom).filter(ContestRoom.contest_id == contest_id).delete()
    for room_id in room_ids:
        db.add(ContestRoom(contest_id=contest_id, room_id=room_id))

    contest.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(contest)
    return _build_contest_response(contest, db)


# ==================== Group-Room Mappings ====================


@router.get("/{contest_id}/group-mappings")
def get_group_mappings(contest_id: int, db: Session = Depends(get_db)):
    """获取组别映射"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    mappings_raw: dict[str, list[int]] = {}
    for gm in contest.group_mappings:
        mappings_raw.setdefault(gm.group_name, []).append(gm.room_id)

    return [
        {"group_name": name, "room_ids": rids}
        for name, rids in mappings_raw.items()
    ]


@router.put("/{contest_id}/group-mappings")
def update_group_mappings(
    contest_id: int, data: GroupRoomMappingUpdate, db: Session = Depends(get_db)
):
    """更新组别映射。

    状态校验：
    - preparing: 允许全量替换
    - running: 只允许添加新映射，不允许删除已有的
    - finished/archived: 不允许修改
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    # 状态校验
    if contest.status in ("finished", "archived"):
        raise HTTPException(status_code=400, detail="已结束/归档的比赛不允许修改组别映射")

    if contest.status == "running":
        # running 状态只允许添加新映射，不允许删除已有的
        current_mappings: set[tuple[str, int]] = set()
        for gm in contest.group_mappings:
            current_mappings.add((gm.group_name, gm.room_id))

        new_mappings: set[tuple[str, int]] = set()
        for item in data.mappings:
            for room_id in item.room_ids:
                new_mappings.add((item.group_name, room_id))

        removed = current_mappings - new_mappings
        if removed:
            raise HTTPException(
                status_code=400,
                detail="比赛进行中不允许删除已有的组别映射，只能添加新映射",
            )

    # Validate all room_ids
    all_room_ids = set()
    for item in data.mappings:
        all_room_ids.update(item.room_ids)

    if all_room_ids:
        existing_rooms = db.query(Room.id).filter(Room.id.in_(all_room_ids)).all()
        existing_ids = {r[0] for r in existing_rooms}
        missing = all_room_ids - existing_ids
        if missing:
            raise HTTPException(status_code=400, detail=f"机房 ID {missing} 不存在")

        # 进一步限制：只能选择"被本比赛通过 ContestRoom 引用的机房"
        allowed_room_ids = {cr.room_id for cr in contest.contest_rooms}
        not_referenced = all_room_ids - allowed_room_ids
        if not_referenced:
            raise HTTPException(
                status_code=400,
                detail=f"机房 ID {not_referenced} 未被本比赛引用，请先在机房管理中加入本比赛",
            )

    # 计算被删除的组别（在 delete 之前）
    old_group_names = {gm.group_name for gm in contest.group_mappings}
    new_group_names = {item.group_name for item in data.mappings}
    removed_groups = old_group_names - new_group_names

    # Replace all mappings
    db.query(GroupRoomMapping).filter(
        GroupRoomMapping.contest_id == contest_id
    ).delete()

    for item in data.mappings:
        for room_id in item.room_ids:
            db.add(
                GroupRoomMapping(
                    contest_id=contest_id,
                    group_name=item.group_name,
                    room_id=room_id,
                )
            )

    # 清理被删除组别的选手的座位分配和账号座位字段
    if removed_groups:
        form = db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
        if form and form.source_groups:
            # 找出属于被删除组别的 source
            removed_sources = [
                source for source, group in form.source_groups.items()
                if group in removed_groups
            ]
            if removed_sources:
                # 找出这些 source 的 registration ids
                from app.models.registration import Registration
                reg_ids = [
                    r[0] for r in db.query(Registration.id).filter(
                        Registration.form_id == contest.form_id,
                        Registration.source.in_(removed_sources),
                    ).all()
                ]
                if reg_ids:
                    # 删除这些选手的座位分配
                    db.query(SeatAssignment).filter(
                        SeatAssignment.contest_id == contest_id,
                        SeatAssignment.registration_id.in_(reg_ids),
                    ).delete(synchronize_session=False)
                    # 清空这些选手的账号座位关联
                    affected_accounts = db.query(ContestAccount).filter(
                        ContestAccount.contest_id == contest_id,
                        ContestAccount.registration_id.in_(reg_ids),
                    ).all()
                    for acc in affected_accounts:
                        acc.seat_assignment_id = None
    contest.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(contest)
    return _build_contest_response(contest, db)


# ==================== Seat Assignment ====================


@router.post("/{contest_id}/assign-seats", response_model=AssignSeatsResult)
def assign_seats(contest_id: int, force: bool = False, mode: str = "random", db: Session = Depends(get_db)):
    """执行座位分配。

    - force=False: 增量分配（只为未分配的人分配）
    - force=True: 全量重分配（清除现有分配后重新分配，仅 preparing 状态允许）
    - mode="random": 机房内随机选座
    - mode="sequential": 机房内按座位顺序分配
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if force and contest.status != "preparing":
        raise HTTPException(status_code=400, detail="只有赛前状态可以全量重分配")

    if not force and contest.status in ("finished", "archived"):
        raise HTTPException(status_code=400, detail="比赛已结束，无法分配座位")

    result = assign_seats_for_contest(db, contest_id, force_reassign=force, mode=mode)
    return result


@router.get("/{contest_id}/seat-assignments", response_model=SeatAssignmentsResponse)
def get_seat_assignments(contest_id: int, db: Session = Depends(get_db)):
    """获取座位分配结果，按机房分组。"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    # 获取所有分配记录
    assignments = (
        db.query(SeatAssignment)
        .filter(SeatAssignment.contest_id == contest_id)
        .all()
    )

    # 获取比赛关联的机房
    contest_room_ids = [cr.room_id for cr in contest.contest_rooms]

    # 构建按机房分组的结果
    room_groups: dict[int, list[SeatAssignmentItem]] = {}
    for a in assignments:
        if a.seat_id is None:
            continue
        seat = db.query(Seat).filter(Seat.id == a.seat_id).first()
        if not seat:
            continue
        room = db.query(Room).filter(Room.id == seat.room_id).first()
        if not room:
            continue

        # 获取报名数据
        reg_data: dict = {}
        if a.registration_id:
            reg = db.query(Registration).filter(Registration.id == a.registration_id).first()
            if reg:
                reg_data = dict(reg.data or {})
                reg_data["__source__"] = reg.source

        item = SeatAssignmentItem(
            id=a.id,
            seat_id=seat.id,
            seat_label=seat.label,
            room_id=room.id,
            room_name=room.name,
            registration_id=a.registration_id or 0,
            registration_data=reg_data,
        )
        room_groups.setdefault(room.id, []).append(item)

    # 构建响应
    rooms_response: list[RoomAssignmentGroup] = []
    for room_id in contest_room_ids:
        room = db.query(Room).filter(Room.id == room_id).first()
        if not room:
            continue
        total_seats = db.query(func.count(Seat.id)).filter(Seat.room_id == room_id).scalar() or 0
        group_assignments = room_groups.get(room_id, [])
        rooms_response.append(
            RoomAssignmentGroup(
                room_id=room_id,
                room_name=room.name,
                total_seats=total_seats,
                assigned_count=len(group_assignments),
                assignments=group_assignments,
            )
        )

    # 计算未分配人数
    total_registrations = (
        db.query(func.count(Registration.id))
        .filter(Registration.form_id == contest.form_id)
        .scalar()
        or 0
    )
    total_assigned = len(assignments)
    unassigned_count = max(0, total_registrations - total_assigned)

    return SeatAssignmentsResponse(rooms=rooms_response, unassigned_count=unassigned_count)


@router.delete("/{contest_id}/seat-assignments")
def clear_seat_assignments(contest_id: int, db: Session = Depends(get_db)):
    """清除所有座位分配（仅 preparing 状态）。"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if contest.status != "preparing":
        raise HTTPException(status_code=400, detail="只有赛前状态可以清除座位分配")

    deleted = (
        db.query(SeatAssignment)
        .filter(SeatAssignment.contest_id == contest_id)
        .delete()
    )
    db.commit()
    return {"ok": True, "deleted_count": deleted}


# ==================== Account Generation & Push ====================


@router.get("/{contest_id}/accounts", response_model=list[ContestAccountResponse])
def get_contest_accounts(contest_id: int, db: Session = Depends(get_db)):
    """获取比赛账号列表（含座位和报名信息）。"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    accounts = (
        db.query(ContestAccount)
        .filter(ContestAccount.contest_id == contest_id)
        .order_by(ContestAccount.id)
        .all()
    )

    result = []
    for acc in accounts:
        # 获取座位信息
        seat_label = None
        room_name = None
        if acc.seat_assignment_id:
            assignment = (
                db.query(SeatAssignment)
                .filter(SeatAssignment.id == acc.seat_assignment_id)
                .first()
            )
            if assignment and assignment.seat_id:
                seat = db.query(Seat).filter(Seat.id == assignment.seat_id).first()
                if seat:
                    seat_label = seat.label
                    room = db.query(Room).filter(Room.id == seat.room_id).first()
                    if room:
                        room_name = room.name

        # 获取报名数据
        reg_data: dict = {}
        if acc.registration_id:
            reg = (
                db.query(Registration)
                .filter(Registration.id == acc.registration_id)
                .first()
            )
            if reg:
                reg_data = reg.data or {}

        result.append(
            ContestAccountResponse(
                id=acc.id,
                account_type=acc.account_type,
                username=acc.username,
                password=acc.password,
                display_name=acc.display_name,
                seat_label=seat_label,
                room_name=room_name,
                registration_data=reg_data,
                push_status=acc.push_status,
                push_error=acc.push_error,
                pushed_at=acc.pushed_at,
            )
        )

    return result


@router.post("/{contest_id}/generate-accounts")
def generate_accounts(contest_id: int, body: dict | None = None, db: Session = Depends(get_db)):
    """生成比赛账号（增量：只为未生成的已分配选手生成正赛+热身赛两套）。"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if contest.status in ("finished", "archived"):
        raise HTTPException(status_code=400, detail="已结束/归档的比赛不能生成账号")

    # 允许前端传入 password_length
    if body and body.get("password_length"):
        pwd_len = int(body["password_length"])
        if 6 <= pwd_len <= 20 and pwd_len != contest.password_length:
            contest.password_length = pwd_len
            db.commit()

    result = generate_contest_accounts(db, contest_id)
    return result


@router.post("/{contest_id}/push-to-oj")
def push_to_oj(contest_id: int, account_type: str = "all", force: bool = False, db: Session = Depends(get_db)):
    """启动后台推送任务（异步，前端通过 push-status 轮询进度）。

    account_type: "all" 推送所有账号，"contest" 只推正赛，"warmup" 只推热身赛
    force: True 时强制重新推送（先删除已有 team+user 再重建）
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if not contest.oj_config_id:
        raise HTTPException(status_code=400, detail="比赛未关联 OJ 实例")

    if contest.status in ("finished", "archived"):
        raise HTTPException(status_code=400, detail="已结束/归档的比赛不能推送")

    if account_type in ("contest", "all") and not contest.oj_contest_id:
        raise HTTPException(status_code=400, detail="请先设置正赛比赛 ID（在比赛概览中同步到 DOMjudge）")

    if account_type in ("warmup", "all") and contest.oj_warmup_id is None:
        # 热身赛 ID 未设置时，如果是 all 模式就跳过热身赛，不报错
        if account_type == "warmup":
            raise HTTPException(status_code=400, detail="请先设置热身赛比赛 ID（在比赛概览中同步到 DOMjudge）")

    started = start_push_task(contest_id, account_type, SessionLocal, force=force)
    if not started:
        raise HTTPException(status_code=409, detail="推送任务正在进行中")

    return {"ok": True, "message": "推送任务已启动"}


@router.get("/{contest_id}/push-status")
def push_status(contest_id: int, account_type: str = "contest"):
    """查询推送任务状态（前端轮询用）。"""
    status = get_push_status(contest_id, account_type)
    return {
        "status": status.status,
        "total": status.total,
        "success": status.success,
        "failed": status.failed,
        "errors": status.errors[:10],  # 最多返回10条错误
        "started_at": status.started_at,
        "finished_at": status.finished_at,
    }


@router.get("/{contest_id}/verify-push")
def verify_push(contest_id: int, account_type: str = "contest", db: Session = Depends(get_db)):
    """校验已推送账号和 DOMjudge 的一致性。

    对比本地标记为 pushed 的账号在 DOMjudge 上是否真实存在，
    team 的 group/org 归属是否正确。
    """
    result = verify_push_status(db, contest_id, account_type)
    return result


@router.post("/{contest_id}/fix-push")
def fix_push(contest_id: int, account_type: str = "contest", db: Session = Depends(get_db)):
    """修复校验问题：重置不一致账号为 pending，删除孤儿数据。

    - 不一致的账号：重置 push_status 为 pending（下次推送时会先删旧数据再重建）
    - 孤儿数据：立即从 DOMjudge 删除
    """
    from app.services.push_verify import verify_push_status
    from app.services.contest_push import _batch_delete, _untrack_entity, _get_tracked_entities

    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        raise HTTPException(status_code=400, detail="OJ 配置不存在")

    # 校验
    result = verify_push_status(db, contest_id, account_type)
    issues = result.get("issues", [])
    orphans = result.get("orphans", [])

    fixed = 0
    deleted_orphans = 0
    errors = []

    # 重置不一致账号为 pending（跳过非账号类型的 issue）
    SKIP_DETAILS = (
        "org_name_mismatch", "group_name_mismatch",
        "missing_team_categories", "incomplete_team_categories", "wrong_team_categories",
    )
    for issue in issues:
        detail = issue.get("detail", "")
        if detail in SKIP_DETAILS:
            continue
        username = issue.get("username")
        if not username:
            continue
        # 清除 tracked 记录
        _untrack_entity(db, contest_id, "user", username)
        _untrack_entity(db, contest_id, "team", username)
        # 重置状态
        q = db.query(ContestAccount).filter(
            ContestAccount.contest_id == contest_id,
            ContestAccount.username == username,
        )
        if account_type != "all":
            q = q.filter(ContestAccount.account_type == account_type)
        q.update({"push_status": "pending", "pushed_at": None, "push_error": None})
        fixed += 1

    # 删除孤儿数据（收集后批量删除）
    orphan_delete_list: list[tuple[str, str]] = []
    for orphan in orphans:
        orphan_id = orphan.get("username")
        detail = orphan.get("detail", "")
        if not orphan_id:
            continue
        if detail == "orphan_team":
            orphan_delete_list.append(("user", orphan_id))
            orphan_delete_list.append(("team", orphan_id))
        elif detail == "orphan_org":
            # 从 DOMjudge 删除孤儿 affiliation
            try:
                with httpx.Client(timeout=10) as oc:
                    resp = oc.get(
                        f"{oj_config.base_url}/api/v4/organizations/{orphan_id}",
                        auth=(oj_config.username, oj_config.password),
                    )
                    if resp.status_code == 200:
                        affil_id = resp.json().get("affilid")
                        if affil_id:
                            from app.services.domjudge_web import get_web_client as _gwc
                            wc = _gwc(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
                            wc.delete_organization(int(affil_id))
            except Exception as e:
                errors.append(f"删除 org {orphan_id}: {str(e)[:100]}")
            _untrack_entity(db, contest_id, "organization", orphan_id)
        elif detail in ("orphan_group", "empty_group"):
            # 删除 DOMjudge 上的 category（orphan_id 格式: "cid/group_ext_id"）
            if "/" in orphan_id:
                cid_part, group_ext_id = orphan_id.split("/", 1)
                try:
                    with httpx.Client(timeout=10) as gc:
                        gresp = gc.get(
                            f"{oj_config.base_url}/api/v4/contests/{cid_part}/groups/{group_ext_id}",
                            auth=(oj_config.username, oj_config.password),
                        )
                        if gresp.status_code == 200:
                            cat_id = gresp.json().get("categoryid")
                            if cat_id:
                                from app.services.domjudge_web import get_web_client as _gwc2
                                wc = _gwc2(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
                                wc.delete_category(int(cat_id))
                except Exception as e:
                    errors.append(f"删除 group {group_ext_id}: {str(e)[:100]}")
            # 清除 tracked 记录
            for gid in list(_get_tracked_entities(db, contest_id, "group").keys()):
                entity = _get_tracked_entities(db, contest_id, "group").get(gid)
                if entity and entity.entity_name and entity.entity_name.split("|")[0] == orphan_id.split("/")[-1]:
                    _untrack_entity(db, contest_id, "group", gid)
                    break
        deleted_orphans += 1

    # 批量并发删除孤儿 team/user
    if orphan_delete_list:
        del_errors = _batch_delete(oj_config, orphan_delete_list)
        errors.extend(del_errors)

    # 处理名称不一致的 issues（group 改名）— 重置跟踪让推送时 PUT 更新
    for issue in issues:
        detail = issue.get("detail", "")
        if detail == "group_name_mismatch":
            group_ref = issue.get("username", "")  # 格式: "cid/group_dj_id"
            if "/" in group_ref:
                cid_part = group_ref.split("/")[0]
                # 判断 cid 对应哪个 account_type
                contest_obj = db.query(Contest).filter(Contest.id == contest_id).first()
                if contest_obj and cid_part == (contest_obj.oj_warmup_id or ""):
                    prefix = "warmup:"
                else:
                    prefix = "contest:"
                for gid in list(_get_tracked_entities(db, contest_id, "group").keys()):
                    if gid.startswith(prefix):
                        _untrack_entity(db, contest_id, "group", gid)
                fixed += 1
        # org_name_mismatch: DOMjudge 不支持 PUT org，无法自动修复，仅报告

    db.commit()
    return {"fixed": fixed, "deleted_orphans": deleted_orphans, "errors": errors}


@router.get("/{contest_id}/cleanup-status")
def get_cleanup_status_api(contest_id: int):
    """获取归档清理任务进度"""
    from app.services.push_task import get_cleanup_status

    task = get_cleanup_status(contest_id)
    return {
        "status": task.status,
        "deleted": task.deleted,
        "failed": task.failed,
        "errors": task.errors,
        "started_at": task.started_at,
        "finished_at": task.finished_at,
    }


@router.post("/{contest_id}/cleanup")
def cleanup_contest(contest_id: int, db: Session = Depends(get_db)):
    """手动触发归档清理（仅 archiving 状态可用，用于恢复中断的清理）"""
    from app.services.push_task import start_cleanup_task
    from app.database import SessionLocal

    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if contest.status not in ("archiving", "archived"):
        raise HTTPException(status_code=400, detail="只有归档中/已归档的比赛可以执行清理")

    started = start_cleanup_task(contest_id, SessionLocal)
    if not started:
        return {"ok": False, "message": "清理任务已在运行中"}
    return {"ok": True, "message": "清理任务已启动"}


# ==================== DOMjudge Contest Creation ====================


@router.post("/{contest_id}/create-oj-contests")
def create_oj_contests(contest_id: int, db: Session = Depends(get_db)):
    """在 DOMjudge 上创建/更新正赛和热身赛"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")
    if contest.status == "archived":
        raise HTTPException(status_code=400, detail="已归档的比赛不能同步到 OJ")
    if not contest.oj_config_id:
        raise HTTPException(status_code=400, detail="比赛未关联 OJ 实例")

    return _sync_contest_to_oj(contest, db)


def _sync_contest_to_oj(contest: Contest, db: Session) -> dict:
    """同步比赛到 DOMjudge（创建或更新）。供创建比赛和手动同步共用。"""
    from app.services.domjudge_contest import build_contest_json, create_or_update_domjudge_contest

    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        return {"contest": None, "warmup": None, "errors": ["OJ 配置不存在"]}

    results = {"contest": None, "warmup": None, "errors": []}

    # 创建/更新正赛
    if contest.start_time and contest.duration:
        contest_data = build_contest_json(contest, "contest")
        result = create_or_update_domjudge_contest(oj_config, contest_data)
        if result["ok"]:
            contest.oj_contest_id = result["contest_id"]
            results["contest"] = result["contest_id"]
            _apply_contest_web_settings(oj_config, result["contest_id"])
        else:
            results["errors"].append(f"正赛: {result['error']}")

    # 创建/更新热身赛
    if contest.warmup_start_time and contest.warmup_duration:
        warmup_data = build_contest_json(contest, "warmup")
        result = create_or_update_domjudge_contest(oj_config, warmup_data)
        if result["ok"]:
            contest.oj_warmup_id = result["contest_id"]
            results["warmup"] = result["contest_id"]
            _apply_contest_web_settings(oj_config, result["contest_id"])
        else:
            results["errors"].append(f"热身赛: {result['error']}")

    db.commit()
    return results


def _apply_contest_web_settings(oj_config: OjConfig, contest_ext_id: str, group_ids: list[str] | None = None):
    """创建比赛后通过 Web 界面设置：关闭 openToAllTeams，限制参赛分组"""
    import httpx
    from app.services.domjudge_web import DomjudgeWebClient

    # 获取比赛的数字 cid
    try:
        base_url = oj_config.base_url.rstrip("/")
        with httpx.Client(timeout=10) as client:
            resp = client.get(
                f"{base_url}/api/v4/contests/{contest_ext_id}",
                auth=(oj_config.username, oj_config.password),
            )
            if resp.status_code != 200:
                return
            cid = resp.json().get("cid")
            if not cid:
                return
    except Exception:
        return

    # 通过 Web 设置
    settings: dict = {
        "openToAllTeams": False,
        "medalsEnabled": False,
    }
    if group_ids:
        settings["teamCategories"] = group_ids

    from app.services.domjudge_web import get_web_client as _gwc3
    wc = _gwc3(oj_config.id, oj_config.base_url, oj_config.username, oj_config.password)
    wc.update_contest_settings(cid, settings)


# ==================== Export ====================


class ExportRequest(BaseModel):
    """导出请求"""

    format: Literal["excel", "pdf"]
    fields: list[str] = []
    room_ids: list[int] | None = None  # None = 导出所有有人的机房


@router.get("/{contest_id}/export-check")
def check_export_readiness(contest_id: int, db: Session = Depends(get_db)):
    """导出前检查：报告未分配座位的选手、机房人数等信息。"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    form = db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
    source_groups = form.source_groups if form else {}

    # 总报名人数
    total_registrations = (
        db.query(func.count(Registration.id))
        .filter(Registration.form_id == contest.form_id)
        .scalar() or 0
    )

    # 已分配座位人数
    assigned_count = (
        db.query(func.count(SeatAssignment.id))
        .filter(
            SeatAssignment.contest_id == contest_id,
            SeatAssignment.registration_id.isnot(None),
        )
        .scalar() or 0
    )

    unassigned_count = total_registrations - assigned_count

    # 按组别统计未分配人数
    warnings: list[str] = []
    if unassigned_count > 0:
        # 找出未分配的选手
        assigned_reg_ids = {
            r[0] for r in db.query(SeatAssignment.registration_id).filter(
                SeatAssignment.contest_id == contest_id,
                SeatAssignment.registration_id.isnot(None),
            ).all()
        }
        unassigned_regs = (
            db.query(Registration)
            .filter(
                Registration.form_id == contest.form_id,
                ~Registration.id.in_(assigned_reg_ids) if assigned_reg_ids else Registration.id.isnot(None),
            )
            .all()
        )
        # 按组别统计
        group_unassigned: dict[str, int] = {}
        for reg in unassigned_regs:
            if reg.id in assigned_reg_ids:
                continue
            group = source_groups.get(reg.source, "__default__") if source_groups else "__default__"
            group_unassigned[group] = group_unassigned.get(group, 0) + 1

        for group, count in group_unassigned.items():
            group_label = group if group != "__default__" else "未分组"
            warnings.append(f"「{group_label}」有 {count} 人未分配座位")

    # 按机房统计人数
    room_stats: list[dict] = []
    for cr in contest.contest_rooms:
        room = db.query(Room).filter(Room.id == cr.room_id).first()
        if not room:
            continue
        people_in_room = (
            db.query(func.count(SeatAssignment.id))
            .join(Seat, Seat.id == SeatAssignment.seat_id)
            .filter(
                SeatAssignment.contest_id == contest_id,
                Seat.room_id == room.id,
            )
            .scalar() or 0
        )
        room_stats.append({
            "room_id": room.id,
            "room_name": room.name,
            "total_seats": len(room.seats),
            "assigned": people_in_room,
        })

    return {
        "total_registrations": total_registrations,
        "assigned_count": assigned_count,
        "unassigned_count": unassigned_count,
        "warnings": warnings,
        "room_stats": room_stats,
    }


@router.post("/{contest_id}/export")
def export_print_table(contest_id: int, data: ExportRequest, db: Session = Depends(get_db)):
    """导出按机房分组的打印表（Excel 或 PDF）"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if data.format == "excel":
        content = export_print_table_excel(db, contest_id, data.fields, data.room_ids)
        filename = f"{contest.name}_打印表.xlsx"
        media_type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    else:
        content = export_print_table_pdf(db, contest_id, data.fields, data.room_ids)
        filename = f"{contest.name}_打印表.pdf"
        media_type = "application/pdf"

    # RFC 5987 编码中文文件名
    encoded_filename = quote(filename)

    return StreamingResponse(
        BytesIO(content),
        media_type=media_type,
        headers={
            "Content-Disposition": (
                f"attachment; filename*=UTF-8''{encoded_filename}"
            )
        },
    )


@router.put("/{contest_id}/export-fields")
def update_export_fields(contest_id: int, fields: list[str], db: Session = Depends(get_db)):
    """保存导出字段配置"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    contest.export_fields = fields
    contest.updated_at = datetime.utcnow()
    db.commit()
    return {"ok": True}


# ==================== 榜单相关路由 ====================

class MedalConfigRequest(BaseModel):
    mode: Literal["percent", "count"] = "percent"
    gold: int = 10
    silver: int = 20
    bronze: int = 30
    groups: dict | None = None  # 分组配置：{"大学组": {"gold": 10, "gold_max": 5, ...}}


@router.get("/{contest_id}/scoreboard")
def get_scoreboard(contest_id: int, refresh: bool = False, db: Session = Depends(get_db)):
    """从 DOMjudge 拉取榜单数据，含奖牌计算。refresh=true 重新拉取实时数据。"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    try:
        data = build_scoreboard_data(db, contest_id)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except httpx.HTTPStatusError as e:
        raise HTTPException(
            status_code=502,
            detail=f"OJ API 请求失败: {e.response.status_code} {e.response.text[:200]}",
        )
    except (httpx.ConnectError, httpx.TimeoutException) as e:
        raise HTTPException(
            status_code=502,
            detail=f"无法连接 OJ 服务器: {type(e).__name__} — 请检查 OJ 地址和网络连接",
        )

    # 应用奖牌计算（需要注入 group 信息以支持分组颁奖）
    _apply_medals_to_scoreboard(db, contest, data)

    return data


def _apply_medals_to_scoreboard(db: Session, contest: Contest, data: dict) -> None:
    """对 ``build_scoreboard_data`` 的结果原地应用奖牌 / 分组计算。

    与 ``get_scoreboard`` 路由原先的逻辑一致：在有 ``medal_config.groups`` 时先为
    每行注入 ``group`` 字段，再调用 ``calculate_medals``；最后把 ``medal_config``
    一并写回 ``data``，方便调用方序列化。

    抽成独立函数以避免 ``POST /scoreboard/fetch`` 和 ``get_scoreboard`` 之间的
    重复实现。
    """
    medal_config = contest.medal_config
    if medal_config and medal_config.get("groups"):
        # 有分组配置时，注入 group 字段到 rows
        team_ids = [r["team_id"] for r in data["rows"]]
        group_names, team_group_map = build_team_group_mapping(db, contest, team_ids)
        if group_names and any(team_group_map.values()):
            for row in data["rows"]:
                row["group"] = team_group_map.get(row["team_id"])
    data["rows"] = calculate_medals(data["rows"], medal_config)
    data["medal_config"] = medal_config


# ==================== 真实榜单拉取 + 缓存接口 ====================


@router.post("/{contest_id}/scoreboard/fetch")
def fetch_real_scoreboard(contest_id: int, db: Session = Depends(get_db)):
    """真实 OJ 拉取：一次拉取 raw scoreboard，复用于 scoreboard 与 event feed。

    流程：
    1. 拉取 raw scoreboard（仅一次）；
    2. 复用 ``build_scoreboard_data(raw=raw)`` 组装 scoreboard 响应；
    3. 复用 ``render_event_feed(raw_scoreboard=raw)`` 生成 NDJSON 文本 + warnings；
    4. ``save_draft`` 持久化到 ``draft-scoreboard.json`` / ``draft-event-feed.ndjson``。
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    try:
        raw = fetch_scoreboard_from_oj(db, contest_id, public=False)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except httpx.HTTPStatusError as e:
        raise HTTPException(
            status_code=502,
            detail=f"OJ API 请求失败: {e.response.status_code} {e.response.text[:200]}",
        )
    except (httpx.ConnectError, httpx.TimeoutException) as e:
        raise HTTPException(
            status_code=502,
            detail=f"无法连接 OJ 服务器: {type(e).__name__} — 请检查 OJ 地址和网络连接",
        )

    payload = build_scoreboard_data(db, contest_id, raw=raw)
    _apply_medals_to_scoreboard(db, contest, payload)

    rendered = render_event_feed(db, contest_id, raw_scoreboard=raw)
    warnings = list(rendered.warnings)

    save_draft(contest_id, payload, rendered.content, warnings=warnings)

    return {
        "source": "draft",
        "scoreboard": payload,
        "warnings": warnings,
    }


@router.get("/{contest_id}/scoreboard/cache")
def get_scoreboard_cache(contest_id: int):
    """读取 draft / last-good 缓存状态。"""
    return load_cache_status(contest_id)


@router.post("/{contest_id}/scoreboard/restore-last-good")
def restore_last_good(contest_id: int):
    """返回 last-good 快照；若无则返回 404。"""
    try:
        return restore_last_good_scoreboard(contest_id)
    except FileNotFoundError as e:
        raise HTTPException(status_code=404, detail="无可用的上次成功数据") from e


@router.get("/{contest_id}/scoreboard/resolver-data")
def get_resolver_data(contest_id: int, db: Session = Depends(get_db)):
    """获取 resolver（滚榜）所需的完整数据包"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    try:
        data = build_resolver_data(db, contest_id)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except httpx.HTTPStatusError as e:
        raise HTTPException(
            status_code=502,
            detail=f"OJ API 请求失败: {e.response.status_code} {e.response.text[:200]}",
        )
    except (httpx.ConnectError, httpx.TimeoutException) as e:
        raise HTTPException(
            status_code=502,
            detail=f"无法连接 OJ 服务器: {type(e).__name__} — 请检查 OJ 地址和网络连接",
        )

    return data


class ScoreboardExportRequest(BaseModel):
    medal_config: Optional[MedalConfigRequest] = None


@router.post("/{contest_id}/scoreboard/export")
def export_scoreboard(contest_id: int, data: ScoreboardExportRequest, db: Session = Depends(get_db)):
    """导出榜单为 Excel"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    try:
        scoreboard_data = build_scoreboard_data(db, contest_id)
    except ValueError as e:
        raise HTTPException(status_code=400, detail=str(e))
    except httpx.HTTPStatusError as e:
        raise HTTPException(
            status_code=502,
            detail=f"OJ API 请求失败: {e.response.status_code} {e.response.text[:200]}",
        )
    except (httpx.ConnectError, httpx.TimeoutException) as e:
        raise HTTPException(
            status_code=502,
            detail=f"无法连接 OJ 服务器: {type(e).__name__} — 请检查 OJ 地址和网络连接",
        )

    # 使用请求中的配置或比赛保存的配置
    medal_cfg = data.medal_config.model_dump() if data.medal_config else contest.medal_config
    rows_with_medals = calculate_medals(scoreboard_data["rows"], medal_cfg)

    content = export_scoreboard_excel(
        rows_with_medals, scoreboard_data["problems"], contest.name
    )

    filename = f"{contest.name}_榜单.xlsx"
    encoded_filename = quote(filename)

    return StreamingResponse(
        BytesIO(content),
        media_type="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        headers={
            "Content-Disposition": f"attachment; filename*=UTF-8''{encoded_filename}"
        },
    )


@router.put("/{contest_id}/medal-config")
def update_medal_config(contest_id: int, config: MedalConfigRequest, db: Session = Depends(get_db)):
    """保存奖牌配置"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    contest.medal_config = config.model_dump()
    contest.updated_at = datetime.utcnow()
    db.commit()
    return {"ok": True, "medal_config": contest.medal_config}


@router.get("/{contest_id}/scoreboard/xcpcio")
def get_xcpcio_data(contest_id: int, db: Session = Depends(get_db)):
    """获取 XCPCIO Board 格式的榜单数据（config + teams + runs）"""
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    return data


# ==================== Mock 数据生成 ====================


@router.post("/{contest_id}/mock-generate")
def mock_generate(contest_id: int, db: Session = Depends(get_db)):
    """生成 mock 提交数据，写入 event feed 文件，返回 mock scoreboard。"""
    from app.services.mock_contest import generate_mock_submissions
    from app.services.event_feed import write_event_feed

    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise HTTPException(status_code=404, detail="比赛不存在")

    if not contest.oj_config_id:
        raise HTTPException(status_code=400, detail="比赛未关联 OJ 实例")

    if not contest.oj_contest_id:
        raise HTTPException(status_code=400, detail="比赛未关联 OJ 比赛 ID")

    # 获取 OJ 配置和适配器
    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        raise HTTPException(status_code=400, detail="OJ 配置不存在")

    from app.services.oj_scoreboard_factory import get_scoreboard_adapter

    adapter = get_scoreboard_adapter(oj_config.oj_type)
    auth = (oj_config.username, oj_config.password)

    # 从 OJ 获取 teams 和 problems
    try:
        raw = adapter.fetch_scoreboard(
            base_url=oj_config.base_url,
            auth=auth,
            contest_id=contest.oj_contest_id,
            public=False,
        )
    except (httpx.ConnectError, httpx.TimeoutException) as e:
        raise HTTPException(
            status_code=502,
            detail=f"无法连接 OJ 服务器: {type(e).__name__}",
        )
    except httpx.HTTPStatusError as e:
        raise HTTPException(
            status_code=502,
            detail=f"OJ API 请求失败: {e.response.status_code}",
        )

    if not raw.teams:
        raise HTTPException(status_code=400, detail="比赛无队伍数据")
    if not raw.problems:
        raise HTTPException(status_code=400, detail="比赛无题目数据")

    # 获取组别信息（复用公共函数）
    group_names, team_group_map = build_team_group_mapping(
        db, contest, list(raw.teams.keys())
    )

    # 解析比赛时长
    duration_minutes = _parse_duration_to_minutes(contest.duration)
    freeze_minutes = _parse_duration_to_minutes(contest.freeze_duration)

    # 构建 teams 列表（mock_contest 需要的格式）
    mock_teams = [
        {"id": tid, "group": team_group_map.get(tid)}
        for tid in raw.teams
    ]
    mock_problems = [
        {"id": p.label, "label": p.label}
        for p in raw.problems
    ]

    # 生成 mock 提交
    submissions = generate_mock_submissions(
        teams=mock_teams,
        problems=mock_problems,
        duration_minutes=duration_minutes,
        freeze_minutes=freeze_minutes,
        seed=None,
    )

    # 计算 scoreboard
    penalty_time = contest.penalty_time or 20
    rows, problem_list = _build_mock_scoreboard(
        raw.teams, raw.problems, submissions, penalty_time, team_group_map
    )

    # 计算奖牌
    medal_config = contest.medal_config or {"mode": "percent", "gold": 10, "silver": 20, "bronze": 30}

    # 如果有分组，使用分组奖牌
    if group_names and any(team_group_map.values()):
        # 构建 groups 配置（如果 medal_config 没有 groups 字段，用默认比例）
        if "groups" not in medal_config:
            groups_cfg = {g: {"gold": 10, "silver": 20, "bronze": 30} for g in group_names}
            medal_config_with_groups = {**medal_config, "groups": groups_cfg}
        else:
            medal_config_with_groups = medal_config
        rows = calculate_medals(rows, medal_config_with_groups)
    else:
        rows = calculate_medals(rows, medal_config)

    # 生成 event feed（传入 groups、team_groups 和 mock submissions）
    if group_names:
        groups_for_feed = [
            {"id": f"group-g{i}", "name": g}
            for i, g in enumerate(group_names, 1)
        ]
        name_to_gid = {g: f"group-g{i}" for i, g in enumerate(group_names, 1)}
        team_groups_for_feed = {
            tid: name_to_gid[grp]
            for tid, grp in team_group_map.items()
            if grp
        } if any(team_group_map.values()) else None
    else:
        groups_for_feed = None
        team_groups_for_feed = None

    # 构建 awards 列表
    awards = build_grouped_awards(rows, group_names if group_names else None)

    # 将 mock submissions 转换为 SubmissionRun 格式
    from app.services.oj_scoreboard_base import SubmissionRun
    mock_submission_runs = [
        SubmissionRun(
            team_id=s["team_id"],
            problem_id=s["problem_id"],
            contest_time=s["contest_time"],
            status="correct" if s["judgement_type_id"] == "AC" else "incorrect",
            submission_id=s["submission_id"],
            judgement_type_id=s["judgement_type_id"],
            judgement_id=f"j-{s['submission_id']}",
        )
        for s in submissions
    ]

    try:
        write_event_feed(
            db=db,
            contest_id=contest_id,
            test_mode=False,
            groups=groups_for_feed,
            team_groups=team_groups_for_feed,
            awards=awards,
            mock_submissions=mock_submission_runs,
        )
    except (ValueError, Exception):
        # event feed 生成失败不阻塞返回 mock scoreboard
        pass

    scoreboard_result = {
        "rows": rows,
        "problems": problem_list,
        "contest_time": contest.duration or "5:00:00",
        "state": {
            "started": contest.start_time,
            "frozen": None,
            "ended": None,
            "finalized": None,
        },
        "medal_config": medal_config,
        "mock": True,
    }

    return scoreboard_result


def _parse_duration_to_minutes(duration: str | None) -> int:
    """将 'H:MM:SS' 或 'H:MM' 格式的时长转为分钟数。"""
    if not duration:
        return 300  # 默认 5 小时
    parts = duration.strip().split(":")
    try:
        if len(parts) >= 2:
            h = int(parts[0])
            m = int(parts[1])
            return h * 60 + m
        return 300
    except (ValueError, IndexError):
        return 300


def _build_mock_scoreboard(
    teams: dict,
    problems: list,
    submissions: list[dict],
    penalty_time: int,
    team_group_map: dict[str, str | None],
) -> tuple[list[dict], list[dict]]:
    """从 mock submissions 计算 scoreboard rows。

    Returns:
        (rows, problem_list) — rows 按 (num_solved DESC, total_time ASC) 排序并分配 rank
    """
    # 问题列表
    problem_list = [
        {"id": p.label, "label": p.label, "name": p.name}
        for p in problems
    ]
    problem_ids = [p.label for p in problems]

    # 对每个 team 计算成绩
    team_results: list[dict] = []
    for tid, team in teams.items():
        team_problems: list[dict] = []
        num_solved = 0
        total_time = 0

        for pid in problem_ids:
            # 该 team + problem 的所有提交，按时间排序
            team_prob_subs = sorted(
                [s for s in submissions if s["team_id"] == tid and s["problem_id"] == pid],
                key=lambda s: _contest_time_to_seconds(s["contest_time"]),
            )

            solved = False
            time_min = 0
            num_judged = 0
            wa_before_ac = 0

            for sub in team_prob_subs:
                if sub["judgement_type_id"] == "AC":
                    solved = True
                    num_judged = wa_before_ac + 1
                    # time 是 AC 时刻的分钟数
                    time_min = int(_contest_time_to_seconds(sub["contest_time"]) / 60)
                    break
                else:
                    wa_before_ac += 1

            if solved:
                num_solved += 1
                total_time += time_min + penalty_time * wa_before_ac
                team_problems.append({
                    "problem_id": pid,
                    "num_judged": num_judged,
                    "num_pending": 0,
                    "solved": True,
                    "time": time_min,
                    "first_to_solve": False,
                })
            else:
                num_judged = wa_before_ac
                team_problems.append({
                    "problem_id": pid,
                    "num_judged": num_judged,
                    "num_pending": 0,
                    "solved": False,
                    "time": 0,
                    "first_to_solve": False,
                })

        team_results.append({
            "team_id": tid,
            "team_name": team.name or team.display_name or tid,
            "organization": team.organization or "",
            "num_solved": num_solved,
            "total_time": total_time,
            "problems": team_problems,
            "group": team_group_map.get(tid),
            "registration_data": {},
        })

    # 标记 first_to_solve
    for pid in problem_ids:
        # 找到该题最早 AC 的 team
        earliest_time = None
        earliest_team = None
        for tr in team_results:
            for pp in tr["problems"]:
                if pp["problem_id"] == pid and pp["solved"]:
                    if earliest_time is None or pp["time"] < earliest_time:
                        earliest_time = pp["time"]
                        earliest_team = tr["team_id"]
        if earliest_team:
            for tr in team_results:
                if tr["team_id"] == earliest_team:
                    for pp in tr["problems"]:
                        if pp["problem_id"] == pid:
                            pp["first_to_solve"] = True

    # 排序：num_solved DESC, total_time ASC
    team_results.sort(key=lambda r: (-r["num_solved"], r["total_time"]))

    # 分配 rank（同分同罚时同名次）
    rank = 1
    for i, row in enumerate(team_results):
        if i > 0:
            prev = team_results[i - 1]
            if row["num_solved"] == prev["num_solved"] and row["total_time"] == prev["total_time"]:
                row["rank"] = prev["rank"]
            else:
                row["rank"] = i + 1
                rank = i + 1
        else:
            row["rank"] = 1

    return team_results, problem_list


def _contest_time_to_seconds(t: str) -> float:
    """将 H:MM:SS.000 格式转为总秒数。"""
    parts = t.split(":")
    h = int(parts[0])
    m = int(parts[1])
    sec_parts = parts[2].split(".")
    s = int(sec_parts[0])
    ms = int(sec_parts[1]) if len(sec_parts) > 1 else 0
    return h * 3600 + m * 60 + s + ms / 1000.0


# ==================== ICPC Resolver 管理 ====================


class ResolverStartRequest(BaseModel):
    speed: float = 1.0
    display: int | None = None
    test: bool = False
    single_step: bool = False
    light: bool = False
    info: bool = False
    skip_feed: bool = False  # Mock 模式下跳过 event feed 生成
    source: Literal["live", "draft", "last_good", "mock"] | None = None


@router.post("/{contest_id}/resolver/start")
def start_contest_resolver(contest_id: int, data: ResolverStartRequest, db: Session = Depends(get_db)):
    """启动 ICPC Resolver（生成 event feed 文件并启动 Resolver 进程）"""
    from app.services.resolver import start_resolver_for_contest

    options = {
        "speed": data.speed,
        "display": data.display,
        "test": data.test,
        "single_step": data.single_step,
        "light": data.light,
        "info": data.info,
    }

    source = data.source or ("mock" if data.skip_feed else "live")
    result = start_resolver_for_contest(
        db=db,
        contest_id=contest_id,
        options=options,
        skip_feed=data.skip_feed,
        source=source,
    )

    if not result["ok"]:
        raise HTTPException(status_code=500, detail=result["error"])
    return result


@router.post("/{contest_id}/resolver/stop")
def stop_contest_resolver(contest_id: int):
    """停止 ICPC Resolver"""
    from app.services.resolver import stop_resolver

    result = stop_resolver()
    if not result["ok"]:
        raise HTTPException(status_code=500, detail=result["error"])
    return result


@router.get("/{contest_id}/resolver/status")
def get_contest_resolver_status(contest_id: int):
    """获取 ICPC Resolver 运行状态"""
    from app.services.resolver import get_resolver_status

    return get_resolver_status()

