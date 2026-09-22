"""Event Feed 生成服务 — 生成 ICPC Contest API 标准的 NDJSON event feed 文件

从 OJ 适配器拉取数据，生成 Resolver 可读的 NDJSON event feed。
输出路径：data/{contest_id}/resolver/event-feed.ndjson
"""

import hashlib
import json
import re
from dataclasses import dataclass, field
from datetime import datetime, timedelta, timezone
from pathlib import Path

from sqlalchemy.orm import Session

from app.config import get_data_dir
from app.models.account import OjConfig
from app.models.contest import Contest
from app.services.oj_scoreboard_base import RawScoreboardData, SubmissionRun
from app.services.oj_scoreboard_factory import get_scoreboard_adapter


# ==================== 数据结构 ====================


@dataclass
class EventFeedBuildResult:
    path: Path | None = None
    content: str = ""
    warnings: list[str] = field(default_factory=list)
    test_mode: bool = False
    finalized_snapshot: bool = False
    finalized_source: str = ""  # "oj_state" | "user_confirmed_snapshot" | "test_only"
    discarded_unjudged_count: int = 0


@dataclass
class RenderResult:
    """render_event_feed 的轻量返回类型：仅返回生成的文本与派生元数据。"""

    content: str
    warnings: list[str] = field(default_factory=list)
    test_mode: bool = False
    finalized_snapshot: bool = False
    finalized_source: str = ""
    discarded_unjudged_count: int = 0


# ==================== 时间辅助函数 ====================


def _normalize_reltime(t: str | None) -> str:
    """规范化相对时间为 H:MM:SS.sss 格式。

    输入 "5:00:00" → 输出 "5:00:00.000"
    输入 "1:23:45.123" → 输出 "1:23:45.123"
    输入 None 或空 → 返回 "0:00:00.000"
    """
    if not t or not t.strip():
        return "0:00:00.000"

    t = t.strip()
    # 分离毫秒部分
    if "." in t:
        main_part, ms_part = t.rsplit(".", 1)
        # 补齐到 3 位
        ms_part = ms_part[:3].ljust(3, "0")
    else:
        main_part = t
        ms_part = "000"

    parts = main_part.split(":")
    if len(parts) == 3:
        h, m, s = parts
        return f"{int(h)}:{int(m):02d}:{int(s):02d}.{ms_part}"
    elif len(parts) == 2:
        h, m = parts
        return f"{int(h)}:{int(m):02d}:00.{ms_part}"
    else:
        return "0:00:00.000"


def _parse_reltime_to_timedelta(t: str) -> timedelta:
    """将 H:MM:SS.sss 格式的相对时间解析为 timedelta。"""
    normalized = _normalize_reltime(t)
    match = re.match(r"(\d+):(\d{2}):(\d{2})\.(\d{3})", normalized)
    if not match:
        return timedelta()
    h, m, s, ms = int(match.group(1)), int(match.group(2)), int(match.group(3)), int(match.group(4))
    return timedelta(hours=h, minutes=m, seconds=s, milliseconds=ms)


def _parse_iso_datetime(s: str | None) -> datetime | None:
    """解析 ISO 8601 时间字符串为 datetime 对象。"""
    if not s or not s.strip():
        return None
    try:
        return datetime.fromisoformat(s.strip())
    except (ValueError, TypeError):
        return None


def _format_iso_datetime(dt: datetime) -> str:
    """格式化 datetime 为 ISO 8601 字符串（带时区）。"""
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone(timedelta(hours=8)))
    return dt.isoformat(timespec="seconds")


def _add_time_to_datetime(start_time_str: str | None, contest_time: str) -> str | None:
    """将 start_time（ISO 8601）+ contest_time（相对时间）→ 绝对时间字符串。

    无法解析时返回 None。
    """
    start_dt = _parse_iso_datetime(start_time_str)
    if start_dt is None:
        return None
    delta = _parse_reltime_to_timedelta(contest_time)
    result_dt = start_dt + delta
    return _format_iso_datetime(result_dt)


# ==================== 内部辅助 ====================


