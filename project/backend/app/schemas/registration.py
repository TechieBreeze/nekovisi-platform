"""报名管理 Pydantic schemas — 请求/响应数据验证"""

from datetime import datetime
from typing import Any, Literal

from pydantic import BaseModel, Field


class FieldDefSchema(BaseModel):
    """字段定义"""

    key: str = Field(..., min_length=1)
    label: str = Field(..., min_length=1)
    type: Literal["text", "textarea", "number", "select", "multiselect", "date"]
    required: bool = False
    maxLength: int | None = None
    min: float | None = None
    max: float | None = None
    options: list[str] | None = None


# --- 报名表 ---


class FormCreate(BaseModel):
    """创建报名表"""

    name: str = Field(..., min_length=1, max_length=100)
    fields: list[FieldDefSchema] = Field(..., min_length=1)


class FormUpdate(BaseModel):
    """更新报名表"""

    name: str | None = Field(None, min_length=1, max_length=100)
    fields: list[FieldDefSchema] | None = None


class FormResponse(BaseModel):
    """报名表响应"""

    id: int
    name: str
    fields: list[FieldDefSchema]
    source_groups: dict[str, str] = {}
    source_counts: dict[str, int] = {}
    created_at: datetime
    updated_at: datetime
    record_count: int = 0
    sources: list[str] = []


# --- 报名记录 ---


class RegistrationCreate(BaseModel):
    """新增报名记录"""

    data: dict[str, Any]
    source: str = ""


class RegistrationUpdate(BaseModel):
    """更新报名记录（部分更新）"""

    data: dict[str, Any]


class RegistrationResponse(BaseModel):
    """报名记录响应"""

    id: int
    form_id: int
    source: str = ""
    data: dict[str, Any]
    created_at: datetime
    updated_at: datetime


# --- 批量操作 ---


class BulkDeleteRequest(BaseModel):
    """批量删除"""

    ids: list[int] = Field(..., min_length=1)


class BulkImportRequest(BaseModel):
    """批量导入（按来源替换）"""

    source: str = Field(..., min_length=1, description="来源标识（如学校名称）")
    records: list[dict[str, Any]] = Field(..., min_length=1)


class BulkImportResponse(BaseModel):
    """批量导入结果"""

    success_count: int = 0
    error_count: int = 0
    replaced: bool = False
    old_count: int = 0
    errors: list[dict[str, Any]] = []


# --- 模板 ---


class TemplateCreate(BaseModel):
    """创建字段模板"""

    name: str = Field(..., min_length=1, max_length=100)
    fields: list[FieldDefSchema] = Field(..., min_length=1)


class TemplateResponse(BaseModel):
    """模板响应"""

    id: int
    name: str
    fields: list[FieldDefSchema]
    is_builtin: bool
    created_at: datetime
