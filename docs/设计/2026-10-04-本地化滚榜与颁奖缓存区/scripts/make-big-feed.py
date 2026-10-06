#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
造一份 ICPC Contest API 标准 event feed（NDJSON），用于滚榜演示/压测。

规模（默认校赛级）：120 队 × 13 题，约 3000 提交，其中约 260 条落在冻结期内。
对比 icpc-resolver-clone 的 demo（20 队 / 18 pending）—— 队伍 6 倍、
待揭晓 14 倍。真实的校赛/省赛都是这个量级（100~150 队、3000+ 提交）。

用法：
    python3 make-big-feed.py                      # 默认 120 队校赛规模
    python3 make-big-feed.py --teams 200          # 更大规模
    python3 make-big-feed.py --problems 11         # 11 题（A~K，ICPC 常见）
    python3 make-big-feed.py --pending 400         # 手动指定待揭晓条数
    python3 make-big-feed.py --out /tmp/feed.ndjson

    # 灌进槽位 1
    sudo docker exec -i nekovisi-backend sh -c \\
      'mkdir -p /app/data/<contestId>/resolver && cat > /app/data/<contestId>/resolver/last-good-event-feed.ndjson' \\
      < /tmp/feed.ndjson
    curl -X POST '.../api/rollcall/snapshot-from-cache/<contestId>?slot=1&source=last_good&overwrite=true'

语义（必须与 EventFeedService 产出一致，否则 assembler 语义会跑偏）：
  · contest    事件带 penalty / start / duration / scoreboard_freeze_duration
  · problems   事件带 label（题号，assembler 的 problemOrder 读它）+ ordinal + color
  · teams      事件带 id / name / organization_id
  · submissions 每条带 contest_time（比赛相对秒）/ judged
  · judgements 每条带 judgement_type_id / submission_id / verdict_ac
    —— **全量输出，冻结期内的 judgement 也不能删**（冻结由 state.frozen 表达）
  · state      事件带 ended / frozen / final / frozen_time
