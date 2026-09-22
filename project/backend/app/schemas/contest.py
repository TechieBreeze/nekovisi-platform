"""比赛工作流 Pydantic schemas — 机房、座位、比赛"""

from datetime import datetime
from typing import Literal, Optional

from pydantic import BaseModel, ConfigDict, Field, field_validator


# --- 机房 ---


class RoomCreate(BaseModel):
    """创建机房"""

    name: str = Field(..., min_length=1, max_length=100)


class RoomUpdate(BaseModel):
    """更新机房"""

    name: str = Field(..., min_length=1, max_length=100)


# --- 座位 ---


class SeatBatchCreate(BaseModel):
    """批量创建座位 — 支持规则生成和手动列表"""

    mode: Literal["rule", "manual"]
    # 规则模式
    prefix: Optional[str] = Field(None, max_length=50)
    start: Optional[int] = Field(None, ge=0)
    end: Optional[int] = Field(None, ge=0)
    # 手动模式
    labels: Optional[list[str]] = None

    @field_validator("labels")
    @classmethod
    def validate_labels(cls, v: Optional[list[str]]) -> Optional[list[str]]:
        if v is not None:
            if len(v) > 500:
                raise ValueError("单次最多添加 500 个座位")
            for label in v:
                if not label or len(label) > 50:
                    raise ValueError("座位号长度必须在 1-50 字符之间")
        return v


class SeatResponse(BaseModel):
    """座位响应"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    room_id: int
    label: str
    sort_order: int


class RoomResponse(BaseModel):
    """机房响应"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    seat_count: int = 0
    seats: list[SeatResponse] = []
    created_at: datetime
    updated_at: datetime


# --- 比赛 ---


class ContestCreate(BaseModel):
    """创建比赛"""

    name: str = Field(..., min_length=1, max_length=200)
    prefix: str = Field(..., min_length=1, max_length=50, pattern=r"^[a-zA-Z0-9_-]+$")
    form_id: int
    oj_config_id: int | None = None
    oj_contest_id: str | None = None
    oj_warmup_id: str | None = None
    password_length: int = Field(default=10, ge=6, le=20)
    room_ids: list[int] = []
    start_time: str | None = None
    duration: str | None = None
    freeze_duration: str | None = None
    penalty_time: int = Field(default=20, ge=0)
    warmup_start_time: str | None = None
    warmup_duration: str | None = None
    is_public: bool = True


class ContestUpdate(BaseModel):
    """更新比赛基本信息"""

    name: str | None = Field(None, min_length=1, max_length=200)
    prefix: str | None = Field(None, min_length=1, max_length=50, pattern=r"^[a-zA-Z0-9_-]+$")
    oj_config_id: int | None = None
    oj_contest_id: str | None = None
    oj_warmup_id: str | None = None
    password_length: int | None = Field(None, ge=6, le=20)
    start_time: str | None = None
    duration: str | None = None
    freeze_duration: str | None = None
    penalty_time: int | None = Field(None, ge=0)
    warmup_start_time: str | None = None
    warmup_duration: str | None = None
    is_public: bool | None = None


class ContestStatusUpdate(BaseModel):
    """更新比赛状态"""

    status: Literal["preparing", "running", "finished", "archiving", "archived"]


class GroupRoomMappingItem(BaseModel):
    """单个组别映射"""

    group_name: str = Field(..., min_length=1, max_length=100)
    room_ids: list[int]


class GroupRoomMappingUpdate(BaseModel):
    """更新组别映射（全量替换）"""

    mappings: list[GroupRoomMappingItem]


class ContestResponse(BaseModel):
    """比赛详情响应"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    prefix: str
    status: str
    form_id: int
    oj_config_id: int | None
    oj_contest_id: str | None = None
    oj_warmup_id: str | None = None
    password_length: int
    start_time: str | None = None
    duration: str | None = None
    freeze_duration: str | None = None
    penalty_time: int = 20
    warmup_start_time: str | None = None
    warmup_duration: str | None = None
    is_public: bool = True
    export_fields: list[str]
    medal_config: dict | None = None
    room_ids: list[int]
    group_mappings: list[dict]
    registration_count: int
    assigned_count: int
    account_count: int
    created_at: datetime
    updated_at: datetime


class ContestListItem(BaseModel):
    """比赛列表项"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    status: str
    form_name: str
    registration_count: int
    created_at: datetime


# --- 座位分配 ---


class SeatAssignmentItem(BaseModel):
    """单条座位分配"""

    id: int
    seat_id: int
    seat_label: str
    room_id: int
    room_name: str
    registration_id: int
    registration_data: dict


class RoomAssignmentGroup(BaseModel):
    """按机房分组的座位分配"""

    room_id: int
    room_name: str
    total_seats: int
    assigned_count: int
    assignments: list[SeatAssignmentItem]


class SeatAssignmentsResponse(BaseModel):
    """座位分配结果（按机房分组）"""

    rooms: list[RoomAssignmentGroup]
    unassigned_count: int


class AssignSeatsResult(BaseModel):
    """分配操作结果"""

    assigned_count: int
    errors: list[str]


# --- 账号 ---


class ContestAccountResponse(BaseModel):
    """比赛账号响应"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    account_type: str = "contest"
    username: str
    password: str
    display_name: str
    seat_label: str | None = None
    room_name: str | None = None
    registration_data: dict = {}
    push_status: str
    push_error: str | None = None
    pushed_at: datetime | None = None