def _get_oj_config(db: Session, contest: Contest) -> OjConfig:
    """获取 OJ 配置（复用 contest_scoreboard 模式）。"""
    if not contest.oj_config_id:
        raise ValueError("比赛未关联 OJ 配置")
    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        raise ValueError("OJ 配置不存在")
    return oj_config


def _derive_org_id(org_text: str) -> str:
    """从组织名称文本派生 org id。"""
    return "org-" + hashlib.sha1(org_text.encode()).hexdigest()[:10]


def _map_status_to_judgement_type(status: str) -> str | None:
    """将 submission status 映射为 judgement_type_id。"""
    mapping = {
        "correct": "AC",
        "incorrect": "WA",
    }
    return mapping.get(status)


# ==================== 核心函数 ====================


def write_event_feed(
    db: Session,
    contest_id: int,
    test_mode: bool = False,
    groups: list[dict] | None = None,
    team_groups: dict[str, str] | None = None,
    awards: list[dict] | None = None,
    mock_submissions: list[SubmissionRun] | None = None,
    raw_scoreboard: RawScoreboardData | None = None,
) -> EventFeedBuildResult:
    """生成 ICPC Contest API 标准的 NDJSON event feed 文件。

    Args:
        db: 数据库会话
        contest_id: 比赛 ID
        test_mode: 测试模式，允许不完整的 state 和 pending submissions
        groups: 分组列表，如 [{"id": "group-g1", "name": "大学组"}]
        team_groups: team_id → group_id 映射
        awards: 奖项列表，如 [{"id": "gold-medal-g1", "citation": "Gold Medal - 大学组", "team_ids": [...]}]
        mock_submissions: 外部传入的 mock 提交数据，传入时跳过从 OJ 拉取
        raw_scoreboard: 外部传入的 scoreboard 数据，传入时跳过从 OJ 拉取 scoreboard

    Returns:
        EventFeedBuildResult 包含生成结果和警告信息
    """
    content, result = _build_event_feed_content(
        db=db,
        contest_id=contest_id,
        test_mode=test_mode,
        groups=groups,
        team_groups=team_groups,
        awards=awards,
        mock_submissions=mock_submissions,
        raw_scoreboard=raw_scoreboard,
    )

    output_dir = get_data_dir() / str(contest_id) / "resolver"
    output_dir.mkdir(parents=True, exist_ok=True)
    output_path = output_dir / "event-feed.ndjson"
    output_path.write_text(content, encoding="utf-8")
    result.path = output_path

    return result


def render_event_feed(
    db: Session,
    contest_id: int,
    test_mode: bool = False,
    groups: list[dict] | None = None,
    team_groups: dict[str, str] | None = None,
    awards: list[dict] | None = None,
    mock_submissions: list[SubmissionRun] | None = None,
    raw_scoreboard: RawScoreboardData | None = None,
) -> RenderResult:
    """生成 event feed NDJSON 文本与派生元数据，不写盘。

    与 ``write_event_feed`` 共用内部构建逻辑，区别仅在最后一步不落盘。
    适用于调用方希望将生成的文本直接交给上层服务（例如 scoreboard_cache）持久化，
    而不再依赖 Resolver 启动写入 ``event-feed.ndjson`` 的场景。

    Returns:
        RenderResult: 包含 content、warnings 以及 finalized 等派生元数据。
    """
    content, result = _build_event_feed_content(
        db=db,
        contest_id=contest_id,
        test_mode=test_mode,
        groups=groups,
        team_groups=team_groups,
        awards=awards,
        mock_submissions=mock_submissions,
        raw_scoreboard=raw_scoreboard,
    )
    return RenderResult(
        content=content,
        warnings=list(result.warnings),
        test_mode=result.test_mode,
        finalized_snapshot=result.finalized_snapshot,
        finalized_source=result.finalized_source,
        discarded_unjudged_count=result.discarded_unjudged_count,
    )


