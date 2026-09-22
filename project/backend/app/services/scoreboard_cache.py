"""榜单快照缓存服务 — draft / last-good 分离。

只持久化真实 OJ 拉取数据；Mock 数据由调用方在内存中处理，不进入此服务。
"""

from __future__ import annotations

import json
import os
import shutil
from dataclasses import asdict, dataclass, field
from datetime import datetime
from pathlib import Path
from typing import Literal

from app import config as _app_config

DRAFT_SCOREBOARD = "draft-scoreboard.json"
DRAFT_EVENT_FEED = "draft-event-feed.ndjson"
LAST_GOOD_SCOREBOARD = "last-good-scoreboard.json"
LAST_GOOD_EVENT_FEED = "last-good-event-feed.ndjson"
RESOLVER_EVENT_FEED = "event-feed.ndjson"
META_FILE = "scoreboard-cache-meta.json"

Source = Literal["draft", "last_good"]


@dataclass
class CacheEntryMeta:
    source: Literal["oj"] = "oj"
    created_at: str = ""
    team_count: int = 0
    problem_count: int = 0
    warnings: list[str] = field(default_factory=list)

    def to_dict(self) -> dict:
        return asdict(self)


def get_cache_dir(contest_id: int) -> Path:
    """获取比赛快照缓存目录。"""
    d = Path(_app_config.get_app_root()) / str(contest_id) / "resolver"
    d.mkdir(parents=True, exist_ok=True)
    return d


def _meta_path(contest_id: int) -> Path:
    return get_cache_dir(contest_id) / META_FILE


def _read_meta(contest_id: int) -> dict:
    p = _meta_path(contest_id)
    if not p.exists():
        return {"draft": None, "last_good": None}
    try:
        return json.loads(p.read_text(encoding="utf-8"))
    except json.JSONDecodeError:
        return {"draft": None, "last_good": None}


def _write_meta(contest_id: int, meta: dict) -> None:
    _atomic_write_text(_meta_path(contest_id), json.dumps(meta, ensure_ascii=False, indent=2))


def _atomic_write_text(target: Path, content: str) -> None:
    """把文本写入 target 同目录下的临时文件，再 os.replace 原子重命名。"""
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_name(target.name + ".tmp")
    try:
        tmp.write_text(content, encoding="utf-8")
        os.replace(tmp, target)
    finally:
        if tmp.exists():
            try:
                tmp.unlink()
            except OSError:
                pass


def _scoreboard_paths(contest_id: int) -> dict[str, Path]:
    d = get_cache_dir(contest_id)
    return {
        DRAFT_SCOREBOARD: d / DRAFT_SCOREBOARD,
        DRAFT_EVENT_FEED: d / DRAFT_EVENT_FEED,
        LAST_GOOD_SCOREBOARD: d / LAST_GOOD_SCOREBOARD,
        LAST_GOOD_EVENT_FEED: d / LAST_GOOD_EVENT_FEED,
        RESOLVER_EVENT_FEED: d / RESOLVER_EVENT_FEED,
    }


def _build_meta(scoreboard: dict, warnings: list[str] | None) -> CacheEntryMeta:
    return CacheEntryMeta(
        source="oj",
        created_at=datetime.now().astimezone().isoformat(timespec="seconds"),
        team_count=len(scoreboard.get("rows", [])),
        problem_count=len(scoreboard.get("problems", [])),
        warnings=list(warnings or []),
    )


def save_draft(
    contest_id: int,
    scoreboard: dict,
    event_feed_content: str,
    warnings: list[str] | None = None,
) -> dict:
    """保存新拉取的真实榜单为 draft；同时更新 meta。"""
    paths = _scoreboard_paths(contest_id)
    _atomic_write_text(
        paths[DRAFT_SCOREBOARD], json.dumps(scoreboard, ensure_ascii=False, indent=2)
    )
    _atomic_write_text(paths[DRAFT_EVENT_FEED], event_feed_content)
    meta = _read_meta(contest_id)
    meta["draft"] = _build_meta(scoreboard, warnings).to_dict()
    _write_meta(contest_id, meta)
    return {**(meta["draft"] or {}), "source": "draft"}


def load_scoreboard(contest_id: int, source: Source) -> dict:
    """读取 draft 或 last-good scoreboard。"""
    paths = _scoreboard_paths(contest_id)
    fname = DRAFT_SCOREBOARD if source == "draft" else LAST_GOOD_SCOREBOARD
    p = paths[fname]
    if not p.exists():
        raise FileNotFoundError(f"No cached scoreboard for source={source}")
    return json.loads(p.read_text(encoding="utf-8"))


def load_cache_status(contest_id: int) -> dict:
    paths = _scoreboard_paths(contest_id)
    meta = _read_meta(contest_id)
    has_draft = paths[DRAFT_SCOREBOARD].exists()
    has_last_good = paths[LAST_GOOD_SCOREBOARD].exists()
    if has_last_good:
        current_default: str = "last_good"
    elif has_draft:
        current_default = "draft"
    else:
        current_default = "none"
    scoreboard: dict | None = None
    if current_default == "last_good":
        try:
            scoreboard = load_scoreboard(contest_id, "last_good")
        except FileNotFoundError:
            scoreboard = None
    elif current_default == "draft":
        try:
            scoreboard = load_scoreboard(contest_id, "draft")
        except FileNotFoundError:
            scoreboard = None
    return {
        "has_draft": has_draft,
        "has_last_good": has_last_good,
        "current_default": current_default,
        "draft": meta.get("draft"),
        "last_good": meta.get("last_good"),
        "scoreboard": scoreboard,
    }


def prepare_event_feed_for_resolver(contest_id: int, source: Source) -> Path:
    """把 draft 或 last-good event feed 复制为 Resolver 启动用的 event-feed.ndjson。"""
    paths = _scoreboard_paths(contest_id)
    src_name = DRAFT_EVENT_FEED if source == "draft" else LAST_GOOD_EVENT_FEED
    src = paths[src_name]
    if not src.exists():
        raise FileNotFoundError(f"No cached event feed for source={source}")
    target = paths[RESOLVER_EVENT_FEED]
    # 目标文件可能正被 Resolver 读取；写到临时文件再原子替换
    tmp = target.with_name(target.name + ".tmp")
    shutil.copyfile(src, tmp)
    os.replace(tmp, target)
    return target


def promote_draft_to_last_good(contest_id: int) -> dict:
    """晋升 draft 为 last-good。仅在 draft 存在时执行。"""
    paths = _scoreboard_paths(contest_id)
    if not paths[DRAFT_SCOREBOARD].exists() or not paths[DRAFT_EVENT_FEED].exists():
        raise FileNotFoundError("No draft to promote")
    shutil.copyfile(paths[DRAFT_SCOREBOARD], paths[LAST_GOOD_SCOREBOARD])
    shutil.copyfile(paths[DRAFT_EVENT_FEED], paths[LAST_GOOD_EVENT_FEED])
    meta = _read_meta(contest_id)
    meta["last_good"] = meta.get("draft")
    _write_meta(contest_id, meta)
    return {"promoted": True, "last_good": meta.get("last_good")}


def restore_last_good_scoreboard(contest_id: int) -> dict:
    """恢复 last-good 快照，返回 scoreboard 数据。"""
    paths = _scoreboard_paths(contest_id)
    if not paths[LAST_GOOD_SCOREBOARD].exists():
        raise FileNotFoundError("No last-good snapshot to restore")
    return {
        "has_last_good": True,
        "scoreboard": load_scoreboard(contest_id, "last_good"),
    }
