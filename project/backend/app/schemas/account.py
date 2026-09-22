"""账号管理 Pydantic schemas — OJ 配置、账号批次、账号"""

import re
from datetime import datetime
from typing import Optional

from pydantic import BaseModel, ConfigDict, Field, field_validator


# --- OJ 配置 ---


class OjConfigCreate(BaseModel):
    """创建 OJ 配置"""

    name: str = Field(..., min_length=1, max_length=100)
    base_url: str = Field(..., min_length=1, max_length=500)
    username: str = Field(..., min_length=1, max_length=100)
    password: str = Field(..., min_length=1, max_length=200)
    oj_type: str = Field(default="domjudge", max_length=20)

    @field_validator("base_url")
    @classmethod
    def validate_base_url(cls, v: str) -> str:
        if not v.startswith(("http://", "https://")):
            raise ValueError("base_url must start with http:// or https://")
        # 去除尾部斜杠
        return v.rstrip("/")


class OjConfigUpdate(BaseModel):
    """更新 OJ 配置"""

    name: Optional[str] = Field(None, min_length=1, max_length=100)
    base_url: Optional[str] = Field(None, min_length=1, max_length=500)
    username: Optional[str] = Field(None, min_length=1, max_length=100)
    password: Optional[str] = Field(None, min_length=1, max_length=200)
    oj_type: Optional[str] = Field(None, max_length=20)

    @field_validator("base_url")
    @classmethod
    def validate_base_url(cls, v: Optional[str]) -> Optional[str]:
        if v is not None and not v.startswith(("http://", "https://")):
            raise ValueError("base_url must start with http:// or https://")
        if v is not None:
            return v.rstrip("/")
        return v


class OjConfigResponse(BaseModel):
    """OJ 配置响应 — 不返回 password"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    name: str
    base_url: str
    username: str
    oj_type: str
    is_active: bool = False
    created_at: datetime
    updated_at: datetime


# --- 账号批次 ---


class AccountBatchResponse(BaseModel):
    """账号批次响应"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    form_id: int
    prefix: str
    password_length: int
    created_at: datetime
    account_count: int = 0
    pushed_count: int = 0
    failed_count: int = 0


# --- 账号 ---


class AccountResponse(BaseModel):
    """账号响应"""

    model_config = ConfigDict(from_attributes=True)

    id: int
    batch_id: int
    registration_id: Optional[int] = None
    username: str
    password: str
    display_name: str
    status: str
    oj_config_id: Optional[int] = None
    push_error: Optional[str] = None
    pushed_at: Optional[datetime] = None
    created_at: datetime


# --- 请求 ---


class GenerateRequest(BaseModel):
    """账号生成请求"""

    form_id: int
    prefix: str = Field(..., min_length=1, max_length=50)
    password_length: int = Field(default=10, ge=6, le=20)

    @field_validator("prefix")
    @classmethod
    def validate_prefix(cls, v: str) -> str:
        if not re.match(r"^[a-zA-Z0-9_-]+$", v):
            raise ValueError("prefix can only contain a-z, A-Z, 0-9, _ and -")
        return v


class PushRequest(BaseModel):
    """推送请求"""

    oj_config_id: int
