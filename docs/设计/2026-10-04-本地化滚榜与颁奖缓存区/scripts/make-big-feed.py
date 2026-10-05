#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
造一份 ICPC Contest API 标准 event feed（NDJSON），用于滚榜演示/压测。

规模：40 队 × 13 题，~330 提交，其中 ~40 条落在冻结期内（= 滚榜要揭晓的步数）。
对比 icpc-resolver-clone 的 demo（20 队 / 13 题 / 18 pending），提交数和选手数
都翻了一倍以上。

用法：
    python3 make-big-feed.py > /tmp/big-feed.ndjson
    curl -X POST ... -d @/tmp/big-feed.ndjson    # 或直接喂给 RollcallDataAssembler

语义（必须与 EventFeedService 产出一致，否则 assembler 语义会跑偏）：
  · contest  事件带 penalty / start / duration
  · problems 事件带 ordinal（题号顺序） + color
  · teams    事件带 id / name / organization_id
  · submissions 每条带 contest_time（比赛相对秒）/ judged（是否有 judgement）
  · judgements 每条带 judgement_type_id / submission_id / contest_time
    —— **全量输出，冻结期内的 judgement 也不能删**（冻结由 state.frozen 表达）
  · state    事件带 ended / frozen / final
"""

import json
import random
import sys
from datetime import datetime, timedelta, timezone

CST = timezone(timedelta(hours=8))

# ── 规模 ──
N_TEAMS = 40
N_PROBLEMS = 13
DURATION = 5 * 3600          # 5 小时比赛
FREEZE_AT = 4 * 3600         # 4 小时封榜
PENALTY = 20
TARGET_PENDING = 42          # 冻结期内的提交数（滚榜揭晓步数）

# ── 题号 A..M ──
PROBLEM_IDS = [chr(ord('A') + i) for i in range(N_PROBLEMS)]
PROBLEM_NAMES = {
    'A': 'A + B Problem', 'B': 'Brackets', 'C': 'Circular DNA', 'D': 'Digit Division',
    'E': 'Eeny Meeny', 'F': 'Frozen Rose', 'G': 'Great Circle', 'H': 'Hanoi Trouble',
    'I': 'Island Hopping', 'J': 'Jigsaw Present', 'K': 'Knockout Tournament',
    'L': 'Lost Map', 'M': 'Mysterious Road Signs',
}
# ICPC 颜色：避免灰白，滚榜里每格颜色可辨
PROBLEM_COLORS = ['blue', 'green', 'red', 'yellow', 'purple', 'orange', 'teal', 'pink',
                  'cyan', 'brown', 'magenta', 'lime', 'navy']

# ── 队伍：真实高校队名（中文） ──
TEAM_NAMES = [
    ('001', '北京大学', 'PKU'), ('002', '清华大学', 'THU'), ('003', '复旦大学', 'FUDAN'),
    ('004', '上海交通大学', 'SJTU'), ('005', '浙江大学', 'ZJU'), ('006', '南京大学', 'NJU'),
    ('007', '中国科学技术大学', 'USTC'), ('008', '西安交通大学', 'XJTU'), ('009', '哈尔滨工业大学', 'HIT'),
    ('010', '同济大学', 'TONGJI'), ('011', '东南大学', 'SEU'), ('012', '武汉大学', 'WHU'),
    ('013', '华中科技大学', 'HUST'), ('014', '中山大学', 'SYSU'), ('015', '四川大学', 'SCU'),
    ('016', '电子科技大学', 'UESTC'), ('017', '北京航空航天大学', 'BUAA'), ('018', '西北工业大学', 'NWPU'),
    ('019', '湖南大学', 'HNU'), ('020', '重庆大学', 'CQU'), ('021', '山东大学', 'SDU'),
    ('022', '厦门大学', 'XMU'), ('023', '吉林大学', 'JLU'), ('024', '大连理工大学', 'DLUT'),
    ('025', '中南大学', 'CSU'), ('026', '湖南科技大学', 'HNUST'), ('027', '兰州大学', 'LANZHOU'),
    ('028', '北京理工大学', 'BIT'), ('029', '南京航空航天大学', 'NUAA'), ('030', '南京理工大学', 'NJUST'),
    ('031', '西南交通大学', 'SWJTU'), ('032', '华东师范大学', 'ECNU'), ('033', '北京师范大学', 'BNU'),
    ('034', '中国农业大学', 'CAU'), ('035', '华南理工大学', 'SCUT'), ('036', '深圳大学', 'SZU'),
    ('037', '杭州电子科技大学', 'HDU'), ('038', '南京邮电大学', 'NJUP'), ('039', '桂林电子科技大学', 'GUET'),
    ('040', '西安电子科技大学', 'XDU'),
]

# ── 难度：越靠后的题越难（ordinal 越大越难被解出） ──
DIFFICULTY = [0.95, 0.85, 0.75, 0.68, 0.60, 0.54, 0.48, 0.43, 0.38, 0.33, 0.28, 0.22, 0.16]

# ── judgement type（ICPC 标准） ──
JT = {'compile-error': 1, 'runtime-error': 3, 'time-limit-exceeded': 4,
      'accepted': 2, 'wrong-answer': 5, 'memory-limit-exceeded': 6, 'output-limit-exceeded': 7,
      'idlenotfound': 8, 'incomplete': 9, 'run-error': 10, 'no-output': 11, 'rejected': 12,
      'validation-error': 13, 'fetch-error': 14, 'no-committee': 15}
VERDICTS = {v: k for k, v in JT.items()}   # id → 名称（assembler 用 judgement_type_id）


def main():
    random.seed(20261004)  # 固定种子 → 数据可复现

    start = datetime(2026, 10, 4, 9, 0, 0, tzinfo=CST)
    out = []

    def emit(kind, eid, data):
        out.append({'type': kind, 'id': eid, 'data': data})
        print(json.dumps(out[-1], ensure_ascii=False), file=sys.stdout)

    # ── 1. contest ──
    emit('contest', 'master', {
        'name': '2026 秋季集训队选拔赛',
        'shortname': 'AUTUMN26',
        'start': start.isoformat(),
        'end': (start + timedelta(seconds=DURATION)).isoformat(),
        'duration': DURATION,
        'penalty_time': PENALTY,
        'scoreboard_freeze_duration': FREEZE_AT,
        'scoreboard_thaw_time': (start + timedelta(seconds=DURATION + 3600)).isoformat(),
    })

    # ── 2. problems（ordinal 从 1 开始） ──
    for idx, pid in enumerate(PROBLEM_IDS):
        # label 字段是必需的：assembler 的 problemOrder 与 problemIdToLabel 都读它
        # （EventFeedService 产出时 id 与 label 同为 A/B/C…）
        emit('problems', pid, {
            'id': pid,
            'label': pid,
            'ordinal': idx + 1,
            'name': PROBLEM_NAMES[pid],
            'color': PROBLEM_COLORS[idx],
            'time_limit': 2,
        })

    # ── 3. judgement-types ──
    for k, v in JT.items():
        # id 与 judgements 里的 judgement_type_id 必须是同一套字符串
        # （assembler 用这个 id 建 penaltyJudgementTypes，键不一致就认不出罚分）
        jt_id = 'AC' if k == 'accepted' else k
        emit('judgement-types', jt_id,
             {'name': k, 'penalty': k != 'accepted', 'verdict_ac': k == 'accepted'})

    # ── 4. teams ──
    for tid, name, abbr in TEAM_NAMES[:N_TEAMS]:
        emit('teams', tid, {'id': tid, 'name': name, 'organization_id': None, 'display_name': name})
        emit('organizations', 'org-' + tid, {'id': 'org-' + tid, 'name': name, 'icpc_id': None,
                                             'country': 'CHN', 'team_type': 'participant'})

    # ── 5. 先算每队解出量，再造提交 ──
    # 目标：排名梯队自然 —— 头部 3 队解 9-11 题，中段 6-8，尾部 1-3，还有零解题队
    plan = []
    for i in range(N_TEAMS):
        tier = i / max(1, N_TEAMS - 1)
        expected = 11.0 - tier * 10.2           # 11 → 0.8
        plan.append(max(0, min(N_PROBLEMS, int(round(expected + random.uniform(-0.7, 0.7))))))
    # 保证有 2-3 支零解题队（滚榜要扫过它们）
    for i in (N_TEAMS - 1, N_TEAMS - 2):
        plan[i] = 0
    random.shuffle(plan)
    # 头部必须有队解出 M 题（保证最后有 award 步）
    plan[0] = 12
    plan[1] = 11
    plan[2] = 10
    print(f'# 队伍解题分布: {sorted(plan, reverse=True)}', file=sys.stderr)

    submissions = []
    judgements = []
    sub_seq = 0

    for ti, (tid, tname, abbr) in enumerate(TEAM_NAMES[:N_TEAMS]):
        want = plan[ti]
        # 每支队伍尝试的题目集合：先易后难
        order = sorted(range(N_PROBLEMS), key=lambda k: (random.random() * 0.4 + k) / (k + 1))
        solved = 0
        for pi in order:
            if solved >= want:
                break
            pid = PROBLEM_IDS[pi]
            # 难度决定 AC 概率。头部队伍（解题多）对简单题几乎必过，
            # 否则"目标 12 题"会实际只解出 7 题，榜首不够真实。
            strength = tier_of(plan, ti, N_TEAMS)     # 0=最强
            boost = 0.35 if strength < 0.3 else 0.15
            p_solve = min(0.98, DIFFICULTY[pi] * (1.25 - 0.5 * strength) + boost)
            attempts = 0
            # 尝试若干次：越难的题错得越多
            max_try = 1 if random.random() < 0.55 else random.randint(2, 5)
            while attempts < max_try:
                attempts += 1
                sub_seq += 1
                sid = f's{sub_seq:04d}'
                # 提交时间：多数在前半程，少量落在冻结期后（滚榜要念的）。
                # 指数分布 lam：均值 = 1/lam。用 40 分钟均值 → 约 2/3 提交在前 2 小时。
                t = max(30, min(DURATION - 1, int(random.expovariate(1 / 2400.0))))
                is_last = (attempts == max_try)
                # 决定这次是否 AC
                solved_now = is_last and random.random() < p_solve
                if solved_now:
                    jt = 'accepted'
                else:
                    jt = random.choice(['wrong-answer', 'wrong-answer', 'wrong-answer',
                                        'time-limit-exceeded', 'runtime-error', 'compile-error'])
                submissions.append({'sid': sid, 'tid': tid, 'pid': pid, 't': t, 'attempts': attempts})
                judgements.append({'sid': sid, 'jt': jt, 't': t, 'pending': t >= FREEZE_AT})
                if solved_now:
                    solved += 1
                    break
            # 部分队伍会在难题上尝试后放弃（产生封榜后的失败提交）
            if solved >= want:
                continue

        # 补一部分「封榜后有提交但没解出」的队伍（滚榜要念这些）
        if random.random() < 0.55 and ti < N_TEAMS - 3:
            for _ in range(random.randint(1, 3)):
                sub_seq += 1
                sid = f's{sub_seq:04d}'
                pid = random.choice(PROBLEM_IDS)
                t = random.randint(FREEZE_AT, DURATION - 1)
                jt = random.choice(['wrong-answer', 'wrong-answer', 'time-limit-exceeded'])
                submissions.append({'sid': sid, 'tid': tid, 'pid': pid, 't': t, 'attempts': 1})
                judgements.append({'sid': sid, 'jt': jt, 't': t, 'pending': True})

    # ── 6. 精确控制冻结期提交数到 TARGET_PENDING ──
    pending_now = sum(1 for j in judgements if j['pending'])
    # 差值调整：多了就改最早的，多了就补
    post = [j for j in judgements if j['pending']]
    pre = [j for j in judgements if not j['pending']]
    while pending_now > TARGET_PENDING and post:
        j = post.pop(random.randint(0, len(post) - 1))
        j['pending'] = False
        j['t'] = random.randint(60, FREEZE_AT - 1)
        j['jt'] = random.choice(['wrong-answer', 'time-limit-exceeded', 'runtime-error'])
        pending_now -= 1
    while pending_now < TARGET_PENDING:
        sub_seq += 1
        sid = f's{sub_seq:04d}'
        tid, _, _ = TEAM_NAMES[random.randint(0, N_TEAMS - 1)][0], None, None
        tid = TEAM_NAMES[random.randint(0, N_TEAMS - 1)][0]
        pid = random.choice(PROBLEM_IDS)
        t = random.randint(FREEZE_AT, DURATION - 1)
        submissions.append({'sid': sid, 'tid': tid, 'pid': pid, 't': t, 'attempts': 1})
        judgements.append({'sid': sid, 'jt': 'wrong-answer', 't': t, 'pending': True})
        pending_now += 1

    print(f'# 提交总数 {len(submissions)}，冻结期（pending）{pending_now}', file=sys.stderr)

    # 提交与 judgement 事件：judgement 晚于 submission（评测耗时）
    for s in submissions:
        emit('submissions', s['sid'], {
            'id': s['sid'], 'team_id': s['tid'], 'problem_id': s['pid'],
            'language': 'cpp', 'time': (start + timedelta(seconds=s['t'])).isoformat(),
            'contest_time': s['t'],
            'judged': True,   # 全量：有 judgement 的都标 judged=true
        })
    for j in judgements:
        emit('judgements', j['sid'], {
            'id': j['sid'], 'submission_id': j['sid'],
            # assembler 认的 AC 标识是 'AC' / 'correct'（或 verdict_ac=true）。
            # ICPC 标准 feed 用 'accepted'，EventFeedService 输出时映射成 'AC'，
            # 这里保持与 EventFeedService 一致，否则所有 AC 都会被当成未通过。
            'judgement_type_id': 'AC' if j['jt'] == 'accepted' else j['jt'],
            'contest_time': j['t'] + 30,   # 评测有延迟
            'verdict_ac': j['jt'] == 'accepted',
        })

    # ── 7. state：冻结边界由这里表达 ──
    emit('state', 'master', {
        'started': start.isoformat(),
        'ended': (start + timedelta(seconds=DURATION)).isoformat(),
        'frozen': (start + timedelta(seconds=FREEZE_AT)).isoformat(),
        'thawed': None,
        'final': True,
        'ended_time': DURATION,
        'frozen_time': FREEZE_AT,
    })


def tier_of(plan, ti, n):
    """队伍实力层（0=最强）。"""
    return plan[ti] / max(1, max(plan))


if __name__ == '__main__':
    main()