"""

import argparse
import json
import random
import sys
from datetime import datetime, timedelta, timezone

CST = timezone(timedelta(hours=8))

# ── 默认规模：校赛级 ──
DEF_TEAMS = 120
DEF_PROBLEMS = 13
DEF_PENDING = 260          # 冻结期内的提交数（滚榜要揭晓的步数）
DURATION = 5 * 3600        # 5 小时比赛
FREEZE_AT = 4 * 3600       # 4 小时封榜（最后 1 小时不显示）
PENALTY = 20
PENDING_AC_RATIO = 0.32    # 待揭晓里约三分之一是 AC —— 真实的封榜揭晓最紧张的就是这个

# ── 题号 A..（N_PROBLEMS 个） ──
PROBLEM_NAMES = [
    'A + B Problem', 'Brackets', 'Circular DNA', 'Digit Division', 'Eeny Meeny',
    'Frozen Rose', 'Great Circle', 'Hanoi Trouble', 'Island Hopping', 'Jigsaw Present',
    'Knockout Tournament', 'Lost Map', 'Mysterious Road Signs', 'Nested Dolls',
    'Overlapping Squares', 'Pyramid Scheme',
]
PROBLEM_COLORS = ['blue', 'green', 'red', 'yellow', 'purple', 'orange', 'teal', 'pink',
                  'cyan', 'brown', 'magenta', 'lime', 'navy', 'olive', 'maroon', 'gray']

# ── 队伍名池：真实高校（够 200 支用） ──
SCHOOLS = [
    '北京大学', '清华大学', '复旦大学', '上海交通大学', '浙江大学', '南京大学',
    '中国科学技术大学', '西安交通大学', '哈尔滨工业大学', '同济大学',
    '东南大学', '武汉大学', '华中科技大学', '中山大学', '四川大学',
    '电子科技大学', '北京航空航天大学', '西北工业大学', '湖南大学', '重庆大学',
    '山东大学', '厦门大学', '吉林大学', '大连理工大学', '中南大学',
    '湖南科技大学', '兰州大学', '北京理工大学', '南京航空航天大学', '南京理工大学',
    '西南交通大学', '华东师范大学', '北京师范大学', '中国农业大学', '华南理工大学',
    '深圳大学', '杭州电子科技大学', '南京邮电大学', '桂林电子科技大学', '西安电子科技大学',
    '北京邮电大学', '华东理工大学', '华南师范大学', '西北大学', '东北大学',
    '江苏大学', '合肥工业大学', '南开大学', '天津大学', '厦门理工学院',
    '福州大学', '安徽大学', '南昌大学', '郑州大学', '河北工业大学',
    '太原理工大学', '内蒙古大学', '辽宁大学', '延边大学', '石河子大学',
    '新疆大学', '青海大学', '宁夏大学', '西藏大学', '广西大学',
    '海南大学', '西南大学', '云南大学', '贵州大学', '长安大学',
    '东北师范大学', '西北师范大学', '华中师范大学', '首都师范大学', '上海师范大学',
    '江苏师范大学', '浙江师范大学', '安徽师范大学', '曲阜师范大学', '河南大学',
    '湖北大学', '湖南师范大学', '四川师范大学', '山东师范大学', '山西大学',
    '内蒙古科技大学', '河南科技大学', '青岛科技大学', '杭州师范大学', '温州大学',
    '宁波大学', '绍兴文理学院', '江苏科技大学', '南京信息工程大学', '成都信息工程大学',
    '西安石油大学', '西安工业大学', '成都理工大学', '西南石油大学', '重庆邮电大学',
    '南京邮电大学二', '桂林理工大学', '武汉工程大学', '武汉纺织大学', '湖北工业大学',
    '江苏科技大学二', '盐城工学院', '淮阴工学院', '南通大学', '常熟理工学院',
    '齐鲁工业大学', '山东科技大学', '青岛理工大学', '河北科技大学', '燕山大学',
    '沈阳工业大学', '大连海事大学', '大连交通大学', '兰州交通大学', '兰州理工大学',
]

# ── 难度：ordinal 越大越难（每队的解题上限） ──
# 13 题的校赛档位：头部 8-10 题，中段 4-6，尾部 0-2
DIFFICULTY_13 = [0.96, 0.90, 0.84, 0.78, 0.72, 0.66, 0.60, 0.54,
                 0.47, 0.40, 0.32, 0.24, 0.16]

# ── judgement type（ICPC 标准） ──
JT = {'compile-error': 1, 'runtime-error': 3, 'time-limit-exceeded': 4,
      'accepted': 2, 'wrong-answer': 5, 'memory-limit-exceeded': 6, 'output-limit-exceeded': 7,
      'idlenotfound': 8, 'incomplete': 9, 'run-error': 10, 'no-output': 11, 'rejected': 12}
VERDICTS = {v: k for k, v in JT.items()}

WA_POOL = ['wrong-answer', 'wrong-answer', 'wrong-answer',
           'time-limit-exceeded', 'runtime-error', 'compile-error']


def build_teams(n):
    """取前 n 所学校，id 补齐到 3 位；超过池子时加「二队」后缀。"""
    teams = []
    for i in range(n):
        school = SCHOOLS[i % len(SCHOOLS)]
        round_no = i // len(SCHOOLS)          # 0=一队, 1=二队, ...
        name = school if round_no == 0 else f'{school}{["一", "二", "三", "四"][round_no]}队'
        teams.append((f'{i + 1:03d}', name))
    return teams


def solve_target(n_teams, top_solve, rng):
    """每队目标解题数：从 top_solve 线性降到 0，叠一点随机噪声。
    这是真实校赛的形状 —— 头部拉开的差距大，中后段密集。"""
    out = []
    for i in range(n_teams):
        tier = i / max(1, n_teams - 1)
        expected = top_solve - tier * (top_solve - 0.7)
        out.append(max(0, min(top_solve, int(round(expected + rng.uniform(-0.8, 0.8))))))
    return out


def main():
    ap = argparse.ArgumentParser(description='生成 ICPC event feed（滚榜演示数据）')
    ap.add_argument('--teams', type=int, default=DEF_TEAMS, help=f'队伍数（默认 {DEF_TEAMS}）')
    ap.add_argument('--problems', type=int, default=DEF_PROBLEMS, help=f'题目数（默认 {DEF_PROBLEMS}）')
    ap.add_argument('--pending', type=int, default=DEF_PENDING, help=f'冻结期提交数（默认 {DEF_PENDING}）')
    ap.add_argument('--seed', type=int, default=20261004, help='随机种子（固定则可复现）')
    ap.add_argument('--late-problems', type=int, default=3,
                help='最后几道题在冻结期前零 AC（一血落在封榜后，滚榜时才弹）')
    ap.add_argument('--ac-ratio', type=float, default=PENDING_AC_RATIO,
                    help=f'待揭晓里 AC 的比例（默认 {PENDING_AC_RATIO}）')
    ap.add_argument('--out', help='输出文件（默认 stdout）')
    args = ap.parse_args()

    n_teams, n_probs = args.teams, args.problems
    if n_probs > len(PROBLEM_NAMES):
        ap.error(f'题数上限 {len(PROBLEM_NAMES)}')
    rng = random.Random(args.seed)

    out_fh = open(args.out, 'w', encoding='utf-8') if args.out else sys.stdout

    def emit(kind, eid, data):
        out_fh.write(json.dumps({'type': kind, 'id': eid, 'data': data}, ensure_ascii=False) + '\n')

    log = lambda *a: print(*a, file=sys.stderr)

    problem_ids = [chr(ord('A') + i) for i in range(n_probs)]
    # 难度曲线按题数插值（11 题 / 13 题都要合理）
    if n_probs == len(DIFFICULTY_13):
        difficulty = DIFFICULTY_13
    else:
        base = DIFFICULTY_13
        difficulty = [base[round(i * (len(base) - 1) / max(1, n_probs - 1))] for i in range(n_probs)]

    teams = build_teams(n_teams)

    # ── 1. contest ──
    start = datetime(2026, 10, 4, 9, 0, 0, tzinfo=CST)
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

    # ── 2. problems ──
    for idx, pid in enumerate(problem_ids):
        emit('problems', pid, {
            'id': pid, 'label': pid, 'ordinal': idx + 1,
            'name': PROBLEM_NAMES[idx], 'color': PROBLEM_COLORS[idx % len(PROBLEM_COLORS)],
            'time_limit': 2,
        })

    # ── 3. judgement-types ──
    for k in JT:
        jt_id = 'AC' if k == 'accepted' else k
        emit('judgement-types', jt_id,
             {'name': k, 'penalty': k != 'accepted', 'verdict_ac': k == 'accepted'})

    # ── 4. teams ──
    for tid, name in teams:
        emit('teams', tid, {'id': tid, 'name': name, 'organization_id': None, 'display_name': name})
        emit('organizations', 'org-' + tid,
             {'id': 'org-' + tid, 'name': name, 'icpc_id': None,
              'country': 'CHN', 'team_type': 'participant'})

    # ── 5. 解题分布 ──
    # 顶部梯队上限：13 题的场子，头部队解 8-10 题比较真实
    # 让最后 --late-problems 道题**整个冻结期前没人做出来**。
    # 这样它们的一血必然发生在封榜后，滚榜时才有「揭晓那一格的瞬间」
    # 可以弹一血停顿 —— 否则生成器给每题都摊到 0-52 分的早期 AC，
    # 一血全在封榜前（已是 SOLVED+★），滚榜全程 0 次一血停顿。
    n_late = max(0, min(args.late_problems, max(0, n_probs - 1)))
    late_pids = set(problem_ids[-n_late:]) if n_late else set()
    if late_pids:
        log(f'# 封榜后一血题（冻结期前零 AC）: {"".join(sorted(late_pids))}')

    top_solve = max(6, min(n_probs, round(n_probs * 0.72)))
    plan = solve_target(n_teams, top_solve, rng)
    # 头部三队拿满，保证前排有 rich 的题格图
    plan[0] = top_solve
    plan[1] = max(0, top_solve - 1)
    plan[2] = max(0, top_solve - 2)
    # 尾部留几支零解题队（滚榜要扫过它们，也要有蓝格子）
    n_zero = max(3, n_teams // 25)
    for i in rng.sample(range(n_teams), n_zero):
        plan[i] = 0
    rng.shuffle(plan)
    log(f'# 队伍解题分布: 头部 {sorted(plan, reverse=True)[:12]} ... 尾部 {sorted(plan)[:8]}')

    # ── 6. 造提交 ──
    submissions, judgements = [], []
    sub_seq = 0
    n_probs_max = n_probs

    def add_sub(tid, pid, t, jt, solved, attempts):
        nonlocal sub_seq
        sub_seq += 1
        sid = f's{sub_seq:05d}'
        submissions.append({'sid': sid, 'tid': tid, 'pid': pid, 't': t, 'attempts': attempts})
        judgements.append({'sid': sid, 'jt': jt, 't': t,
                           'pending': t >= FREEZE_AT, 'solved': solved})
        return sid

    for ti, (tid, _name) in enumerate(teams):
        want = plan[ti]
        strength = plan[ti] / max(1, top_solve)        # 0=最强
        # 该队会尝试的题：越强的队越敢碰难题
        reach = n_probs if strength < 0.35 else n_probs if strength < 0.7 else max(3, n_probs - 3)
        order = sorted(range(n_probs), key=lambda k: (rng.random() * 0.5 + k) / (k + 1))[:reach]
        solved = 0
        for pi in order:
            if solved >= want:
                break
            pid = problem_ids[pi]
            # 封榜后一血题：冻结期前一律不出 AC（只允许 WA），把首杀留到滚榜
            if pid in late_pids:
                max_try_late = rng.randint(2, 5)
                a = 0
                while a < max_try_late:
                    a += 1
                    tt = max(30, min(DURATION - 1, int(rng.expovariate(1 / (DURATION * 0.38)))))
                    add_sub(tid, pid, tt, rng.choice(WA_POOL), False, a)
                continue
            p_solve = min(0.97, difficulty[pi] * (1.30 - 0.55 * strength)
                          + (0.30 if strength < 0.3 else 0.12))
            # 难题错得更多
            max_try = 1 if rng.random() < 0.5 else rng.randint(2, 4 if pi < 6 else 7)
            attempts = 0
            while attempts < max_try:
                attempts += 1
                # 时间分布：前期密集（指数分布，均值 2/3 比赛时长）
                t = max(30, min(DURATION - 1, int(rng.expovariate(1 / (DURATION * 0.38)))))
                is_last = attempts == max_try
                solved_now = is_last and rng.random() < p_solve
                add_sub(tid, pid, t,
                        'accepted' if solved_now else rng.choice(WA_POOL),
                        solved_now, attempts)
                if solved_now:
                    solved += 1
                    break

    # ── 7. 冻结期提交（滚榜要揭晓的部分）──
    # 两类都要有，缺一不可：
    #   a) 封榜后 AC    —— 队伍名次会变，是滚榜最紧张的观感
    #   b) 封榜后没 AC  —— 现场反馈过「这些也必须揭晓，不能消失」
    # 数量精确到 args.pending，AC 占 ac_ratio。
    #
    # 关键：AC 与失败要**分别**配额、分别落点，不能指望前面的随机分布
    # 自然产生足够的封榜后 AC（实测自然分布只出 11 条，且削减时会优先
    # 砍掉它们 —— 随机砍 414→260，被砍的正好是 83 条里的大部分）。
    already_solved = set()       # 已经 AC 的 (队,题)
    failed_try = {}              # 试过但没过 → 该题的提交记录
    for s_, j_ in zip(submissions, judgements):
        k = (s_['tid'], s_['pid'])
        if j_['solved']:
            already_solved.add(k)
        else:
            failed_try.setdefault(k, s_)

    n_ac = int(round(args.pending * args.ac_ratio))
    n_fail = args.pending - n_ac
    log(f'# 目标待揭晓: {args.pending} 条（AC {n_ac} / 未通过 {n_fail}）')

    # a) 封榜后 AC —— 给中段队伍（在榜中位，名次变化最显眼）
    #    落点：优先「试过很多次没过」的题（再交一次就过了，剧情合理），
    #    其次完全没碰过的难题（封榜后突然开题）。
    made_ac = 0
    # 按「离榜首的名次」排中段队：名次越靠后越需要 AC 来翻身，滚榜时位次变化大
    cand_teams = [i for i in range(n_teams) if 1 <= plan[i] <= top_solve]
    cand_teams.sort(key=lambda i: plan[i])          # 先给解题少的
    for ti in cand_teams:
        if made_ac >= n_ac:
            break
        tid = teams[ti][0]
        # 已试过但没过的题，按尝试次数降序（挣扎得最狠的优先）
        tried = sorted([pid for (tt, pid) in failed_try if tt == tid
                        and (tt, pid) not in already_solved],
                       key=lambda pid: -failed_try[(tid, pid)]['attempts'])
        # 没碰过的题：偏向难题（ordinal 靠后）
        fresh = [pid for pid in problem_ids
                 if (tid, pid) not in already_solved and (tid, pid) not in failed_try]
        fresh.sort(key=lambda pid: -problem_ids.index(pid))
        # 7:3 偏向「挣扎过再过」
        pool = (tried * 2 + fresh)
        if not pool:
            continue
        pid = pool[made_ac % len(pool)] if rng.random() < 0.75 else rng.choice(pool)
        if (tid, pid) in already_solved:
            continue
        prev = failed_try.get((tid, pid))
        t = rng.randint(FREEZE_AT, DURATION - 1)
        add_sub(tid, pid, t, 'accepted', True, (prev['attempts'] + 1) if prev else 1)
        already_solved.add((tid, pid))
        made_ac += 1

    # a2) AC 不够时（题都试完了）：给头部队伍开一道没碰过的难题
    ti = 0
    while made_ac < n_ac and ti < n_teams * 2:
        tid = teams[ti % n_teams][0]
        fresh = [pid for pid in problem_ids
                 if (tid, pid) not in already_solved and (tid, pid) not in failed_try]
        if fresh:
            pid = max(fresh, key=lambda p: problem_ids.index(p))   # 最难的那道
            t = rng.randint(FREEZE_AT, DURATION - 1)
            add_sub(tid, pid, t, 'accepted', True, 1)
            already_solved.add((tid, pid))
            made_ac += 1
        ti += 1

    # b) 封榜后未通过 —— 在「试过但没过」的题上补一次失败提交。
    #    覆盖尽可能多的队：滚榜时每一行都可能有蓝格子要念。
    fail_pool = [(tid, pid) for (tid, pid) in failed_try if (tid, pid) not in already_solved]
    # 每队先保底 1 条，再按尝试次数排序补剩下的
    by_team = {}
    for tid, pid in fail_pool:
        by_team.setdefault(tid, []).append(pid)
    ordered = []
    for tid in [t[0] for t in teams]:
        lst = by_team.get(tid, [])
        lst.sort(key=lambda pid: -failed_try[(tid, pid)]['attempts'])
        ordered.append((tid, lst[0]) if lst else None)
    for extra in sorted(fail_pool, key=lambda k: -failed_try[k]['attempts']):
        ordered.append(extra)

    made_fail = 0
    for item in ordered:
        if made_fail >= n_fail:
            break
        if not item:
            continue
        tid, pid = item
        prev = failed_try[(tid, pid)]
        t = rng.randint(FREEZE_AT, DURATION - 1)
        add_sub(tid, pid, t, rng.choice(WA_POOL), False, prev['attempts'] + 1)
        made_fail += 1

    # c) 补齐差额（AC 或失败不足时）
    guard = 0
    while made_fail < n_fail and guard < n_fail * 20:
        guard += 1
        cand = [(tid, pid) for (tid, pid) in failed_try
                if (tid, pid) not in already_solved]
        if not cand:
            break
        tid, pid = cand[rng.randrange(len(cand))]
        prev = failed_try[(tid, pid)]
        add_sub(tid, pid, rng.randint(FREEZE_AT, DURATION - 1),
                rng.choice(WA_POOL), False, prev['attempts'] + 1)
        made_fail += 1

    pending_now = sum(1 for j in judgements if j['pending'])
    log(f'# 造出待揭晓: {pending_now} 条（AC {made_ac} / 未通过 {made_fail}）')

    # d) 削减：多出来的**优先砍失败提交，保留 AC** ——
    #    封榜后 AC 是滚榜的看点，砍掉就没意义了。
    over = pending_now - args.pending
    if over > 0:
        fail_j = [j for j in judgements if j['pending'] and not j['solved']]
        rng.shuffle(fail_j)
        for j in fail_j[:over]:
            s_ = next(x for x in submissions if x['sid'] == j['sid'])
            j['pending'] = False
            j['t'] = rng.randint(60, FREEZE_AT - 1)
            s_['t'] = j['t']
        # 还是多（失败提交不够砍）才动 AC
        over = sum(1 for j in judgements if j['pending']) - args.pending
        if over > 0:
            ac_j = [j for j in judgements if j['pending'] and j['solved']]
            rng.shuffle(ac_j)
            for j in ac_j[:over]:
                s_ = next(x for x in submissions if x['sid'] == j['sid'])
                j['pending'] = False
                j['jt'] = rng.choice(WA_POOL)      # 改成失败，保持总提交数不变
                j['solved'] = False
                j['t'] = rng.randint(60, FREEZE_AT - 1)
                s_['t'] = j['t']

    # ── 8. 输出事件 ──
    for s in submissions:
        emit('submissions', s['sid'], {
            'id': s['sid'], 'team_id': s['tid'], 'problem_id': s['pid'],
            'language': 'cpp', 'time': (start + timedelta(seconds=s['t'])).isoformat(),
            'contest_time': s['t'], 'judged': True,
        })
    for j in judgements:
        emit('judgements', j['sid'], {
            'id': j['sid'], 'submission_id': j['sid'],
            # assembler 认的 AC 标识是 'AC'（或 verdict_ac=true）
            'judgement_type_id': 'AC' if j['jt'] == 'accepted' else j['jt'],
            'contest_time': j['t'] + 30,      # 评测有延迟
            'verdict_ac': j['jt'] == 'accepted',
        })

    # ── 9. state ──
    emit('state', 'master', {
        'started': start.isoformat(),
        'ended': (start + timedelta(seconds=DURATION)).isoformat(),
        'frozen': (start + timedelta(seconds=FREEZE_AT)).isoformat(),
        'thawed': None, 'final': True,
        'ended_time': DURATION, 'frozen_time': FREEZE_AT,
    })

    n_ac_p = sum(1 for j in judgements if j['pending'] and j['solved'])
    n_pending = sum(1 for j in judgements if j['pending'])
    log(f'# 完成: {n_teams} 队 / {n_probs} 题 / {len(submissions)} 提交 / '
        f'待揭晓 {n_pending}（AC {n_ac_p} = {n_ac_p / max(1, n_pending):.0%}）')
    if args.out:
        out_fh.close()
        log(f'# 已写入 {args.out}')


if __name__ == '__main__':
    main()