def _build_event_feed_content(
    db: Session,
    contest_id: int,
    test_mode: bool = False,
    groups: list[dict] | None = None,
    team_groups: dict[str, str] | None = None,
    awards: list[dict] | None = None,
    mock_submissions: list[SubmissionRun] | None = None,
    raw_scoreboard: RawScoreboardData | None = None,
) -> tuple[str, EventFeedBuildResult]:
    """构建 event feed NDJSON 文本与 build 过程产生的元数据，不落盘。

    被 ``write_event_feed`` 和 ``render_event_feed`` 共享；任何对事件流生成逻辑
    的修改都必须保证两条调用路径产出的 NDJSON 完全一致。
    """
    result = EventFeedBuildResult(test_mode=test_mode)
    events: list[str] = []

    # 1. 查询本地 Contest 和 OJ 配置
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise ValueError("比赛不存在")
    if not contest.oj_contest_id:
        raise ValueError("比赛未关联 OJ 比赛 ID")

    oj_config = _get_oj_config(db, contest)
    adapter = get_scoreboard_adapter(oj_config.oj_type)
    auth = (oj_config.username, oj_config.password)

    # 2. 通过适配器获取 scoreboard（或使用外部传入的数据）
    if raw_scoreboard is not None:
        raw = raw_scoreboard
    else:
        raw = adapter.fetch_scoreboard(
            base_url=oj_config.base_url, auth=auth,
            contest_id=contest.oj_contest_id, public=False,
        )

    # 3. 通过适配器获取 submissions（或使用外部传入的 mock 数据）
    if mock_submissions is not None:
        submissions = mock_submissions
    else:
        submissions = adapter.fetch_submissions(
            base_url=oj_config.base_url, auth=auth,
            contest_id=contest.oj_contest_id,
        )

    # 4. 获取 organizations 和 judgement-types
    organizations = adapter.fetch_organizations(
        base_url=oj_config.base_url, auth=auth,
        contest_id=contest.oj_contest_id,
    )
    judgement_types = adapter.fetch_judgement_types(
        base_url=oj_config.base_url, auth=auth,
        contest_id=contest.oj_contest_id,
    )

    # 5. 获取 state
    oj_state = adapter.fetch_state(
        base_url=oj_config.base_url, auth=auth,
        contest_id=contest.oj_contest_id,
    )

    # --- 生成事件 ---

    # EVENT 1: contest
    duration_str = _normalize_reltime(contest.duration)
    freeze_str = _normalize_reltime(contest.freeze_duration)
    events.append(_make_event("contest", None, {
        "id": contest.oj_contest_id,
        "name": contest.name,
        "duration": duration_str,
        "scoreboard_freeze_duration": freeze_str,
        "penalty_time": contest.penalty_time,
    }))

    # EVENT 2: state
    state_data = _build_state_data(contest, oj_state, raw.state, test_mode, result)
    if state_data is None:
        # 硬失败：正式模式下无法确定 finalized
        raise ValueError("无法确定比赛 finalized 状态，请确认比赛已结束或使用测试模式")
    events.append(_make_event("state", None, state_data))

    # EVENT 3: judgement-types
    for jt in judgement_types:
        events.append(_make_event("judgement-types", jt["id"], jt))

    # EVENT 4: languages（固定 unknown）
    events.append(_make_event("languages", "unknown", {
        "id": "unknown", "name": "Unknown", "extensions": [],
    }))

    # EVENT 5: organizations
    org_id_map = _build_organizations(events, organizations, raw.teams)

    # EVENT 5.5: groups（可选，在 organizations 之后、problems 之前）
    if groups:
        for grp in groups:
            events.append(_make_event("groups", grp["id"], {
                "id": grp["id"],
                "name": grp["name"],
            }))

    # EVENT 6: problems
    for idx, prob in enumerate(raw.problems):
        events.append(_make_event("problems", prob.label, {
            "id": prob.label,
            "label": prob.label,
            "name": prob.name,
            "ordinal": idx + 1,
        }))

    # EVENT 7: teams
    for tid, team in raw.teams.items():
        org_id = org_id_map.get(tid)
        team_data: dict = {
            "id": tid,
            "name": team.name or team.display_name or tid,
            "display_name": team.display_name or team.name or tid,
            "organization_id": org_id,
        }
        if team_groups and tid in team_groups:
            team_data["group_ids"] = [team_groups[tid]]
        events.append(_make_event("teams", tid, team_data))

    # EVENT 8 & 9: submissions + judgements
    _build_submissions_and_judgements(
        events, submissions, contest, raw, test_mode, result,
    )

    # EVENT 10: awards（可选，在 judgements 之后）
    if awards:
        for award in awards:
            events.append(_make_event("awards", award["id"], {
                "id": award["id"],
                "citation": award["citation"],
                "team_ids": award["team_ids"],
            }))

    # 7. 聚合文本（不写盘）
    content = "\n".join(events) + "\n"
    result.content = content
    return content, result



