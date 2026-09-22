"""推送任务后台管理 — 用线程池执行推送，前端轮询状态"""

import threading
from dataclasses import dataclass, field
from datetime import datetime
from typing import Optional


@dataclass
class PushTaskStatus:
    """推送任务状态"""

    contest_id: int
    account_type: str
    status: str = "idle"  # idle / running / completed / failed
    total: int = 0
    success: int = 0
    failed: int = 0
    errors: list[str] = field(default_factory=list)
    started_at: Optional[str] = None
    finished_at: Optional[str] = None


@dataclass
class CleanupTaskStatus:
    """归档清理任务状态"""

    contest_id: int
    status: str = "idle"  # idle / running / completed / failed
    deleted: int = 0
    failed: int = 0
    errors: list[str] = field(default_factory=list)
    started_at: Optional[str] = None
    finished_at: Optional[str] = None


# 全局任务状态存储
_tasks: dict[str, PushTaskStatus] = {}
_cleanup_tasks: dict[int, CleanupTaskStatus] = {}
_lock = threading.Lock()


def _task_key(contest_id: int, account_type: str) -> str:
    return f"{contest_id}:{account_type}"


def get_push_status(contest_id: int, account_type: str) -> PushTaskStatus:
    """获取推送任务状态"""
    key = _task_key(contest_id, account_type)
    with _lock:
        if key not in _tasks:
            _tasks[key] = PushTaskStatus(contest_id=contest_id, account_type=account_type)
        return _tasks[key]


def start_push_task(contest_id: int, account_type: str, db_session_factory, force: bool = False) -> bool:
    """启动后台推送任务。如果已在运行则返回 False。"""
    key = _task_key(contest_id, account_type)
    with _lock:
        if key in _tasks and _tasks[key].status == "running":
            return False  # 已在运行
        _tasks[key] = PushTaskStatus(
            contest_id=contest_id,
            account_type=account_type,
            status="running",
            started_at=datetime.utcnow().isoformat(),
        )

    # 在后台线程执行
    thread = threading.Thread(
        target=_run_push,
        args=(contest_id, account_type, db_session_factory, key, force),
        daemon=True,
    )
    thread.start()
    return True


def _run_push(contest_id: int, account_type: str, db_session_factory, key: str, force: bool = False):
    """后台线程执行推送

    注意：当前直接调用 push_contest_to_domjudge，未来推送适配器重构完成后，
    此处应改为通过工厂获取适配器，调用统一的 push_contest_to_oj() 函数。
    push_task.py 本身的任务调度逻辑（线程管理、进度回调、状态跟踪）是 OJ 无关的。
    """
    from app.services.contest_push import push_contest_to_domjudge
    from app.models.contest import Contest

    def progress_callback(success: int, failed: int, total: int, errors: list[str]):
        """推送过程中实时更新进度"""
        with _lock:
            task = _tasks[key]
            task.success = success
            task.failed = failed
            task.total = total
            task.errors = errors[-10:]  # 只保留最近10条

    try:
        db = db_session_factory()
        try:
            if account_type == "all":
                # 推送正赛 + 热身赛，累加进度
                contest = db.query(Contest).filter(Contest.id == contest_id).first()
                combined = {"success": 0, "failed": 0, "errors": []}
                offset = {"success": 0, "failed": 0}

                # 预计算总数
                from app.models.contest import ContestAccount as CA
                total_pending = db.query(CA).filter(
                    CA.contest_id == contest_id,
                    CA.push_status.in_(["pending", "failed", "pushing"]),
                ).count()
                with _lock:
                    _tasks[key].total = total_pending

                def combined_progress_cb(success: int, failed: int, total: int, errors: list[str]):
                    with _lock:
                        task = _tasks[key]
                        task.success = offset["success"] + success
                        task.failed = offset["failed"] + failed
                        task.total = total_pending
                        task.errors = errors[-10:]

                # 正赛
                try:
                    result = push_contest_to_domjudge(
                        db, contest_id, account_type="contest", force=force, progress_cb=combined_progress_cb
                    )
                    combined["success"] += result.get("success", 0)
                    combined["failed"] += result.get("failed", 0)
                    combined["errors"].extend(result.get("errors", []))
                except Exception as e:
                    combined["errors"].append(f"正赛推送异常: {str(e)[:100]}")
                offset["success"] = combined["success"]
                offset["failed"] = combined["failed"]

                # 热身赛（仅当配置了 oj_warmup_id）
                if contest and contest.oj_warmup_id:
                    try:
                        result = push_contest_to_domjudge(
                            db, contest_id, account_type="warmup", force=force, progress_cb=combined_progress_cb
                        )
                        combined["success"] += result.get("success", 0)
                        combined["failed"] += result.get("failed", 0)
                        combined["errors"].extend(result.get("errors", []))
                    except Exception as e:
                        combined["errors"].append(f"热身赛推送异常: {str(e)[:100]}")

                result = combined
            else:
                result = push_contest_to_domjudge(
                    db, contest_id, account_type=account_type, force=force, progress_cb=progress_callback
                )

            with _lock:
                task = _tasks[key]
                task.status = "completed"
                task.success = result.get("success", 0)
                task.failed = result.get("failed", 0)
                task.errors = result.get("errors", [])
                task.total = task.success + task.failed
                task.finished_at = datetime.utcnow().isoformat()
        finally:
            db.close()
    except Exception as e:
        with _lock:
            task = _tasks[key]
            task.status = "failed"
            task.errors = [str(e)]
            task.finished_at = datetime.utcnow().isoformat()


