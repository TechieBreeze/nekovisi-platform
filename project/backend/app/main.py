"""FastAPI 应用入口 — lifespan 管理数据库生命周期"""

import multiprocessing
import sys
from contextlib import asynccontextmanager

from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

from app.config import IS_DEV, get_bundle_dir
from app.database import Base, engine
from app.routers import api_router
import app.models  # noqa: F401 — 确保所有模型被注册到 Base.metadata


@asynccontextmanager
async def lifespan(app: FastAPI):
    # Startup: 确保数据库表存在
    Base.metadata.create_all(bind=engine)
    # 数据库迁移：添加新列（如果不存在）
    _run_migrations()
    # 扫描并注册工具插件
    from app.services.tool_registry import tool_registry

    tool_registry.scan()
    # 恢复中断的归档清理任务
    _recover_archiving_contests()
    yield
    # Shutdown: 清理
    engine.dispose()


def _run_migrations():
    """安全地添加新列到已有表（忽略已存在的列）"""
    import sqlite3
    from app.config import get_db_path

    conn = sqlite3.connect(str(get_db_path()))
    cur = conn.cursor()
    # contests 表新增字段
    migrations = [
        ("contests", "start_time", "TEXT"),
        ("contests", "duration", "TEXT"),
        ("contests", "freeze_duration", "TEXT"),
        ("contests", "penalty_time", "INTEGER NOT NULL DEFAULT 20"),
        ("contests", "warmup_start_time", "TEXT"),
        ("contests", "warmup_duration", "TEXT"),
        ("contests", "is_public", "BOOLEAN NOT NULL DEFAULT 1"),
    ]
    for table, col, col_type in migrations:
        try:
            cur.execute(f"ALTER TABLE {table} ADD COLUMN {col} {col_type}")
        except Exception:
            pass  # 列已存在
    conn.commit()
    conn.close()


def _recover_archiving_contests():
    """启动时恢复中断的归档清理任务"""
    from app.database import SessionLocal
    from app.models.contest import Contest
    from app.services.push_task import start_cleanup_task

    db = SessionLocal()
    try:
        archiving = db.query(Contest).filter(Contest.status == "archiving").all()
        for contest in archiving:
            start_cleanup_task(contest.id, SessionLocal)
    finally:
        db.close()


app = FastAPI(title="ContestHelper", lifespan=lifespan)

# 开发模式 CORS（允许 Vite dev server）
if IS_DEV:
    app.add_middleware(
        CORSMiddleware,
        allow_origins=["http://localhost:5173"],
        allow_credentials=True,
        allow_methods=["*"],
        allow_headers=["*"],
    )

# API 路由
app.include_router(api_router, prefix="/api")

# 生产模式：serve 前端静态文件
if not IS_DEV:
    from app.static import setup_static_files

    setup_static_files(app, get_bundle_dir())

# 入口
if __name__ == "__main__":
    multiprocessing.freeze_support()
    import uvicorn

    uvicorn.run(
        "app.main:app",
        host="127.0.0.1",
        port=8765,
        reload=IS_DEV,
    )
