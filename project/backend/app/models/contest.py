"""比赛工作流 ORM 模型 — 机房、座位、比赛、座位分配、账号"""

from datetime import datetime
from typing import Optional

from sqlalchemy import JSON, Boolean, DateTime, ForeignKey, Integer, String, UniqueConstraint
from sqlalchemy.orm import Mapped, mapped_column, relationship

from app.database import Base


class Room(Base):
    """机房（全局资源，跨比赛复用）"""

    __tablename__ = "rooms"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    name: Mapped[str] = mapped_column(String(100), nullable=False, unique=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, nullable=False
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, onupdate=datetime.utcnow, nullable=False
    )

    seats: Mapped[list["Seat"]] = relationship(
        "Seat", back_populates="room", cascade="all, delete-orphan", order_by="Seat.sort_order"
    )


class Seat(Base):
    """座位"""

    __tablename__ = "seats"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    room_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("rooms.id", ondelete="CASCADE"), nullable=False
    )
    label: Mapped[str] = mapped_column(String(50), nullable=False)
    sort_order: Mapped[int] = mapped_column(Integer, nullable=False, default=0)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, nullable=False
    )

    room: Mapped["Room"] = relationship("Room", back_populates="seats")

    __table_args__ = (
        UniqueConstraint("room_id", "label", name="uq_room_seat_label"),
    )


# ==================== 比赛相关模型 ====================


class Contest(Base):
    """比赛"""

    __tablename__ = "contests"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    name: Mapped[str] = mapped_column(String(200), nullable=False)
    prefix: Mapped[str] = mapped_column(String(50), nullable=False)
    status: Mapped[str] = mapped_column(String(20), nullable=False, default="preparing")
    form_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("registration_forms.id", ondelete="CASCADE"), nullable=False
    )
    oj_config_id: Mapped[Optional[int]] = mapped_column(
        Integer, ForeignKey("oj_configs.id", ondelete="SET NULL"), nullable=True
    )
    oj_contest_id: Mapped[Optional[str]] = mapped_column(String(100), nullable=True)
    oj_warmup_id: Mapped[Optional[str]] = mapped_column(String(100), nullable=True)
    password_length: Mapped[int] = mapped_column(Integer, nullable=False, default=10)
    start_time: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    duration: Mapped[Optional[str]] = mapped_column(String(20), nullable=True)
    freeze_duration: Mapped[Optional[str]] = mapped_column(String(20), nullable=True)
    penalty_time: Mapped[int] = mapped_column(Integer, nullable=False, default=20)
    warmup_start_time: Mapped[Optional[str]] = mapped_column(String(50), nullable=True)
    warmup_duration: Mapped[Optional[str]] = mapped_column(String(20), nullable=True)
    is_public: Mapped[bool] = mapped_column(Boolean, nullable=False, default=True)
    export_fields: Mapped[list] = mapped_column(JSON, nullable=False, default=list)
    medal_config: Mapped[Optional[dict]] = mapped_column(JSON, nullable=True, default=None)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, nullable=False
    )
    updated_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, onupdate=datetime.utcnow, nullable=False
    )

    # Relationships
    contest_rooms: Mapped[list["ContestRoom"]] = relationship(
        "ContestRoom", back_populates="contest", cascade="all, delete-orphan"
    )
    group_mappings: Mapped[list["GroupRoomMapping"]] = relationship(
        "GroupRoomMapping", back_populates="contest", cascade="all, delete-orphan"
    )
    seat_assignments: Mapped[list["SeatAssignment"]] = relationship(
        "SeatAssignment", back_populates="contest", cascade="all, delete-orphan"
    )
    contest_accounts: Mapped[list["ContestAccount"]] = relationship(
        "ContestAccount", back_populates="contest", cascade="all, delete-orphan"
    )


