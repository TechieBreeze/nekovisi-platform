"""比赛榜单服务 — 通过 OJ 适配器拉取 scoreboard，奖牌计算，Excel 导出

OJ 无关的业务逻辑在本文件中实现，OJ 特定的 API 调用委托给适配器。
添加新 OJ 支持时无需修改本文件。
"""

import math
from dataclasses import asdict
from io import BytesIO
from typing import Optional

from openpyxl import Workbook
from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
from sqlalchemy.orm import Session

from app.models.account import OjConfig
from app.models.contest import Contest, ContestAccount, GroupRoomMapping, Seat, SeatAssignment
from app.models.registration import Registration, RegistrationForm
from app.services.oj_scoreboard_base import RawScoreboardData, SubmissionRun
from app.services.oj_scoreboard_factory import get_scoreboard_adapter


# ==================== OJ 数据拉取（适配器分发） ====================


def _get_oj_config(db: Session, contest: Contest) -> OjConfig:
    """获取 OJ 配置"""
    if not contest.oj_config_id:
        raise ValueError("比赛未关联 OJ 配置")
    oj_config = db.query(OjConfig).filter(OjConfig.id == contest.oj_config_id).first()
    if not oj_config:
        raise ValueError("OJ 配置不存在")
    return oj_config


def fetch_scoreboard_from_oj(db: Session, contest_id: int, public: bool = False) -> RawScoreboardData:
    """
    通过适配器从 OJ 拉取 scoreboard 数据（OJ 无关）。

    根据 oj_config.oj_type 自动选择对应适配器。
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise ValueError("比赛不存在")
    if not contest.oj_contest_id:
        raise ValueError("比赛未关联 OJ 比赛 ID")

    oj_config = _get_oj_config(db, contest)
    adapter = get_scoreboard_adapter(oj_config.oj_type)

    return adapter.fetch_scoreboard(
        base_url=oj_config.base_url,
        auth=(oj_config.username, oj_config.password),
        contest_id=contest.oj_contest_id,
        public=public,
    )


def fetch_submissions_from_oj(db: Session, contest_id: int) -> list[SubmissionRun]:
    """
    通过适配器从 OJ 拉取提交记录（resolver 需要）。
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise ValueError("比赛不存在")
    if not contest.oj_contest_id:
        raise ValueError("比赛未关联 OJ 比赛 ID")

    oj_config = _get_oj_config(db, contest)
    adapter = get_scoreboard_adapter(oj_config.oj_type)

    return adapter.fetch_submissions(
        base_url=oj_config.base_url,
        auth=(oj_config.username, oj_config.password),
        contest_id=contest.oj_contest_id,
    )


# ==================== 数据组装 ====================


def build_scoreboard_data(
    db: Session,
    contest_id: int,
    public: bool = False,
    raw: Optional[RawScoreboardData] = None,
) -> dict:
    """
    组装完整榜单数据：OJ 排名 + 关联本地报名信息。

    Args:
        db: 数据库会话
        contest_id: 比赛 ID
        public: 是否调用 public scoreboard 接口
        raw: 可选外部传入的 raw scoreboard 数据；传入时跳过对 ``fetch_scoreboard_from_oj`` 的调用，
            用于在 scoreboard + event feed 共用同一份 raw 时避免双拉 OJ。

    Returns:
        {
            "rows": [...],
            "problems": [...],
            "contest_time": "...",
            "state": {...},
        }
    """
    if raw is None:
        raw = fetch_scoreboard_from_oj(db, contest_id, public)
    contest = db.query(Contest).filter(Contest.id == contest_id).first()

    # 建立 username → registration_data 映射
    reg_map: dict[str, dict] = {}
    if contest:
        accounts = (
            db.query(ContestAccount)
            .filter(ContestAccount.contest_id == contest_id)
            .all()
        )
        form = (
            db.query(RegistrationForm)
            .filter(RegistrationForm.id == contest.form_id)
            .first()
        )
        for acc in accounts:
            if acc.registration_id:
                reg = db.query(Registration).filter(Registration.id == acc.registration_id).first()
                if reg:
                    labeled_data: dict = {}
                    if form and form.fields:
                        for field_def in form.fields:
                            fk = field_def.get("key", "")
                            fl = field_def.get("label", fk)
                            labeled_data[fl] = (reg.data or {}).get(fk, "")
                    else:
                        labeled_data = reg.data or {}
                    reg_map[acc.username] = labeled_data

    # 问题列表
    problem_list = [
        {"id": p.id, "label": p.label, "name": p.name}
        for p in raw.problems
    ]

    # 组装行数据
    rows = []
    for row in raw.rows:
        team_id = row.team_id
        team_info = raw.teams.get(team_id)
        team_name = team_info.name if team_info else f"Team {team_id}"
        org_name = team_info.organization if team_info else ""

        # 尝试通过 username 关联报名数据
        # 适配器返回的 team display_name 可能就是 username
        username = team_info.display_name if team_info else ""
        reg_data = reg_map.get(username, {})
        if not reg_data and team_info:
            reg_data = reg_map.get(team_info.name, {})

        rows.append({
            "rank": row.rank,
            "team_id": team_id,
            "team_name": team_name,
            "organization": org_name,
            "num_solved": row.num_solved,
            "total_time": row.total_time,
            "problems": [asdict(p) for p in row.problems],
            "registration_data": reg_data,
        })

    return {
        "rows": rows,
        "problems": problem_list,
        "contest_time": raw.contest_time,
        "state": asdict(raw.state),
    }


