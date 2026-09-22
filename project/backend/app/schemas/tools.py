"""工具 manifest 的 Pydantic 数据模型"""

from typing import Any, Literal

from pydantic import BaseModel


class ManifestInput(BaseModel):
    """工具输入字段定义"""

    name: str
    type: Literal["text", "number", "select", "file", "checkbox", "textarea"]
    label: str
    required: bool = False
    default: Any = None
    placeholder: str | None = None
    description: str | None = None
    min: float | None = None
    max: float | None = None
    options: list[dict[str, str]] | None = None
    accept: str | None = None
    rows: int | None = None


class ManifestOutput(BaseModel):
    """工具输出类型定义"""

    type: Literal["table", "download", "text", "chart"]
    filename: str | None = None


class ToolManifest(BaseModel):
    """工具 manifest 完整定义"""

    id: str
    name: str
    description: str = ""
    version: str = "1.0.0"
    category: str = "未分类"
    icon: str = "wrench"
    type: Literal["declarative", "custom-page"] = "declarative"
    inputs: list[ManifestInput] = []
    outputs: list[ManifestOutput] = []