class ContestRoom(Base):
    """比赛-机房关联（多对多）"""

    __tablename__ = "contest_rooms"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    contest_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("contests.id", ondelete="CASCADE"), nullable=False
    )
    room_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("rooms.id", ondelete="CASCADE"), nullable=False
    )

    contest: Mapped["Contest"] = relationship("Contest", back_populates="contest_rooms")
    room: Mapped["Room"] = relationship("Room")

    __table_args__ = (
        UniqueConstraint("contest_id", "room_id", name="uq_contest_room"),
    )


class GroupRoomMapping(Base):
    """组别-机房映射"""

    __tablename__ = "group_room_mappings"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    contest_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("contests.id", ondelete="CASCADE"), nullable=False
    )
    group_name: Mapped[str] = mapped_column(String(100), nullable=False)
    room_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("rooms.id", ondelete="CASCADE"), nullable=False
    )

    contest: Mapped["Contest"] = relationship("Contest", back_populates="group_mappings")
    room: Mapped["Room"] = relationship("Room")

    __table_args__ = (
        UniqueConstraint("contest_id", "group_name", "room_id", name="uq_contest_group_room"),
    )


class SeatAssignment(Base):
    """座位分配"""

    __tablename__ = "seat_assignments"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    contest_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("contests.id", ondelete="CASCADE"), nullable=False
    )
    registration_id: Mapped[Optional[int]] = mapped_column(
        Integer, ForeignKey("registrations.id", ondelete="SET NULL"), nullable=True
    )
    seat_id: Mapped[Optional[int]] = mapped_column(
        Integer, ForeignKey("seats.id", ondelete="SET NULL"), nullable=True
    )
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, nullable=False
    )

    contest: Mapped["Contest"] = relationship("Contest", back_populates="seat_assignments")

    __table_args__ = (
        UniqueConstraint("contest_id", "registration_id", name="uq_contest_registration"),
        UniqueConstraint("contest_id", "seat_id", name="uq_contest_seat"),
    )


class ContestAccount(Base):
    """比赛账号"""

    __tablename__ = "contest_accounts"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    contest_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("contests.id", ondelete="CASCADE"), nullable=False
    )
    registration_id: Mapped[Optional[int]] = mapped_column(
        Integer, ForeignKey("registrations.id", ondelete="SET NULL"), nullable=True
    )
    seat_assignment_id: Mapped[Optional[int]] = mapped_column(
        Integer, ForeignKey("seat_assignments.id", ondelete="SET NULL"), nullable=True
    )
    account_type: Mapped[str] = mapped_column(String(20), nullable=False, default="contest")
    username: Mapped[str] = mapped_column(String(100), nullable=False)
    password: Mapped[str] = mapped_column(String(100), nullable=False)
    display_name: Mapped[str] = mapped_column(String(200), nullable=False, default="")
    push_status: Mapped[str] = mapped_column(String(20), nullable=False, default="pending")
    push_error: Mapped[Optional[str]] = mapped_column(String(500), nullable=True)
    pushed_at: Mapped[Optional[datetime]] = mapped_column(DateTime, nullable=True)
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, nullable=False
    )

    contest: Mapped["Contest"] = relationship("Contest", back_populates="contest_accounts")

    __table_args__ = (
        UniqueConstraint("contest_id", "username", "account_type", name="uq_contest_username_type"),
    )


class ContestOjEntity(Base):
    """已推送到 OJ 的实体跟踪"""

    __tablename__ = "contest_oj_entities"

    id: Mapped[int] = mapped_column(Integer, primary_key=True, autoincrement=True)
    contest_id: Mapped[int] = mapped_column(
        Integer, ForeignKey("contests.id", ondelete="CASCADE"), nullable=False
    )
    entity_type: Mapped[str] = mapped_column(String(20), nullable=False)
    entity_id: Mapped[str] = mapped_column(String(100), nullable=False)
    entity_name: Mapped[str] = mapped_column(String(200), nullable=False, default="")
    created_at: Mapped[datetime] = mapped_column(
        DateTime, default=datetime.utcnow, nullable=False
    )
