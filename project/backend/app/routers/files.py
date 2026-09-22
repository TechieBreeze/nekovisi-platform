"""文件管理 API 路由 — 浏览/上传/创建文件夹/重命名/删除/预览/下载"""

import os
import shutil

from fastapi import APIRouter, HTTPException, UploadFile, File, Form, Query
from fastapi.responses import FileResponse
from pathlib import Path
from pydantic import BaseModel

from app.config import get_files_dir

router = APIRouter(prefix="/files", tags=["files"])


# --- Pydantic Models ---


class FileNode(BaseModel):
    name: str
    path: str
    is_dir: bool
    size: int | None = None
    children: list["FileNode"] | None = None


class CreateFolderRequest(BaseModel):
    path: str = ""
    name: str


class RenameRequest(BaseModel):
    path: str
    new_name: str


# --- Security ---


def safe_resolve(base_dir: Path, relative_path: str) -> Path:
    """安全解析路径，防止路径遍历"""
    if "\x00" in relative_path:
        raise HTTPException(status_code=400, detail="非法路径")
    resolved = (base_dir / relative_path).resolve()
    if not str(resolved).startswith(str(base_dir.resolve())):
        raise HTTPException(status_code=400, detail="非法路径")
    return resolved


# --- Helpers ---


def _format_size(size: int) -> int:
    """返回文件大小（字节）"""
    return size


def _scan_dir(base_dir: Path, current_dir: Path) -> list[FileNode]:
    """递归扫描目录，返回 FileNode 列表"""
    nodes: list[FileNode] = []
    try:
        entries = sorted(current_dir.iterdir(), key=lambda e: (not e.is_dir(), e.name.lower()))
    except PermissionError:
        return nodes

    for entry in entries:
        relative = str(entry.relative_to(base_dir)).replace("\\", "/")
        if entry.is_dir():
            children = _scan_dir(base_dir, entry)
            nodes.append(FileNode(
                name=entry.name,
                path=relative,
                is_dir=True,
                children=children,
            ))
        else:
            nodes.append(FileNode(
                name=entry.name,
                path=relative,
                is_dir=False,
                size=entry.stat().st_size,
            ))
    return nodes


def _get_media_type(filename: str) -> str:
    """根据文件扩展名返回 MIME 类型"""
    ext = filename.rsplit(".", 1)[-1].lower() if "." in filename else ""
    media_types = {
        "pdf": "application/pdf",
        "png": "image/png",
        "jpg": "image/jpeg",
        "jpeg": "image/jpeg",
        "gif": "image/gif",
        "webp": "image/webp",
        "svg": "image/svg+xml",
        "md": "text/plain; charset=utf-8",
        "markdown": "text/plain; charset=utf-8",
        "txt": "text/plain; charset=utf-8",
        "json": "application/json",
        "html": "text/html",
        "css": "text/css",
        "js": "text/javascript",
    }
    return media_types.get(ext, "application/octet-stream")


# --- Endpoints ---


@router.get("/tree")
def get_file_tree() -> list[FileNode]:
    """递归扫描 files 目录，返回目录树"""
    files_dir = get_files_dir()
    return _scan_dir(files_dir, files_dir)


@router.post("/upload")
def upload_file(
    file: UploadFile = File(...),
    path: str = Form(default=""),
):
    """上传文件到指定路径"""
    files_dir = get_files_dir()
    target_dir = safe_resolve(files_dir, path) if path else files_dir
    if not target_dir.exists():
        target_dir.mkdir(parents=True, exist_ok=True)
    if not target_dir.is_dir():
        raise HTTPException(status_code=400, detail="目标路径不是文件夹")

    file_path = target_dir / file.filename
    with open(file_path, "wb") as f:
        shutil.copyfileobj(file.file, f)

    return {"name": file.filename, "size": file_path.stat().st_size}


@router.post("/folder")
def create_folder(req: CreateFolderRequest):
    """创建文件夹"""
    if not req.name or any(c in req.name for c in ["/", "\\", ".."]):
        raise HTTPException(status_code=400, detail="文件夹名称不合法")

    files_dir = get_files_dir()
    parent = safe_resolve(files_dir, req.path) if req.path else files_dir
    folder_path = parent / req.name

    if folder_path.exists():
        raise HTTPException(status_code=400, detail="文件夹已存在")

    folder_path.mkdir(parents=True, exist_ok=True)
    return {"name": req.name, "path": str(folder_path.relative_to(files_dir)).replace("\\", "/")}


@router.put("/rename")
def rename_file(req: RenameRequest):
    """重命名文件或文件夹"""
    if not req.new_name or any(c in req.new_name for c in ["/", "\\", ".."]):
        raise HTTPException(status_code=400, detail="新名称不合法")

    files_dir = get_files_dir()
    target = safe_resolve(files_dir, req.path)

    if not target.exists():
        raise HTTPException(status_code=404, detail="文件不存在")

    new_path = target.parent / req.new_name
    if new_path.exists():
        raise HTTPException(status_code=400, detail="目标名称已存在")

    target.rename(new_path)
    return {"name": req.new_name, "path": str(new_path.relative_to(files_dir)).replace("\\", "/")}


@router.delete("/delete")
def delete_file(path: str = Query(...)):
    """删除文件或文件夹"""
    files_dir = get_files_dir()
    target = safe_resolve(files_dir, path)

    if not target.exists():
        raise HTTPException(status_code=404, detail="文件不存在")

    if target.is_dir():
        shutil.rmtree(target)
    else:
        os.remove(target)

    return {"deleted": path}


@router.get("/preview/{file_path:path}")
def preview_file(file_path: str):
    """预览文件（根据类型返回对应 media_type）"""
    files_dir = get_files_dir()
    target = safe_resolve(files_dir, file_path)

    if not target.exists() or not target.is_file():
        raise HTTPException(status_code=404, detail="文件不存在")

    media_type = _get_media_type(target.name)
    return FileResponse(path=str(target), media_type=media_type)


@router.get("/download/{file_path:path}")
def download_file(file_path: str):
    """下载文件（带 Content-Disposition: attachment）"""
    files_dir = get_files_dir()
    target = safe_resolve(files_dir, file_path)

    if not target.exists() or not target.is_file():
        raise HTTPException(status_code=404, detail="文件不存在")

    return FileResponse(
        path=str(target),
        filename=target.name,
        media_type="application/octet-stream",
    )
