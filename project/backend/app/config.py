"""路径解析模块 — 统一区分开发模式和 PyInstaller 打包模式的路径策略"""

import os
import sys
from pathlib import Path


def get_app_root() -> Path:
    """应用根目录：打包后=exe所在目录，开发时=项目根目录"""
    if getattr(sys, "frozen", False):
        # PyInstaller 打包后
        return Path(sys.executable).parent
    else:
        # 开发模式：backend/app/config.py → 上两级 = 项目根 (ContestHelper/)
        return Path(__file__).resolve().parent.parent.parent


def get_bundle_dir() -> Path:
    """Bundle 资源目录（只读，前端静态文件在这里）"""
    if getattr(sys, "frozen", False):
        return Path(sys._MEIPASS)
    else:
        # 开发模式：前端 build 产物在 frontend/dist
        return get_app_root() / "frontend" / "dist"


def get_data_dir() -> Path:
    """数据目录（可写，用户数据在这里）"""
    data_dir = Path(os.environ.get("CONTESTHELPER_DATA_DIR", get_app_root() / "data"))
    data_dir.mkdir(exist_ok=True, parents=True)
    return data_dir


def get_db_path() -> Path:
    """SQLite 数据库文件路径"""
    return get_data_dir() / "db.sqlite"


def get_tools_dir() -> Path:
    """工具插件目录"""
    tools_dir = get_data_dir() / "tools"
    tools_dir.mkdir(exist_ok=True)
    return tools_dir


def get_files_dir() -> Path:
    """资料文件目录"""
    files_dir = get_data_dir() / "files"
    files_dir.mkdir(exist_ok=True)
    return files_dir


# 是否开发模式
IS_DEV = not getattr(sys, "frozen", False)