def _make_event(event_type: str, event_id: str | None, data: dict) -> str:
    """生成单行 NDJSON 事件。"""
    event = {
        "type": event_type,
        "id": event_id,
        "op": "create",
        "data": data,
    }
    return json.dumps(event, ensure_ascii=False, separators=(",", ":"))


def _build_state_data(
    contest: Contest,
    oj_state: dict | None,
    scoreboard_state,
    test_mode: bool,
    result: EventFeedBuildResult,
) -> dict | None:
    """构建 state 事件数据。

    优先使用 OJ 返回的 state；否则从 Contest 配置推导。
    正式模式下若无法确定 finalized，返回 None 表示硬失败。
    """
    # 优先使用 OJ 返回的 state
    if oj_state and oj_state.get("finalized"):
        result.finalized_snapshot = True
        result.finalized_source = "oj_state"
        return {
            "started": oj_state.get("started"),
            "frozen": oj_state.get("frozen"),
            "ended": oj_state.get("ended"),
            "finalized": oj_state.get("finalized"),
        }

    # 尝试从 scoreboard_state 获取
    if scoreboard_state and scoreboard_state.finalized:
        result.finalized_snapshot = True
        result.finalized_source = "oj_state"
        return {
            "started": scoreboard_state.started,
            "frozen": scoreboard_state.frozen,
            "ended": scoreboard_state.ended,
            "finalized": scoreboard_state.finalized,
        }

    # 从 Contest 配置推导
    start_dt = _parse_iso_datetime(contest.start_time)
    if start_dt:
        duration_delta = _parse_reltime_to_timedelta(contest.duration)
        freeze_delta = _parse_reltime_to_timedelta(contest.freeze_duration)

        ended_dt = start_dt + duration_delta
        frozen_dt = ended_dt - freeze_delta if freeze_delta.total_seconds() > 0 else None
        finalized_dt = ended_dt + timedelta(minutes=1)

        state_data = {
            "started": _format_iso_datetime(start_dt),
            "frozen": _format_iso_datetime(frozen_dt) if frozen_dt else None,
            "ended": _format_iso_datetime(ended_dt),
            "finalized": _format_iso_datetime(finalized_dt),
        }
        result.finalized_snapshot = True
        result.finalized_source = "user_confirmed_snapshot"
        return state_data

    # 无法推导
    if test_mode:
        result.finalized_snapshot = False
        result.finalized_source = "test_only"
        # 测试模式下 state 可以不完整
        started = scoreboard_state.started if scoreboard_state else None
        return {
            "started": started,
            "frozen": None,
            "ended": None,
            "finalized": None,
        }

    # 正式模式硬失败
    return None




def _build_organizations(
    events: list[str],
    organizations: list[dict],
    teams: dict,
) -> dict[str, str | None]:
    """构建 organizations 事件并返回 team_id → org_id 映射。"""
    org_id_map: dict[str, str | None] = {}  # team_id -> org_id

    if organizations:
        # DOMjudge 适配器返回了 organizations，直接使用
        org_set: set[str] = set()
        for org in organizations:
            org_id = org.get("id", "")
            if org_id and org_id not in org_set:
                org_set.add(org_id)
                events.append(_make_event("organizations", org_id, {
                    "id": org_id,
                    "name": org.get("name", org_id),
                }))

        # 建立 team → org 映射（从 team 的 organization 字段匹配）
        for tid, team in teams.items():
            if team.organization:
                # 尝试在 organizations 中找到匹配的
                matched = False
                for org in organizations:
                    if org.get("id") == team.organization or org.get("name") == team.organization:
                        org_id_map[tid] = org.get("id")
                        matched = True
                        break
                if not matched:
                    # organization 字段本身可能就是 org_id
                    org_id_map[tid] = team.organization
            else:
                org_id_map[tid] = None
    else:
        # 从 teams 的 organization 文本派生
        derived_orgs: dict[str, str] = {}  # org_text -> org_id
        for tid, team in teams.items():
            org_text = (team.organization or "").strip()
            if not org_text:
                org_id_map[tid] = None
                continue
            if org_text not in derived_orgs:
                org_id = _derive_org_id(org_text)
                derived_orgs[org_text] = org_id
                events.append(_make_event("organizations", org_id, {
                    "id": org_id,
                    "name": org_text,
                }))
            org_id_map[tid] = derived_orgs[org_text]

    return org_id_map




