"""ICPC Resolver 进程管理 — 启动/停止/状态查询

改造后的版本：接收 contest_id，生成 event feed 文件，传文件路径启动 Resolver。
"""

import collections
import logging
import os
import re
import shutil
import subprocess
import threading
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Literal, Optional

from sqlalchemy.orm import Session

from app.config import get_data_dir
from app.services.event_feed import EventFeedBuildResult, write_event_feed
from app.services.scoreboard_cache import (
    prepare_event_feed_for_resolver,
    promote_draft_to_last_good,
)

logger = logging.getLogger(__name__)


@dataclass
class ResolverStatus:
    running: bool = False
    ready: bool = False
    pid: Optional[int] = None
    contest_id: Optional[int] = None
    event_feed_path: Optional[str] = None
    test_mode: bool = False
    warnings: list[str] = field(default_factory=list)
    error: Optional[str] = None
    stdout_tail: list[str] = field(default_factory=list)
    stderr_tail: list[str] = field(default_factory=list)


_process: Optional[subprocess.Popen] = None
_lock = threading.Lock()
_status = ResolverStatus()
_stdout_buffer: collections.deque = collections.deque(maxlen=50)
_stderr_buffer: collections.deque = collections.deque(maxlen=50)


def _get_resolver_dir() -> Path:
    """获取 Resolver 安装目录"""
    # 优先检查 tools/resolver（开发模式）
    dev_path = Path(__file__).parent.parent.parent / "tools" / "resolver"
    if dev_path.exists():
        return dev_path
    # 打包模式：exe 同目录下的 tools/resolver
    bundle_path = get_data_dir().parent / "tools" / "resolver"
    if bundle_path.exists():
        return bundle_path
    raise FileNotFoundError("ICPC Resolver 未找到，请确认 tools/resolver 目录存在")


def _find_java() -> tuple[str, list[str]]:
    """查找 Java 可执行文件并验证版本。

    查找顺序：PATH → JAVA_HOME → 常见 Windows 目录。
    找到后执行 java -version 解析主版本号，版本 < 17 返回错误。

    Returns:
        (java_path, warnings) — java 可执行文件路径和警告列表

    Raises:
        FileNotFoundError: 未找到 Java 或版本不满足要求
    """
    warnings: list[str] = []
    candidates: list[str] = []

    # 1. PATH
    java_in_path = shutil.which("java")
    if java_in_path:
        candidates.append(java_in_path)

    # 2. JAVA_HOME
    java_home = os.environ.get("JAVA_HOME")
    if java_home:
        java_home_bin = os.path.join(java_home, "bin", "java.exe" if os.name == "nt" else "java")
        if os.path.isfile(java_home_bin) and java_home_bin not in candidates:
            candidates.append(java_home_bin)

    # 3. 常见 Windows 目录
    if os.name == "nt":
        search_dirs = [
            r"C:\Program Files\Java",
            r"C:\Program Files\Eclipse Adoptium",
            r"C:\Program Files\Microsoft",
        ]
        for base_dir in search_dirs:
            if not os.path.isdir(base_dir):
                continue
            for d in os.listdir(base_dir):
                candidate = os.path.join(base_dir, d, "bin", "java.exe")
                if os.path.isfile(candidate) and candidate not in candidates:
                    candidates.append(candidate)

    if not candidates:
        raise FileNotFoundError("未找到 Java，请安装 Java 17+ 并确保 java 在 PATH 中")

    # 逐个检查版本
    for java_path in candidates:
        version = _get_java_major_version(java_path)
        if version is None:
            warnings.append(f"无法解析 {java_path} 的版本号，跳过")
            continue
        if version < 17:
            raise FileNotFoundError(
                f"检测到 Java {version}（{java_path}），但 ICPC Resolver 需要 Java 17+"
            )
        return java_path, warnings

    # 所有候选都无法解析版本，尝试用第一个
    warnings.append("无法确认 Java 版本，将尝试使用第一个候选路径")
    return candidates[0], warnings


def _get_java_major_version(java_path: str) -> Optional[int]:
    """执行 java -version 并解析主版本号。

    Returns:
        主版本号（如 8, 11, 17, 21），解析失败返回 None
    """
    try:
        result = subprocess.run(
            [java_path, "-version"],
            capture_output=True,
            text=True,
            timeout=10,
        )
        # java -version 输出到 stderr
        output = result.stderr + result.stdout
        # 匹配 "1.8.0_xxx" 或 "17.0.1" 或 "21" 等
        match = re.search(r'version "(\d+)(?:\.(\d+))?', output)
        if not match:
            return None
        major = int(match.group(1))
        # Java 8 及以前使用 1.x 命名
        if major == 1 and match.group(2):
            major = int(match.group(2))
        return major
    except (subprocess.TimeoutExpired, OSError):
        return None


