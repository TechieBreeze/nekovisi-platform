"""生产模式静态文件服务 — serve React 构建产物 + SPA fallback"""

from pathlib import Path

from fastapi import FastAPI
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles


def setup_static_files(app: FastAPI, static_dir: Path):
    """生产模式：serve React 构建产物 + SPA fallback

    Args:
        app: FastAPI 应用实例
        static_dir: 前端构建产物目录（frontend/dist 或 _MEIPASS）
    """
    if not static_dir.exists():
        return  # 开发模式且未 build，前端由 Vite dev server 提供

    # 静态资源（带 hash 的 JS/CSS/图片），长期缓存
    assets_dir = static_dir / "assets"
    if assets_dir.exists():
        app.mount("/assets", StaticFiles(directory=str(assets_dir)), name="assets")

    # SPA fallback: 所有非 /api 的 GET 请求返回 index.html
    @app.get("/{full_path:path}")
    async def serve_spa(full_path: str):
        # 路径遍历防护
        if ".." in full_path:
            return FileResponse(
                str(static_dir / "index.html"),
                headers={"Cache-Control": "no-cache"},
            )

        file_path = static_dir / full_path
        if file_path.is_file():
            return FileResponse(str(file_path))

        # 所有未匹配路径返回 index.html（SPA 路由由前端处理）
        return FileResponse(
            str(static_dir / "index.html"),
            headers={"Cache-Control": "no-cache"},
        )