def _build_submissions_and_judgements(
    events: list[str],
    submissions: list[SubmissionRun],
    contest: Contest,
    raw,
    test_mode: bool,
    result: EventFeedBuildResult,
) -> None:
    """生成 submissions 和 judgements 事件。

    按 contest_time 排序。正式模式下所有 submission 必须有 judgement。
    """
    # 按 contest_time 排序
    sorted_subs = sorted(submissions, key=lambda s: _parse_reltime_to_timedelta(s.contest_time))

    # 校验：正式模式下检查是否有 pending
    pending_subs = [s for s in sorted_subs if s.status == "pending"]
    if not test_mode and pending_subs:
        raise ValueError(
            f"正式模式下有 {len(pending_subs)} 个未判题的提交，"
            "请等待所有提交判题完成或使用测试模式"
        )

    result.discarded_unjudged_count = len(pending_subs)

    # 建立有效 team_id 和 problem_id 集合用于引用完整性校验
    valid_team_ids = set(raw.teams.keys())
    valid_problem_ids = {p.label for p in raw.problems}
    # 也接受 problem.id 作为有效引用（适配器可能返回 id 而非 label）
    problem_id_to_label = {p.id: p.label for p in raw.problems}

    for idx, sub in enumerate(sorted_subs):
        # 跳过引用不完整的 submission
        if sub.team_id not in valid_team_ids:
            result.warnings.append(
                f"Submission {sub.submission_id or idx}: team_id '{sub.team_id}' 不在队伍列表中，已跳过"
            )
            continue

        # 规范化 problem_id（如果是 id 则映射为 label）
        problem_id = sub.problem_id
        if problem_id not in valid_problem_ids:
            if problem_id in problem_id_to_label:
                problem_id = problem_id_to_label[problem_id]
            else:
                result.warnings.append(
                    f"Submission {sub.submission_id or idx}: problem_id '{sub.problem_id}' 不在题目列表中，已跳过"
                )
                continue

        # submission id
        sub_id = sub.submission_id if sub.submission_id else f"sub-{idx}"
        contest_time_str = _normalize_reltime(sub.contest_time)

        # 计算绝对时间
        abs_time = _add_time_to_datetime(contest.start_time, sub.contest_time)

        sub_data: dict = {
            "id": sub_id,
            "team_id": sub.team_id,
            "problem_id": problem_id,
            "language_id": "unknown",
            "contest_time": contest_time_str,
        }
        if abs_time:
            sub_data["time"] = abs_time

        events.append(_make_event("submissions", sub_id, sub_data))

        # judgement 事件（仅为有最终 judgement 的 submission 生成）
        if sub.status == "pending":
            # 测试模式下 pending 的 submission 已写入但不生成 judgement
            continue

        # 确定 judgement_type_id
        jt_id = sub.judgement_type_id
        if not jt_id:
            jt_id = _map_status_to_judgement_type(sub.status)
        if not jt_id:
            # 无法确定 verdict，用 status 本身作为 fallback
            jt_id = sub.status.upper() if sub.status else "WA"

        # judgement id
        j_id = sub.judgement_id if sub.judgement_id else f"judgement-{sub_id}"

        j_data: dict = {
            "id": j_id,
            "submission_id": sub_id,
            "judgement_type_id": jt_id,
            "start_contest_time": contest_time_str,
            "end_contest_time": contest_time_str,
        }
        if abs_time:
            j_data["start_time"] = abs_time
            j_data["end_time"] = abs_time

        events.append(_make_event("judgements", j_id, j_data))