def _stream_reader(stream, buffer: collections.deque) -> None:
    """持续读取 stream 并写入 ring buffer（在独立线程中运行）。"""
    try:
        for line in iter(stream.readline, ""):
            if not line:
                break
            buffer.append(line.rstrip("\n\r"))
    except (ValueError, OSError):
        # stream 已关闭
        pass
    finally:
        try:
            stream.close()
        except (ValueError, OSError):
            pass


def _latest_resolver_log(resolver_dir: Path) -> Path | None:
    """返回最新 Resolver 日志文件。"""
    log_dir = resolver_dir / "logs"
    if not log_dir.exists():
        return None
    logs = sorted(log_dir.glob("resolver_*.log"), key=lambda f: f.stat().st_mtime, reverse=True)
    return logs[0] if logs else None


def _resolver_log_files(resolver_dir: Path) -> list[Path]:
    """返回 Resolver logs 目录下的普通文件。"""
    log_dir = resolver_dir / "logs"
    if not log_dir.exists():
        return []
    try:
        return [path for path in log_dir.iterdir() if path.is_file()]
    except OSError:
        return []


def _snapshot_resolver_logs(resolver_dir: Path) -> set[Path]:
    """记录启动前已存在的 Resolver 日志文件。"""
    logs: set[Path] = set()
    for path in _resolver_log_files(resolver_dir):
        try:
            logs.add(path.resolve())
        except OSError:
            logs.add(path)
    return logs


def _detect_resolver_start_failure(
    resolver_dir: Path,
    process: subprocess.Popen,
    existing_logs: set[Path],
    started_after: float,
    timeout_sec: float = 5.0,
) -> str | None:
    """扫描本次启动新建/修改的日志，并检测 Resolver 是否快速退出。"""
    deadline = time.time() + timeout_sec
    error_markers = (
        "Could not load complete contest",
        "Contest is not valid",
    )
    normalized_existing = set()
    for path in existing_logs:
        try:
            normalized_existing.add(path.resolve())
        except OSError:
            normalized_existing.add(path)

    while time.time() < deadline:
        for log_file in _resolver_log_files(resolver_dir):
            try:
                resolved = log_file.resolve()
                modified_after_start = log_file.stat().st_mtime >= started_after
            except OSError:
                continue
            if resolved in normalized_existing and not modified_after_start:
                continue
            try:
                content = log_file.read_text(encoding="utf-8", errors="replace")
            except OSError:
                continue
            for marker in error_markers:
                if marker in content:
                    return f"Resolver 加载 event feed 失败：{marker}"

        if process.poll() is not None:
            return "Resolver 进程启动后立即退出"
        time.sleep(0.2)

    if process.poll() is not None:
        return "Resolver 进程启动后立即退出"
    return None


