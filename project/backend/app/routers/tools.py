"""工具 API 路由 — 列表、详情、执行、自定义页面"""

import asyncio

from fastapi import APIRouter, HTTPException
from fastapi.responses import FileResponse

from app.config import get_tools_dir
from app.services.tool_registry import tool_registry

router = APIRouter(prefix="/tools", tags=["tools"])


@router.get("")
def list_tools():
    """返回所有已注册工具列表"""
    return [t.model_dump() for t in tool_registry.get_all()]


@router.get("/{tool_id}")
def get_tool(tool_id: str):
    """返回单个工具 manifest"""
    tool = tool_registry.get(tool_id)
    if tool is None:
        raise HTTPException(status_code=404, detail=f"工具 '{tool_id}' 不存在")
    return tool.model_dump()


@router.post("/{tool_id}/execute")
async def execute_tool(tool_id: str, params: dict):
    """执行工具并返回结果"""
    if tool_registry.get(tool_id) is None:
        raise HTTPException(status_code=404, detail=f"工具 '{tool_id}' 不存在")
    result = await asyncio.to_thread(tool_registry.execute, tool_id, params)
    return result


@router.get("/{tool_id}/page")
def get_tool_page(tool_id: str):
    """返回自定义页面工具的 page.js 文件"""
    # 路径安全检查
    if ".." in tool_id:
        raise HTTPException(status_code=400, detail="非法工具 ID")

    tools_dir = get_tools_dir()
    page_file = tools_dir / tool_id / "page.js"

    if not page_file.exists():
        raise HTTPException(status_code=404, detail="该工具没有自定义页面")

    return FileResponse(str(page_file), media_type="application/javascript")
