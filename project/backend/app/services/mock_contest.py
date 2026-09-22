"""Mock 提交数据生成器 — 基于比赛配置随机生成模拟提交数据

用于测试 Resolver、榜单等功能，无需真实 OJ 数据。
纯数据生成，不依赖数据库。
"""

import random

# 错误 verdict 分布：WA(50%) / TLE(25%) / RTE(15%) / CE(10%)
_ERROR_VERDICTS = ["WA"] * 50 + ["TLE"] * 25 + ["RTE"] * 15 + ["CE"] * 10


def _random_contest_time(min_minutes: int, max_minutes: int, rng: random.Random) -> str:
    """生成随机比赛时间，格式 H:MM:SS.000"""
    total_seconds = rng.randint(min_minutes * 60, max_minutes * 60)
    hours = total_seconds // 3600
    minutes = (total_seconds % 3600) // 60
    seconds = total_seconds % 60
    millis = rng.randint(0, 999)
    return f"{hours}:{minutes:02d}:{seconds:02d}.{millis:03d}"


def _contest_time_to_seconds(t: str) -> float:
    """将 H:MM:SS.000 格式转为总秒数，用于排序"""
    parts = t.split(":")
    h = int(parts[0])
    m = int(parts[1])
    sec_parts = parts[2].split(".")
    s = int(sec_parts[0])
    ms = int(sec_parts[1]) if len(sec_parts) > 1 else 0
    return h * 3600 + m * 60 + s + ms / 1000.0


def generate_mock_submissions(
    teams: list[dict],
    problems: list[dict],
    duration_minutes: int,
    freeze_minutes: int,
    seed: int | None = None,
) -> list[dict]:
    """生成 mock 提交+判题数据。

    Args:
        teams: [{"id": "team001", "group": "大学组"}, ...]
        problems: [{"id": "A", "label": "A"}, ...]
        duration_minutes: 比赛时长（分钟）
        freeze_minutes: 封榜时长（分钟）
        seed: 随机种子，None 则随机

    Returns:
        list of {"team_id", "problem_id", "contest_time", "judgement_type_id", "submission_id"}
        按 contest_time 排序
    """
    rng = random.Random(seed)
    num_problems = len(problems)
    num_teams = len(teams)
    freeze_start = duration_minutes - freeze_minutes

    submissions: list[dict] = []
    sub_index = 1

    # 记录每题最早 AC 时间，用于确保 First-to-Solve
    first_ac_time: dict[str, float] = {}  # problem_id -> seconds

    # 约 5% 的队伍完全无提交
    no_submit_count = max(1, int(num_teams * 0.05)) if num_teams >= 20 else 0
    no_submit_teams = set(rng.sample(range(num_teams), min(no_submit_count, num_teams)))

    # 约 2-3% 的队伍满分
    full_solve_count = max(0, int(num_teams * 0.025))
    remaining_indices = [i for i in range(num_teams) if i not in no_submit_teams]
    full_solve_teams = set(
        rng.sample(remaining_indices, min(full_solve_count, len(remaining_indices)))
    )

    for team_idx, team in enumerate(teams):
        team_id = team["id"]

        # 完全无提交
        if team_idx in no_submit_teams:
            continue

        # 决定解题数
        if team_idx in full_solve_teams:
            num_solved = num_problems
        else:
            # 正态分布截断，偏向中间值
            mean = num_problems * 0.45
            std = num_problems * 0.25
            raw = rng.gauss(mean, std)
            num_solved = max(0, min(num_problems, int(round(raw))))

        # 随机选择要 AC 的题目
        solved_problems = rng.sample(
            [p["id"] for p in problems], min(num_solved, num_problems)
        )
        unsolved_problems = [p["id"] for p in problems if p["id"] not in solved_problems]

        # 生成 AC 题目的提交
        for pid in solved_problems:
            # 0~3 次错误提交
            wa_count = rng.randint(0, 3)
            # AC 时间：60% 封榜前，40% 封榜后
            if rng.random() < 0.6:
                ac_time = _random_contest_time(1, max(2, freeze_start - 1), rng)
            else:
                ac_time = _random_contest_time(
                    max(1, freeze_start), duration_minutes - 1, rng
                )

            ac_seconds = _contest_time_to_seconds(ac_time)

            # 错误提交时间在 AC 之前
            for _ in range(wa_count):
                wa_max_sec = max(60, int(ac_seconds) - 60)
                wa_time = _random_contest_time(1, wa_max_sec // 60, rng)
                # 确保 WA 时间 < AC 时间
                if _contest_time_to_seconds(wa_time) >= ac_seconds:
                    wa_time = _random_contest_time(1, max(1, int(ac_seconds / 60) - 1), rng)
                verdict = rng.choice(_ERROR_VERDICTS)
                submissions.append({
                    "team_id": team_id,
                    "problem_id": pid,
                    "contest_time": wa_time,
                    "judgement_type_id": verdict,
                    "submission_id": f"mock-sub-{sub_index}",
                })
                sub_index += 1

            # AC 提交
            submissions.append({
                "team_id": team_id,
                "problem_id": pid,
                "contest_time": ac_time,
                "judgement_type_id": "AC",
                "submission_id": f"mock-sub-{sub_index}",
            })
            sub_index += 1

            # 更新 first AC 记录
            if pid not in first_ac_time or ac_seconds < first_ac_time[pid]:
                first_ac_time[pid] = ac_seconds

        # 生成未 AC 题目的提交（0~2 次错误）
        for pid in unsolved_problems:
            attempt_count = rng.randint(0, 2)
            for _ in range(attempt_count):
                t = _random_contest_time(1, duration_minutes - 1, rng)
                verdict = rng.choice(_ERROR_VERDICTS)
                submissions.append({
                    "team_id": team_id,
                    "problem_id": pid,
                    "contest_time": t,
                    "judgement_type_id": verdict,
                    "submission_id": f"mock-sub-{sub_index}",
                })
                sub_index += 1

    # 确保 First-to-Solve：每题第一个 AC 时间最早
    _ensure_first_to_solve(submissions, problems, rng)

    # 按 contest_time 排序
    submissions.sort(key=lambda s: _contest_time_to_seconds(s["contest_time"]))

    # 重新编号 submission_id（排序后）
    for i, sub in enumerate(submissions, 1):
        sub["submission_id"] = f"mock-sub-{i}"

    return submissions


def _ensure_first_to_solve(
    submissions: list[dict],
    problems: list[dict],
    rng: random.Random,
) -> None:
    """确保每题的第一个 AC 提交时间确实是最早的。

    找到每题所有 AC 提交，将最早的那个设为非常早的时间，
    确保它是真正的 First-to-Solve。
    """
    for prob in problems:
        pid = prob["id"]
        ac_subs = [s for s in submissions if s["problem_id"] == pid and s["judgement_type_id"] == "AC"]
        if not ac_subs:
            continue

        # 找到当前最早的 AC
        earliest = min(ac_subs, key=lambda s: _contest_time_to_seconds(s["contest_time"]))
        earliest_sec = _contest_time_to_seconds(earliest["contest_time"])

        # 确保没有其他 AC 与它同时间
        for s in ac_subs:
            if s is not earliest and _contest_time_to_seconds(s["contest_time"]) <= earliest_sec:
                # 把冲突的 AC 推迟一点
                new_sec = earliest_sec + rng.randint(60, 600)
                h = int(new_sec) // 3600
                m = (int(new_sec) % 3600) // 60
                sec = int(new_sec) % 60
                ms = rng.randint(0, 999)
                s["contest_time"] = f"{h}:{m:02d}:{sec:02d}.{ms:03d}"
