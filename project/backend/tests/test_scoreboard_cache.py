"""scoreboard_cache 服务的单元测试 — draft / last-good 快照管理"""

import time
from pathlib import Path

import pytest

from app.services.resolver import _detect_resolver_start_failure, _snapshot_resolver_logs
from app.services.scoreboard_cache import (
    get_cache_dir,
    load_cache_status,
    load_scoreboard,
    prepare_event_feed_for_resolver,
    promote_draft_to_last_good,
    restore_last_good_scoreboard,
    save_draft,
)


class DummyProcess:
    def __init__(self, returncode=None):
        self.returncode = returncode

    def poll(self):
        return self.returncode


def _scoreboard(team_count: int = 3) -> dict:
    rows = [
        {
            "rank": i + 1,
            "team_id": f"t{i}",
            "team_name": f"T{i}",
            "organization": "Org",
            "num_solved": 0,
            "total_time": 0,
            "problems": [],
            "registration_data": {},
        }
        for i in range(team_count)
    ]
    return {
        "rows": rows,
        "problems": [],
        "contest_time": "0:00:00",
        "state": {},
        "medal_config": None,
    }


def test_save_draft_creates_files(tmp_data_dir):
    cid = 1
    result = save_draft(cid, _scoreboard(2), '{"event":"contest"}\n', warnings=["w1"])
    assert result["source"] == "draft"
    assert result["team_count"] == 2
    assert (Path(tmp_data_dir) / "1" / "resolver" / "draft-scoreboard.json").exists()
    assert (Path(tmp_data_dir) / "1" / "resolver" / "draft-event-feed.ndjson").exists()


def test_load_cache_status_reports_draft_only(tmp_data_dir):
    save_draft(1, _scoreboard(4), '{"event":"contest"}\n')
    status = load_cache_status(1)
    assert status["has_draft"] is True
    assert status["has_last_good"] is False
    assert status["current_default"] == "draft"


def test_load_cache_status_prefers_last_good(tmp_data_dir):
    save_draft(1, _scoreboard(4), '{"event":"contest"}\n')
    promote_draft_to_last_good(1)
    save_draft(1, _scoreboard(5), '{"event":"contest"}\n')
    status = load_cache_status(1)
    assert status["has_draft"] is True
    assert status["has_last_good"] is True
    assert status["current_default"] == "last_good"


def test_promote_requires_draft(tmp_data_dir):
    with pytest.raises(FileNotFoundError):
        promote_draft_to_last_good(1)


def test_promote_creates_last_good(tmp_data_dir):
    save_draft(1, _scoreboard(2), '{"event":"contest"}\n')
    promote_draft_to_last_good(1)
    status = load_cache_status(1)
    assert status["has_last_good"] is True
    last = load_scoreboard(1, "last_good")
    assert last["rows"][0]["team_id"] == "t0"


def test_restore_returns_last_good_scoreboard(tmp_data_dir):
    save_draft(1, _scoreboard(2), '{"event":"contest"}\n')
    promote_draft_to_last_good(1)
    save_draft(1, _scoreboard(3), '{"event":"contest"}\n')
    result = restore_last_good_scoreboard(1)
    assert result["has_last_good"] is True
    assert result["scoreboard"]["rows"][0]["team_id"] == "t0"


def test_restore_raises_without_last_good(tmp_data_dir):
    save_draft(1, _scoreboard(2), '{"event":"contest"}\n')
    with pytest.raises(FileNotFoundError):
        restore_last_good_scoreboard(1)


def test_prepare_event_feed_copies_draft(tmp_data_dir):
    save_draft(1, _scoreboard(2), '{"event":"contest"}\n{"event":"teams"}\n')
    target = prepare_event_feed_for_resolver(1, "draft")
    assert target.exists()
    content = target.read_text(encoding="utf-8")
    assert '{"event":"contest"}' in content
    assert '{"event":"teams"}' in content


def test_prepare_event_feed_copies_last_good(tmp_data_dir):
    save_draft(1, _scoreboard(2), '{"event":"contest"}\n')
    promote_draft_to_last_good(1)
    save_draft(1, _scoreboard(3), '{"event":"new_contest"}\n')
    target = prepare_event_feed_for_resolver(1, "last_good")
    content = target.read_text(encoding="utf-8")
    assert '{"event":"contest"}' in content
    assert '{"event":"new_contest"}' not in content


def test_meta_persists_warnings(tmp_data_dir):
    save_draft(1, _scoreboard(2), '{"event":"contest"}\n', warnings=["warning-a", "warning-b"])
    status = load_cache_status(1)
    assert status["draft"]["warnings"] == ["warning-a", "warning-b"]


def test_get_cache_dir_under_data(tmp_data_dir):
    d = get_cache_dir(1)
    assert d == Path(tmp_data_dir) / "1" / "resolver"


def test_detect_resolver_start_failure_scans_new_and_modified_logs(tmp_path):
    resolver_dir = tmp_path / "resolver"
    log_dir = resolver_dir / "logs"
    log_dir.mkdir(parents=True)
    old_log = log_dir / "resolver_old.log"
    old_log.write_text("old ok", encoding="utf-8")
    existing = _snapshot_resolver_logs(resolver_dir)

    started_after = time.time() - 0.1
    old_log.write_text("Contest is not valid", encoding="utf-8")
    error = _detect_resolver_start_failure(
        resolver_dir,
        DummyProcess(),
        existing,
        started_after,
        timeout_sec=0.1,
    )
    assert error == "Resolver 加载 event feed 失败：Contest is not valid"


def test_detect_resolver_start_failure_detects_fast_exit(tmp_path):
    resolver_dir = tmp_path / "resolver"
    (resolver_dir / "logs").mkdir(parents=True)
    error = _detect_resolver_start_failure(
        resolver_dir,
        DummyProcess(returncode=1),
        set(),
        time.time(),
        timeout_sec=0.1,
    )
    assert error == "Resolver 进程启动后立即退出"