# ==================== 奖牌计算 ====================


def calculate_medals(
    rows: list[dict], medal_config: Optional[dict] = None
) -> list[dict]:
    """
    根据奖牌配置计算每行的奖项。

    medal_config:
        mode: "percent" | "count"
        gold: 10 (前10%或前10人)
        silver: 20 (前20%或前20人，累计)
        bronze: 30 (前30%或前30人，累计)
        groups: (可选) 分组配置，各组独立计算奖牌
            {"组名": {"gold": %, "gold_max": N, "silver": %, "silver_max": N, "bronze": %, "bronze_max": N}}

    Returns:
        rows 的副本，每行增加 "medal" 字段 ("gold"/"silver"/"bronze"/null)
    """
    if not medal_config:
        medal_config = {"mode": "percent", "gold": 10, "silver": 20, "bronze": 30}

    # 如果有 groups 配置，使用分组颁奖逻辑
    if medal_config.get("groups"):
        return calculate_group_medals(rows, medal_config)

    mode = medal_config.get("mode", "percent")
    gold_val = medal_config.get("gold", 10)
    silver_val = medal_config.get("silver", 20)
    bronze_val = medal_config.get("bronze", 30)

    # 只计算有解题的队伍
    solved_rows = [r for r in rows if r.get("num_solved", 0) > 0]
    total = len(solved_rows)

    if mode == "percent":
        gold_count = max(1, math.ceil(total * gold_val / 100))
        silver_count = max(gold_count, math.ceil(total * silver_val / 100))
        bronze_count = max(silver_count, math.ceil(total * bronze_val / 100))
    else:
        gold_count = min(gold_val, total)
        silver_count = min(silver_val, total)
        bronze_count = min(bronze_val, total)

    result = []
    for r in rows:
        row_copy = dict(r)
        rank = r.get("rank", 0)
        if rank <= 0 or r.get("num_solved", 0) == 0:
            row_copy["medal"] = None
        elif rank <= gold_count:
            row_copy["medal"] = "gold"
        elif rank <= silver_count:
            row_copy["medal"] = "silver"
        elif rank <= bronze_count:
            row_copy["medal"] = "bronze"
        else:
            row_copy["medal"] = None
        result.append(row_copy)

    return result