def start_resolver_for_contest(
    db: Session,
    contest_id: int,
    options: dict | None = None,
    skip_feed: bool = False,
    source: Literal["live", "draft", "last_good", "mock"] = "live",
) -> dict:
    """启动 ICPC Resolver。

    流程：
    1. 按 source 准备 event feed：live 调用 write_event_feed() 生成，draft/last_good 使用缓存，mock 使用已有文件；
       兼容旧调用时仅当 source="live" 且 skip_feed=True 才转为 mock，显式 source 优先。
    2. 查找 Java
    3. 启动 Resolver 子进程，传入 event feed 文件绝对路径

    Args:
        db: 数据库会话（仅在生成 event feed 阶段使用，不传给后台线程）
        contest_id: 本地比赛 ID
        options: {"speed": 1.0, "test": False, "display": None,
                  "single_step": False, "light": False, "info": False}
        skip_feed: 兼容旧调用；仅在 source="live" 时等价于 mock，显式 source 会覆盖该含义
        source: event feed 来源；live 生成新 feed，draft/last_good 使用缓存，mock 使用已有临时文件

    Returns:
        {"ok": True, "pid": int, "test_mode": bool, "warnings": [...], "event_feed_path": "..."}
        或 {"ok": False, "error": "..."}
    """
    global _process, _status, _stdout_buffer, _stderr_buffer

    options = options or {}
    test_mode = bool(options.get("test", False))

    with _lock:
        if _status.running and _process and _process.poll() is None:
            return {"ok": False, "error": "Resolver 已在运行中"}

    warnings: list[str] = []
    if skip_feed and source == "live":
        # 兼容旧调用：skip_feed=True 等价于 mock 来源。
        source = "mock"

    # 1. 生成 event feed（或按 source 使用已有/缓存文件）
    feed_result: EventFeedBuildResult | None = None
    if source == "mock":
        # Mock 模式：使用 mock_generate 写入的临时 event feed 文件，不晋升 last-good。
        feed_path = get_data_dir() / str(contest_id) / "resolver" / "event-feed.ndjson"
        if not feed_path.exists():
            return {"ok": False, "error": "event feed 文件不存在，请先生成 Mock 数据"}
        event_feed_path = str(feed_path.resolve())
        print(f"[Resolver] 使用已有 Mock event feed: {event_feed_path}")
    elif source in ("draft", "last_good"):
        try:
            feed_path = prepare_event_feed_for_resolver(contest_id, source)
        except FileNotFoundError as e:
            return {"ok": False, "error": str(e)}
        event_feed_path = str(feed_path.resolve())
        feed_result = EventFeedBuildResult(path=feed_path, finalized_snapshot=True)
        print(f"[Resolver] 使用 {source} 缓存 event feed: {event_feed_path}")
    else:
        try:
            print(f"[Resolver] 开始生成 event feed，contest_id={contest_id}, test_mode={test_mode}")

            # 查询 contest 对象
            from app.models.contest import Contest
            contest = db.query(Contest).filter(Contest.id == contest_id).first()
            if not contest:
                return {"ok": False, "error": "比赛不存在"}

            # 拉取 scoreboard（一次，后续传给 write_event_feed 避免重复拉取）
            from app.services.contest_scoreboard import (
                fetch_scoreboard_from_oj,
                calculate_medals,
                build_team_group_mapping,
                build_grouped_awards,
            )
            raw = fetch_scoreboard_from_oj(db, contest_id, public=False)

            # 计算分组和 awards
            group_names, team_group_map = build_team_group_mapping(
                db, contest, list(raw.teams.keys())
            )
            medal_config = contest.medal_config or {
                "mode": "percent", "gold": 10, "silver": 20, "bronze": 30
            }

            if group_names and any(team_group_map.values()):
                # 有有效分组
                rows_for_medals = [
                    {
                        "rank": r.rank,
                        "num_solved": r.num_solved,
                        "team_id": r.team_id,
                        "group": team_group_map.get(r.team_id),
                    }
                    for r in raw.rows
                ]
                # 构建 groups 配置
                if "groups" not in medal_config:
                    groups_cfg = {
                        g: {"gold": 10, "silver": 20, "bronze": 30}
                        for g in group_names
                    }
                    medal_config_with_groups = {**medal_config, "groups": groups_cfg}
                else:
                    medal_config_with_groups = medal_config
                rows_with_medal = calculate_medals(rows_for_medals, medal_config_with_groups)

                # 生成 groups/team_groups/awards
                groups_for_feed = [
                    {"id": f"group-g{i}", "name": g}
                    for i, g in enumerate(group_names, 1)
                ]
                name_to_gid = {g: f"group-g{i}" for i, g in enumerate(group_names, 1)}
                team_groups_for_feed = {
                    tid: name_to_gid[grp]
                    for tid, grp in team_group_map.items()
                    if grp
                }
                awards_for_feed = build_grouped_awards(rows_with_medal, group_names)
            else:
                # 无分组，全局 awards
                rows_for_medals = [
                    {"rank": r.rank, "num_solved": r.num_solved, "team_id": r.team_id}
                    for r in raw.rows
                ]
                rows_with_medal = calculate_medals(rows_for_medals, medal_config)
                groups_for_feed = None
                team_groups_for_feed = None
                awards_for_feed = build_grouped_awards(rows_with_medal)

            feed_result = write_event_feed(
                db, contest_id, test_mode=test_mode,
                groups=groups_for_feed,
                team_groups=team_groups_for_feed,
                awards=awards_for_feed,
                raw_scoreboard=raw,
            )
        except (ValueError, Exception) as e:
            print(f"[Resolver] 生成 event feed 失败: {e}")
            return {"ok": False, "error": f"生成 event feed 失败: {e}"}

        if feed_result.warnings:
            warnings.extend(feed_result.warnings)

        event_feed_path = str(feed_result.path.resolve()) if feed_result.path else None
        if not event_feed_path:
            print("[Resolver] event feed 文件路径为空")
            return {"ok": False, "error": "event feed 文件生成失败（路径为空）"}

        print(f"[Resolver] event feed 已生成: {event_feed_path}")

    # 2. 查找 Java
    try:
        java, java_warnings = _find_java()
        warnings.extend(java_warnings)
        print(f"[Resolver] Java 路径: {java}")
    except FileNotFoundError as e:
        print(f"[Resolver] Java 查找失败: {e}")
        return {"ok": False, "error": str(e)}

    # 3. 查找 Resolver
    try:
        resolver_dir = _get_resolver_dir()
        print(f"[Resolver] Resolver 目录: {resolver_dir}")
    except FileNotFoundError as e:
        print(f"[Resolver] Resolver 目录未找到: {e}")
        return {"ok": False, "error": str(e)}

    # 4. 构建命令
    lib_path = str(resolver_dir / "lib" / "*")
    cmd = [
        java,
        "-Xmx4096m",
        "-Dfile.encoding=UTF-8",
        "-Dsun.jnu.encoding=UTF-8",
        "-Dswt.font.name=Microsoft YaHei",
        "-cp", lib_path,
        "org.icpc.tools.resolver.Resolver",
        event_feed_path,
    ]

    # --test 只在 event feed 未 finalized 时添加（Resolver 不允许 finalized + --test 同时使用）
    # mock 模式下默认视为 finalized，不加 --test。
    if source == "mock" or feed_result is None:
        actual_test_mode = False
    else:
        actual_test_mode = test_mode and not feed_result.finalized_snapshot
        if test_mode and feed_result.finalized_snapshot:
            warnings.append("数据已 finalized，忽略 test 模式（Resolver 不允许 finalized + --test 同时使用）")
            logger.info("[Resolver] 数据已 finalized，忽略 --test 标志")

    if actual_test_mode:
        cmd.append("--test")

    if options.get("speed"):
        cmd.extend(["--speed", str(options["speed"])])
    if options.get("display"):
        cmd.extend(["--display", str(options["display"])])
    if options.get("single_step"):
        cmd.append("--singleStep")
    if options.get("light"):
        cmd.append("--light")
    if options.get("info"):
        cmd.append("--info")

    print(f"[Resolver] 启动命令: {' '.join(cmd)}")

    # 5. 启动子进程
    # 注意：Resolver 是 Java SWT GUI 应用，不能捕获 stdout/stderr，也不能用 CREATE_NEW_PROCESS_GROUP
    # 否则窗口无法正常显示。Resolver 自己会写日志到 tools/resolver/logs/ 目录。
    try:
        # 设置 ICPC_FONT 环境变量，使用支持中文的字体
        env = os.environ.copy()
        # 优先使用 Resolver 自带字体，其次 data/fonts，最后系统字体
        font_candidates = [
            str(resolver_dir / "fonts" / "msyh.ttc"),
            str(resolver_dir / "fonts" / "NotoSansSC-Regular.ttf"),
            str(get_data_dir() / "fonts" / "NotoSansSC-Regular.ttf"),
            r"C:\Windows\Fonts\msyh.ttc",
            r"C:\Windows\Fonts\simsun.ttc",
        ]
        for font_path in font_candidates:
            if os.path.isfile(font_path):
                env["ICPC_FONT"] = font_path
                print(f"[Resolver] 使用字体: {font_path}")
                break

        existing_resolver_logs = _snapshot_resolver_logs(resolver_dir)
        resolver_started_at = time.time()
        _process = subprocess.Popen(
            cmd,
            cwd=str(resolver_dir),
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            env=env,
        )

        # 重置 ring buffer（不再使用 PIPE，但保留结构以便从日志文件读取）
        _stdout_buffer = collections.deque(maxlen=50)
        _stderr_buffer = collections.deque(maxlen=50)

        with _lock:
            _status = ResolverStatus(
                running=True,
                pid=_process.pid,
                contest_id=contest_id,
                event_feed_path=event_feed_path,
                test_mode=test_mode,
                warnings=warnings,
                error=None,
            )

        # 后台线程监控日志，检测窗口就绪
        def _watch_ready():
            import time
            log_dir = resolver_dir / "logs"
            deadline = time.time() + 30  # 最多等 30 秒
            while time.time() < deadline:
                with _lock:
                    if not _status.running or _status.ready:
                        return
                try:
                    if log_dir.exists():
                        logs = sorted(log_dir.glob("resolver_*.log"), key=lambda f: f.stat().st_mtime, reverse=True)
                        if logs:
                            content = logs[0].read_text(encoding="utf-8", errors="replace")
                            if "Applying display config" in content:
                                with _lock:
                                    _status.ready = True
                                print("[Resolver] 窗口已就绪")
                                return
                except Exception:
                    pass
                time.sleep(0.5)

        threading.Thread(target=_watch_ready, daemon=True).start()

        # 后台线程监控进程退出
        def _monitor():
            global _process
            if _process:
                _process.wait()
                import time
                time.sleep(0.5)
                with _lock:
                    _status.running = False
                    if _process.returncode != 0:
                        _status.error = f"Resolver 退出，代码 {_process.returncode}"
                        logger.warning("[Resolver] 进程退出，returncode=%d", _process.returncode)
                        # 尝试读取最新日志文件获取错误信息
                        try:
                            latest = _latest_resolver_log(resolver_dir)
                            if latest:
                                lines = latest.read_text(encoding="utf-8", errors="replace").splitlines()
                                error_lines = [l for l in lines[-20:] if " E " in l or "Error" in l or "Exception" in l]
                                if error_lines:
                                    _stderr_buffer.extend(error_lines[-10:])
                                    logger.warning("[Resolver] 日志错误: %s", error_lines[-5:])
                        except Exception:
                            pass
                    else:
                        logger.info("[Resolver] 进程正常退出")

        threading.Thread(target=_monitor, daemon=True).start()

        print(f"[Resolver] 进程已启动，PID={_process.pid}")

        if source == "draft":
            load_error = _detect_resolver_start_failure(
                resolver_dir,
                _process,
                existing_resolver_logs,
                resolver_started_at - 0.5,
            )
            if load_error:
                print(f"[Resolver] draft event feed 加载失败，不晋升 last-good: {load_error}")
                warnings.append(load_error)
                with _lock:
                    _status.warnings = list(warnings)
                    _status.error = load_error
                try:
                    if _process and _process.poll() is None:
                        _process.terminate()
                        try:
                            _process.wait(timeout=3)
                        except subprocess.TimeoutExpired:
                            _process.kill()
                except Exception:
                    logger.exception("[Resolver] 终止加载失败的 Resolver 进程时出错")
                with _lock:
                    _status.running = False
                return {"ok": False, "error": load_error, "warnings": warnings}
            try:
                promote_draft_to_last_good(contest_id)
                print("[Resolver] draft 已晋升为 last-good")
            except FileNotFoundError as e:
                warnings.append(f"draft 晋升 last-good 失败：{e}")
                with _lock:
                    _status.warnings = list(warnings)

        return {
            "ok": True,
            "pid": _process.pid,
            "test_mode": test_mode,
            "warnings": warnings,
            "event_feed_path": event_feed_path,
        }

    except Exception as e:
        print(f"[Resolver] 启动子进程异常: {e}")
        import traceback
        traceback.print_exc()
        with _lock:
            _status.running = False
            _status.error = str(e)
        return {"ok": False, "error": str(e)}


def get_resolver_status() -> dict:
    """获取 Resolver 当前状态（扩展字段）。"""
    with _lock:
        return {
            "running": _status.running,
            "ready": _status.ready,
            "pid": _status.pid,
            "contest_id": _status.contest_id,
            "event_feed_path": _status.event_feed_path,
            "test_mode": _status.test_mode,
            "warnings": list(_status.warnings),
            "error": _status.error,
            "stdout_tail": list(_stdout_buffer),
            "stderr_tail": list(_stderr_buffer),
        }


def stop_resolver() -> dict:
    """停止 Resolver 进程"""
    global _process

    with _lock:
        if not _status.running or not _process:
            return {"ok": True, "message": "Resolver 未在运行"}

    try:
        _process.terminate()
        try:
            _process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            _process.kill()

        with _lock:
            _status.running = False
            _status.pid = None
            _status.error = None

        return {"ok": True}
    except Exception as e:
        return {"ok": False, "error": str(e)}