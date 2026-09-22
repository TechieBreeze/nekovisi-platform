"""工具注册表 — 扫描、注册、执行插件工具"""

import importlib.util
import json
import sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from app.config import get_tools_dir
from app.schemas.tools import ToolManifest


class ToolRegistry:
    """管理所有已注册的工具插件"""

    def __init__(self) -> None:
        self._tools: dict[str, ToolManifest] = {}

    def scan(self) -> None:
        """扫描 data/tools/ 目录，加载所有有效 manifest.json"""
        tools_dir = get_tools_dir()
        self._tools.clear()

        for tool_dir in sorted(tools_dir.iterdir()):
            if not tool_dir.is_dir():
                continue
            manifest_path = tool_dir / "manifest.json"
            if not manifest_path.exists():
                continue
            try:
                with open(manifest_path, "r", encoding="utf-8") as f:
                    data = json.load(f)
                manifest = ToolManifest.model_validate(data)
                self._tools[manifest.id] = manifest
            except Exception as e:
                print(f"[ToolRegistry] 跳过无效工具 {tool_dir.name}: {e}")

    def get_all(self) -> list[ToolManifest]:
        """返回所有已注册工具"""
        return list(self._tools.values())

    def get(self, tool_id: str) -> ToolManifest | None:
        """按 id 获取工具 manifest"""
        return self._tools.get(tool_id)

    def execute(self, tool_id: str, params: dict) -> dict:
        """执行工具的 handler.py run() 函数，带 30 秒超时"""
        if tool_id not in self._tools:
            return {"success": False, "error": f"工具 '{tool_id}' 未注册", "outputs": []}

        try:
            handler_module = self._load_handler(tool_id)
            run_fn = getattr(handler_module, "run", None)
            if run_fn is None:
                return {"success": False, "error": "handler.py 缺少 run() 函数", "outputs": []}

            with ThreadPoolExecutor(max_workers=1) as executor:
                future = executor.submit(run_fn, params)
                result = future.result(timeout=30)
            return result
        except TimeoutError:
            return {"success": False, "error": "执行超时（30秒）", "outputs": []}
        except Exception as e:
            return {"success": False, "error": str(e), "outputs": []}

    def _load_handler(self, tool_id: str) -> object:
        """动态加载工具的 handler.py 模块"""
        tools_dir = get_tools_dir()
        handler_path = tools_dir / tool_id / "handler.py"

        # 路径安全：防止 tool_id 含 ".." 导致路径遍历
        resolved = handler_path.resolve()
        if ".." in tool_id or not str(resolved).startswith(str(tools_dir.resolve())):
            raise ValueError(f"非法工具 ID: {tool_id}")

        if not handler_path.exists():
            raise FileNotFoundError(f"handler.py 不存在: {handler_path}")

        # 清除缓存以支持热重载
        module_name = f"tool_handler_{tool_id}"
        if module_name in sys.modules:
            del sys.modules[module_name]

        spec = importlib.util.spec_from_file_location(module_name, str(handler_path))
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module


# 模块级单例
tool_registry = ToolRegistry()