def calculate_group_medals(rows: list[dict], medal_config: dict) -> list[dict]:
    """
    分组颁奖计算。各组独立计算金银铜。

    每行需要有 group 字段标识组别。没有 group 的行不参与分组颁奖（medal=None）。
    组内按 rank 排序后独立分配奖牌。

    Args:
        rows: 榜单行数据，每行应有 group, rank, num_solved 等字段
        medal_config: 包含 groups 字段的奖牌配置

    Returns:
        rows 的副本，每行增加 "medal" 字段
    """
    groups_config = medal_config.get("groups", {})
    mode = medal_config.get("mode", "percent")

    # 按组别分桶
    group_buckets: dict[str, list[dict]] = {}
    for r in rows:
        group_name = r.get("group")
        if group_name and group_name in groups_config:
            group_buckets.setdefault(group_name, []).append(r)

    # 记录每行的奖牌结果（用 id(row) 或索引定位）
    medal_map: dict[int, str | None] = {}  # row index in original list -> medal

    for group_name, group_rows in group_buckets.items():
        gc = groups_config[group_name]

        # 组内有解题的队伍
        solved_in_group = [r for r in group_rows if r.get("num_solved", 0) > 0]
        total = len(solved_in_group)

        if total == 0:
            # 该组无人解题，全部无奖牌
            for r in group_rows:
                idx = rows.index(r)
                medal_map[idx] = None
            continue

        # 计算各奖牌人数
        gold_pct = gc.get("gold", medal_config.get("gold", 10))
        silver_pct = gc.get("silver", medal_config.get("silver", 20))
        bronze_pct = gc.get("bronze", medal_config.get("bronze", 30))
        gold_max = gc.get("gold_max", 0)
        silver_max = gc.get("silver_max", 0)
        bronze_max = gc.get("bronze_max", 0)

        if mode == "percent":
            gold_count = max(1, math.ceil(total * gold_pct / 100))
            silver_count = max(1, math.ceil(total * silver_pct / 100))
            bronze_count = max(1, math.ceil(total * bronze_pct / 100))
        else:
            gold_count = min(gold_pct, total)
            silver_count = min(silver_pct, total)
            bronze_count = min(bronze_pct, total)

        # 应用上限
        if gold_max > 0:
            gold_count = min(gold_count, gold_max)
        if silver_max > 0:
            silver_count = min(silver_count, silver_max)
        if bronze_max > 0:
            bronze_count = min(bronze_count, bronze_max)

        # 确保至少 1 人（基数 > 0 时）
        gold_count = max(1, gold_count)
        silver_count = max(1, silver_count)
        bronze_count = max(1, bronze_count)

        # 累计阈值：银牌截止 = 金牌数 + 银牌数，铜牌截止 = 金 + 银 + 铜
        silver_threshold = gold_count + silver_count
        bronze_threshold = silver_threshold + bronze_count

        # 组内按 rank 排序分配
        sorted_group = sorted(group_rows, key=lambda r: r.get("rank", 0))

        rank_in_group = 0
        for r in sorted_group:
            idx = rows.index(r)
            if r.get("num_solved", 0) == 0:
                medal_map[idx] = None
                continue

            rank_in_group += 1
            if rank_in_group <= gold_count:
                medal_map[idx] = "gold"
            elif rank_in_group <= silver_threshold:
                medal_map[idx] = "silver"
            elif rank_in_group <= bronze_threshold:
                medal_map[idx] = "bronze"
            else:
                medal_map[idx] = None

    # 构建结果
    result = []
    for i, r in enumerate(rows):
        row_copy = dict(r)
        if i in medal_map:
            row_copy["medal"] = medal_map[i]
        else:
            # 没有 group 或 group 不在配置中的行，不参与分组颁奖
            row_copy["medal"] = None
        result.append(row_copy)

    return result


# ==================== 分组映射与 Awards 构建 ====================


def build_team_group_mapping(
    db: Session, contest: Contest, team_ids: list[str]
) -> tuple[list[str], dict[str, str | None]]:
    """构建 team_id → group_name 映射。

    映射路径（优先级从高到低）：
    1. source_groups：team_id → ContestAccount.username → Registration.source → source_groups → group_name
    2. 座位分配：team_id → ContestAccount → SeatAssignment → Seat.room_id → GroupRoomMapping → group_name

    Args:
        db: 数据库会话
        contest: Contest 对象（需要 group_mappings、form_id）
        team_ids: 队伍 ID 列表（通常对应 ContestAccount.username）

    Returns:
        (group_names, {team_id: group_name | None})
    """
    group_names = list({gm.group_name for gm in contest.group_mappings})
    team_group_map: dict[str, str | None] = {}

    if not group_names:
        # 无分组配置，所有队伍映射为 None
        for tid in team_ids:
            team_group_map[tid] = None
        return group_names, team_group_map

    # 获取报名表的 source_groups 配置
    form = (
        db.query(RegistrationForm).filter(RegistrationForm.id == contest.form_id).first()
        if contest.form_id
        else None
    )
    source_groups = form.source_groups if form else {}

    # 查询比赛账号
    accounts = (
        db.query(ContestAccount)
        .filter(
            ContestAccount.contest_id == contest.id,
            ContestAccount.account_type == "contest",
        )
        .all()
    )

    # 路径 1: source_groups 映射
    if source_groups:
        username_to_reg_id = {acc.username: acc.registration_id for acc in accounts if acc.registration_id}
        reg_ids = list(username_to_reg_id.values())
        if reg_ids:
            regs = db.query(Registration).filter(Registration.id.in_(reg_ids)).all()
            reg_id_to_source = {r.id: r.source for r in regs}
        else:
            reg_id_to_source = {}

        for tid in team_ids:
            reg_id = username_to_reg_id.get(tid)
            if reg_id:
                source = reg_id_to_source.get(reg_id, "")
                group = source_groups.get(source)
                team_group_map[tid] = group
            else:
                team_group_map[tid] = None

    # 路径 2: 如果 source_groups 没有产生有效映射，尝试座位分配
    if not any(team_group_map.values()) and group_names:
        room_to_group: dict[int, str] = {}
        for gm in contest.group_mappings:
            room_to_group[gm.room_id] = gm.group_name

        username_to_group: dict[str, str] = {}
        for acc in accounts:
            if acc.seat_assignment_id:
                seat_assignment = (
                    db.query(SeatAssignment).filter(SeatAssignment.id == acc.seat_assignment_id).first()
                )
                if seat_assignment and seat_assignment.seat_id:
                    seat = db.query(Seat).filter(Seat.id == seat_assignment.seat_id).first()
                    if seat and seat.room_id in room_to_group:
                        username_to_group[acc.username] = room_to_group[seat.room_id]

        for tid in team_ids:
            team_group_map[tid] = username_to_group.get(tid)

    # 填充未映射的队伍
    for tid in team_ids:
        if tid not in team_group_map:
            team_group_map[tid] = None

    return group_names, team_group_map


