"""机房管理路由 — 机房 CRUD + 座位批量管理"""

from datetime import datetime

from fastapi import APIRouter, Depends, HTTPException
from sqlalchemy import func
from sqlalchemy.orm import Session

from app.database import get_db
from app.models.contest import Contest, ContestRoom, Room, Seat, SeatAssignment
from app.schemas.contest import (
    RoomCreate,
    RoomResponse,
    RoomUpdate,
    SeatBatchCreate,
    SeatResponse,
)

router = APIRouter(prefix="/rooms", tags=["rooms"])


def _room_to_response(room: Room) -> dict:
    """将 Room ORM 对象转为响应字典（含 seat_count）"""
    return {
        "id": room.id,
        "name": room.name,
        "seat_count": len(room.seats),
        "seats": room.seats,
        "created_at": room.created_at,
        "updated_at": room.updated_at,
    }


def generate_seat_labels(prefix: str, start: int, end: int) -> list[str]:
    """规则生成座位号列表，自动补零"""
    if end < start:
        raise ValueError("结束编号不能小于起始编号")
    count = end - start + 1
    if count > 500:
        raise ValueError("单次最多生成 500 个座位")
    width = len(str(end))
    return [f"{prefix}{str(i).zfill(width)}" for i in range(start, end + 1)]


# ==================== 机房 CRUD ====================


@router.get("/", response_model=list[RoomResponse])
def list_rooms(db: Session = Depends(get_db)):
    """列出所有机房（含座位列表）"""
    rooms = db.query(Room).order_by(Room.id).all()
    return [_room_to_response(r) for r in rooms]


@router.post("/", response_model=RoomResponse)
def create_room(data: RoomCreate, db: Session = Depends(get_db)):
    """创建机房"""
    existing = db.query(Room).filter(Room.name == data.name).first()
    if existing:
        raise HTTPException(status_code=409, detail=f"机房名称「{data.name}」已存在")
    room = Room(name=data.name, created_at=datetime.utcnow(), updated_at=datetime.utcnow())
    db.add(room)
    db.commit()
    db.refresh(room)
    return _room_to_response(room)


@router.put("/{room_id}", response_model=RoomResponse)
def update_room(room_id: int, data: RoomUpdate, db: Session = Depends(get_db)):
    """更新机房名称"""
    room = db.query(Room).filter(Room.id == room_id).first()
    if not room:
        raise HTTPException(status_code=404, detail="机房不存在")
    # 检查名称唯一性
    conflict = db.query(Room).filter(Room.name == data.name, Room.id != room_id).first()
    if conflict:
        raise HTTPException(status_code=409, detail=f"机房名称「{data.name}」已存在")
    room.name = data.name
    room.updated_at = datetime.utcnow()
    db.commit()
    db.refresh(room)
    return _room_to_response(room)


@router.delete("/{room_id}")
def delete_room(room_id: int, db: Session = Depends(get_db)):
    """删除机房（CASCADE 删除座位）。

    如果有活跃比赛（status != archived）引用该机房的座位，拒绝删除。
    """
    room = db.query(Room).filter(Room.id == room_id).first()
    if not room:
        raise HTTPException(status_code=404, detail="机房不存在")

    # 检查是否有活跃比赛引用该机房
    active_contest_refs = (
        db.query(Contest.name)
        .join(ContestRoom, ContestRoom.contest_id == Contest.id)
        .filter(
            ContestRoom.room_id == room_id,
            Contest.status != "archived",
        )
        .all()
    )
    if active_contest_refs:
        contest_names = [r[0] for r in active_contest_refs]
        raise HTTPException(
            status_code=400,
            detail=f"该机房被以下活跃比赛引用，无法删除: {', '.join(contest_names)}",
        )

    db.delete(room)
    db.commit()
    return {"ok": True}


# ==================== 座位管理 ====================