# ==================== 归档清理任务 ====================


def get_cleanup_status(contest_id: int) -> CleanupTaskStatus:
    """获取归档清理任务状态"""
    with _lock:
        if contest_id not in _cleanup_tasks:
            _cleanup_tasks[contest_id] = CleanupTaskStatus(contest_id=contest_id)
        return _cleanup_tasks[contest_id]


def start_cleanup_task(contest_id: int, db_session_factory) -> bool:
    """启动后台归档清理任务。如果已在运行则返回 False。"""
    with _lock:
        if contest_id in _cleanup_tasks and _cleanup_tasks[contest_id].status == "running":
            return False
        _cleanup_tasks[contest_id] = CleanupTaskStatus(
            contest_id=contest_id,
            status="running",
            started_at=datetime.utcnow().isoformat(),
        )

    thread = threading.Thread(
        target=_run_cleanup,
        args=(contest_id, db_session_factory),
        daemon=True,
    )
    thread.start()
    return True


def _run_cleanup(contest_id: int, db_session_factory):
    """后台线程执行归档清理"""
    from app.services.contest_push import cleanup_contest_entities
    from app.models.contest import Contest

    try:
        db = db_session_factory()
        try:
            result = cleanup_contest_entities(db, contest_id)

            # 清理完成，将比赛状态改为 archived
            contest = db.query(Contest).filter(Contest.id == contest_id).first()
            if contest:
                contest.status = "archived"
                contest.updated_at = datetime.utcnow()
                db.commit()

            with _lock:
                task = _cleanup_tasks[contest_id]
                task.status = "completed"
                task.deleted = result.get("deleted", 0)
                task.failed = result.get("failed", 0)
                task.errors = result.get("errors", [])
                task.finished_at = datetime.utcnow().isoformat()
        finally:
            db.close()
    except Exception as e:
        # 清理失败，回退状态为 finished
        try:
            db = db_session_factory()
            contest = db.query(Contest).filter(Contest.id == contest_id).first()
            if contest and contest.status == "archiving":
                contest.status = "finished"
                contest.updated_at = datetime.utcnow()
                db.commit()
            db.close()
        except Exception:
            pass

        with _lock:
            task = _cleanup_tasks[contest_id]
            task.status = "failed"
            task.errors = [str(e)]
            task.finished_at = datetime.utcnow().isoformat()