def build_grouped_awards(
    rows: list[dict], group_names: list[str] | None = None
) -> list[dict]:
    """从带 medal+group 字段的 rows 构建 awards 列表。

    无分组时（group_names 为空）：
        [{"id": "gold-medal", "citation": "Gold Medal", "team_ids": [...]}]

    有分组时：
        [{"id": "gold-medal-g1", "citation": "Gold Medal - 大学组", "team_ids": [...]}]

    Award ID 使用 ASCII-safe 格式，中文组名放 citation。

    Args:
        rows: 带 medal 字段（和可选 group 字段）的 scoreboard rows
        group_names: 组名列表，顺序决定 g1/g2/... 编号

    Returns:
        awards 列表，每个 award 包含 id, citation, team_ids
    """
    citations = {"gold": "Gold Medal", "silver": "Silver Medal", "bronze": "Bronze Medal"}
    medal_types = ["gold", "silver", "bronze"]

    if not group_names:
        # 无分组：扁平模式
        awards: list[dict] = []
        medal_teams: dict[str, list[str]] = {m: [] for m in medal_types}

        for row in rows:
            medal = row.get("medal")
            if medal and medal in medal_teams:
                medal_teams[medal].append(row["team_id"])

        for medal_type in medal_types:
            team_ids = medal_teams[medal_type]
            if team_ids:
                awards.append({
                    "id": f"{medal_type}-medal",
                    "citation": citations[medal_type],
                    "team_ids": team_ids,
                })

        return awards

    # 有分组：按组生成独立 award 条目
    awards = []
    name_to_idx = {g: i + 1 for i, g in enumerate(group_names)}

    for medal_type in medal_types:
        for group_name in group_names:
            g_idx = name_to_idx[group_name]
            team_ids = [
                row["team_id"]
                for row in rows
                if row.get("medal") == medal_type and row.get("group") == group_name
            ]
            if team_ids:
                awards.append({
                    "id": f"{medal_type}-medal-g{g_idx}",
                    "citation": f"{citations[medal_type]} - {group_name}",
                    "team_ids": team_ids,
                })

    return awards


# ==================== Excel 导出 ====================