@router.post("/{room_id}/seats", response_model=list[SeatResponse])
def add_seats(room_id: int, data: SeatBatchCreate, db: Session = Depends(get_db)):
    """批量添加座位（规则生成或手动列表）"""
    room = db.query(Room).filter(Room.id == room_id).first()
    if not room:
        raise HTTPException(status_code=404, detail="机房不存在")

    # 生成标签列表
    if data.mode == "rule":
        if not data.prefix or data.start is None or data.end is None:
            raise HTTPException(status_code=400, detail="规则模式需要 prefix, start, end")
        try:
            labels = generate_seat_labels(data.prefix, data.start, data.end)
        except ValueError as e:
            raise HTTPException(status_code=400, detail=str(e))
    else:
        if not data.labels:
            raise HTTPException(status_code=400, detail="手动模式需要 labels 列表")
        labels = data.labels

    # 获取当前最大 sort_order
    max_order = db.query(func.max(Seat.sort_order)).filter(Seat.room_id == room_id).scalar() or 0

    # 检查重复标签
    existing_labels = set(
        row[0] for row in db.query(Seat.label).filter(Seat.room_id == room_id).all()
    )
    new_seats = []
    for i, label in enumerate(labels):
        if label in existing_labels:
            raise HTTPException(
                status_code=409, detail=f"座位号「{label}」在该机房中已存在"
            )
        seat = Seat(
            room_id=room_id,
            label=label,
            sort_order=max_order + i + 1,
            created_at=datetime.utcnow(),
        )
        new_seats.append(seat)
        existing_labels.add(label)

    db.add_all(new_seats)
    room.updated_at = datetime.utcnow()
    db.commit()
    for s in new_seats:
        db.refresh(s)
    return new_seats


@router.put("/{room_id}/seats", response_model=list[SeatResponse])
def replace_seats(room_id: int, data: SeatBatchCreate, db: Session = Depends(get_db)):
    """替换座位列表（全量更新：先清空再添加）"""
    room = db.query(Room).filter(Room.id == room_id).first()
    if not room:
        raise HTTPException(status_code=404, detail="机房不存在")

    # 生成标签列表
    if data.mode == "rule":
        if not data.prefix or data.start is None or data.end is None:
            raise HTTPException(status_code=400, detail="规则模式需要 prefix, start, end")
        try:
            labels = generate_seat_labels(data.prefix, data.start, data.end)
        except ValueError as e:
            raise HTTPException(status_code=400, detail=str(e))
    else:
        if not data.labels:
            raise HTTPException(status_code=400, detail="手动模式需要 labels 列表")
        labels = data.labels

    # 检查标签唯一性
    if len(set(labels)) != len(labels):
        raise HTTPException(status_code=400, detail="座位号列表中存在重复")

    # 清空现有座位
    db.query(Seat).filter(Seat.room_id == room_id).delete()

    # 创建新座位
    new_seats = []
    for i, label in enumerate(labels):
        seat = Seat(
            room_id=room_id,
            label=label,
            sort_order=i + 1,
            created_at=datetime.utcnow(),
        )
        new_seats.append(seat)

    db.add_all(new_seats)
    room.updated_at = datetime.utcnow()
    db.commit()
    for s in new_seats:
        db.refresh(s)
    return new_seats


@router.delete("/{room_id}/seats")
def clear_seats(room_id: int, db: Session = Depends(get_db)):
    """清空机房所有座位（有活跃比赛使用时拒绝）"""
    room = db.query(Room).filter(Room.id == room_id).first()
    if not room:
        raise HTTPException(status_code=404, detail="机房不存在")

    # 检查是否有活跃比赛的座位分配引用了这些座位
    seat_ids = [s.id for s in room.seats]
    if seat_ids:
        active_assignment_count = (
            db.query(SeatAssignment)
            .join(Contest, Contest.id == SeatAssignment.contest_id)
            .filter(
                SeatAssignment.seat_id.in_(seat_ids),
                Contest.status.in_(["preparing", "running"]),
            )
            .count()
        )
        if active_assignment_count > 0:
            raise HTTPException(
                status_code=409,
                detail=f"有 {active_assignment_count} 条活跃比赛的座位分配引用了这些座位，请先清除分配",
            )

    db.query(Seat).filter(Seat.room_id == room_id).delete()
    room.updated_at = datetime.utcnow()
    db.commit()
    return {"ok": True}