def export_scoreboard_excel(
    rows: list[dict], problems: list[dict], contest_name: str = "比赛"
) -> bytes:
    """
    导出榜单为 Excel。

    列：排名 | 队伍名 | 学校 | 解题数 | 总罚时 | 奖项 | 各题状态 | 报名信息字段
    """
    wb = Workbook()
    ws = wb.active
    ws.title = "榜单"

    thin_border = Border(
        left=Side(style="thin"),
        right=Side(style="thin"),
        top=Side(style="thin"),
        bottom=Side(style="thin"),
    )

    medal_fills = {
        "gold": PatternFill(start_color="FFD700", end_color="FFD700", fill_type="solid"),
        "silver": PatternFill(start_color="C0C0C0", end_color="C0C0C0", fill_type="solid"),
        "bronze": PatternFill(start_color="CD7F32", end_color="CD7F32", fill_type="solid"),
    }

    medal_labels = {"gold": "金奖", "silver": "银奖", "bronze": "铜奖"}

    # 收集报名信息字段
    reg_fields: list[str] = []
    if rows:
        for r in rows:
            for key in r.get("registration_data", {}).keys():
                if key not in reg_fields:
                    reg_fields.append(key)

    # 表头
    headers = ["排名", "队伍名", "学校", "解题数", "总罚时", "奖项"]
    headers += [p["label"] for p in problems]
    headers += reg_fields

    for col, header in enumerate(headers, 1):
        cell = ws.cell(row=1, column=col, value=header)
        cell.font = Font(bold=True)
        cell.alignment = Alignment(horizontal="center")
        cell.border = thin_border

    # 数据行
    for row_idx, row_data in enumerate(rows, 2):
        medal = row_data.get("medal")

        values = [
            row_data.get("rank", ""),
            row_data.get("team_name", ""),
            row_data.get("organization", ""),
            row_data.get("num_solved", 0),
            row_data.get("total_time", 0),
            medal_labels.get(medal, "") if medal else "",
        ]

        # 各题状态
        problem_map = {p.get("problem_id"): p for p in row_data.get("problems", [])}
        for prob in problems:
            p_data = problem_map.get(prob["id"], {})
            if p_data.get("solved"):
                time_val = p_data.get("time", 0)
                attempts = p_data.get("num_judged", 1)
                cell_val = f"{time_val}" + (f" ({attempts})" if attempts > 1 else "")
                if p_data.get("first_to_solve"):
                    cell_val = f"★{cell_val}"
            elif p_data.get("num_judged", 0) > 0:
                cell_val = f"-{p_data.get('num_judged', 0)}"
            else:
                cell_val = ""
            values.append(cell_val)

        # 报名信息
        reg_data = row_data.get("registration_data", {})
        for field in reg_fields:
            values.append(str(reg_data.get(field, "")))

        for col_offset, value in enumerate(values):
            cell = ws.cell(row=row_idx, column=1 + col_offset, value=value)
            cell.border = thin_border
            if medal and col_offset < 6:
                fill = medal_fills.get(medal)
                if fill:
                    cell.fill = fill

    # 自动列宽
    for col in ws.columns:
        max_length = 0
        for cell in col:
            try:
                cell_len = len(str(cell.value or ""))
                if cell_len > max_length:
                    max_length = cell_len
            except Exception:
                pass
        adjusted_width = min(max_length + 4, 30)
        ws.column_dimensions[col[0].column_letter].width = adjusted_width

    output = BytesIO()
    wb.save(output)
    return output.getvalue()


# ==================== Resolver 数据 ====================


def build_resolver_data(db: Session, contest_id: int) -> dict:
    """
    构建 resolver 所需的完整数据包。

    Returns:
        {
            "config": {比赛配置},
            "teams": {team_id: {name, organization, ...}},
            "runs": [{team_id, problem_id, contest_time, status}, ...],
            "problems": [...],
            "medal_config": {...},
            "scoreboard": {完整排名},
        }
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise ValueError("比赛不存在")

    # 通过适配器拉取数据
    raw = fetch_scoreboard_from_oj(db, contest_id, public=False)
    runs = fetch_submissions_from_oj(db, contest_id)

    teams_info = {}
    for tid, t in raw.teams.items():
        teams_info[tid] = {
            "name": t.name,
            "display_name": t.display_name,
            "organization": t.organization,
        }

    problem_list = [
        {"id": p.id, "label": p.label, "name": p.name}
        for p in raw.problems
    ]

    # 将 runs 转为 dict 列表
    runs_dicts = [asdict(r) for r in runs]

    # 将 scoreboard rows 转为 dict（前端需要原始 scoreboard 格式）
    scoreboard_rows = []
    for row in raw.rows:
        scoreboard_rows.append({
            "rank": row.rank,
            "team_id": row.team_id,
            "score": {"num_solved": row.num_solved, "total_time": row.total_time},
            "problems": [asdict(p) for p in row.problems],
        })

    return {
        "config": {
            "contest_name": contest.name,
            "duration": contest.duration,
            "freeze_duration": contest.freeze_duration,
            "penalty_time": contest.penalty_time,
        },
        "teams": teams_info,
        "runs": runs_dicts,
        "problems": problem_list,
        "medal_config": contest.medal_config,
        "scoreboard": {"rows": scoreboard_rows},
    }


# ==================== XCPCIO 格式转换 ====================


def _parse_duration_to_seconds(duration: str | None) -> int:
    """将 "H:MM:SS" 格式转为秒数"""
    if not duration:
        return 18000  # 默认 5 小时
    parts = duration.split(":")
    if len(parts) == 3:
        return int(parts[0]) * 3600 + int(parts[1]) * 60 + int(float(parts[2]))
    if len(parts) == 2:
        return int(parts[0]) * 3600 + int(parts[1]) * 60
    return 18000


def _parse_contest_time_to_seconds(ct: str) -> int:
    """将 contest_time "H:MM:SS.xxx" 转为秒数"""
    if not ct:
        return 0
    parts = ct.split(":")
    if len(parts) < 3:
        return 0
    return int(parts[0]) * 3600 + int(parts[1]) * 60 + int(float(parts[2]))


def build_xcpcio_data(db: Session, contest_id: int) -> dict:
    """
    构建 XCPCIO Board 所需的数据格式。

    XCPCIO 需要 3 个 JSON：
    - config: 比赛配置
    - teams: 队伍信息 {team_id: {name, organization, ...}}
    - runs: 提交记录 [{team_id, problem_id, timestamp, status}]

    Returns:
        {"config": {...}, "teams": {...}, "runs": [...]}
    """
    contest = db.query(Contest).filter(Contest.id == contest_id).first()
    if not contest:
        raise ValueError("比赛不存在")

    raw = fetch_scoreboard_from_oj(db, contest_id, public=False)
    runs = fetch_submissions_from_oj(db, contest_id)

    duration_sec = _parse_duration_to_seconds(contest.duration)
    freeze_sec = _parse_duration_to_seconds(contest.freeze_duration) if contest.freeze_duration else 0

    # XCPCIO config
    xcpcio_config = {
        "contest_name": contest.name,
        "start_time": contest.start_time or "",
        "end_time": "",  # XCPCIO 通过 duration 计算
        "frozen_time": freeze_sec,
        "penalty": contest.penalty_time * 60,  # XCPCIO 用秒
        "problem_id": [p.label for p in raw.problems],
        "group": {},
        "status_time_display": {"correct": "min", "incorrect": "min"},
        "medal": {},
    }

    # 奖牌配置转换
    if contest.medal_config:
        mc = contest.medal_config
        # XCPCIO 用 {"gold": N, "silver": N, "bronze": N} 表示人数
        # 如果是百分比模式，需要先计算实际人数
        solved_count = sum(1 for row in raw.rows if row.num_solved > 0)
        if mc.get("mode") == "percent":
            xcpcio_config["medal"] = {
                "gold": max(1, math.ceil(solved_count * mc.get("gold", 10) / 100)),
                "silver": max(1, math.ceil(solved_count * mc.get("silver", 20) / 100)),
                "bronze": max(1, math.ceil(solved_count * mc.get("bronze", 30) / 100)),
            }
        else:
            xcpcio_config["medal"] = {
                "gold": mc.get("gold", 0),
                "silver": mc.get("silver", 0),
                "bronze": mc.get("bronze", 0),
            }

    # XCPCIO teams: {team_id: {name, organization, official, ...}}
    xcpcio_teams = {}
    for tid, team in raw.teams.items():
        xcpcio_teams[tid] = {
            "name": team.name or team.display_name or tid,
            "organization": team.organization,
            "official": 1,
        }

    # XCPCIO runs: [{team_id, problem_id(index), timestamp(秒), status}]
    # problem_id 在 XCPCIO 中是题目的索引（0-based）
    problem_label_to_idx = {p.label: i for i, p in enumerate(raw.problems)}
    # 也建立 id -> idx 映射（DOMjudge 返回的是 problem id 而非 label）
    problem_id_to_idx = {p.id: i for i, p in enumerate(raw.problems)}

    xcpcio_runs = []
    for run in runs:
        # 尝试用 problem_id 映射到索引
        pid_idx = problem_id_to_idx.get(run.problem_id)
        if pid_idx is None:
            pid_idx = problem_label_to_idx.get(run.problem_id, 0)

        timestamp = _parse_contest_time_to_seconds(run.contest_time)

        xcpcio_runs.append({
            "team_id": run.team_id,
            "problem_id": pid_idx,
            "timestamp": timestamp,
            "status": run.status,
        })

    return {
        "config": xcpcio_config,
        "teams": xcpcio_teams,
        "runs": xcpcio_runs,
    }

