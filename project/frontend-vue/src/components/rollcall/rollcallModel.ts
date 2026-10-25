import type { ProblemResult, ResolverContestData } from '../../types/rollcall'

export type Results = ResolverContestData['results']
export const cellKey = (team: string, problem: string) => `${team}\0${problem}`
export const copyResults = (results: Results): Results => JSON.parse(JSON.stringify(results))

export function scoreOf(results: Results, team: string, problems: string[], penaltyTime = 20) {
  let solved = 0, penalty = 0, lastSolve = -1
  for (const p of problems) {
    const r = results[team]?.[p]
    if (r?.status !== 'SOLVED') continue
    solved++
    penalty += r.penalty ?? r.time + penaltyTime * (r.attempts - 1)
    lastSolve = Math.max(lastSolve, r.time)
  }
  return { solved, penalty, lastSolve }
}

export function rankTeams(results: Results, data: ResolverContestData): string[] {
  const frozen = new Map(data.initialOrder.map((id, i) => [id, i]))
  return [...data.initialOrder].sort((a, b) => {
    const x = scoreOf(results, a, data.problems, data.contest.penaltyTime)
    const y = scoreOf(results, b, data.problems, data.contest.penaltyTime)
    return y.solved - x.solved || x.penalty - y.penalty || x.lastSolve - y.lastSolve
      || frozen.get(a)! - frozen.get(b)!
  })
}

export function normalizeRollcall(source: ResolverContestData) {
  const data: ResolverContestData = JSON.parse(JSON.stringify(source))
  const ids = new Set(data.teams.map(t => t.id))
  if (ids.size !== data.teams.length || data.initialOrder.length !== ids.size
      || new Set(data.initialOrder).size !== ids.size || data.initialOrder.some(id => !ids.has(id))) {
    throw new Error('滚榜队伍与初始名次不一致，请重新生成快照')
  }
  if (new Set(data.problems).size !== data.problems.length) throw new Error('滚榜题目编号重复')
  const validCell = (r: ProblemResult) => !r || (['PENDING', 'SOLVED', 'FAILED'].includes(r.status)
    && Number.isFinite(r.time) && r.time >= 0 && Number.isInteger(r.attempts) && r.attempts >= 1
    && (r.penalty === undefined || (Number.isFinite(r.penalty) && r.penalty >= 0)))
  for (const id of ids) {
    if (!data.results[id]) throw new Error(`滚榜缺少队伍 ${id} 的成绩`)
    for (const p of data.problems) {
      const r = data.results[id][p]
      if (r === undefined || !validCell(r)) throw new Error(`滚榜成绩无效：${id}/${p}`)
    }
  }
  const grouped = new Map<string, ResolverContestData['pending']>()
  for (const pending of data.pending) {
    if (!ids.has(pending.team) || !data.problems.includes(pending.problem)) {
      throw new Error(`待揭晓提交引用未知队伍或题目：${pending.team}/${pending.problem}`)
    }
    const key = cellKey(pending.team, pending.problem)
    grouped.set(key, [...(grouped.get(key) ?? []), pending])
  }
  const finalResults = data.finalResults ? copyResults(data.finalResults) : copyResults(data.results)
  const pendingCells = new Set<string>()
  for (const id of ids) {
    for (const p of data.problems) {
      const frozen = data.results[id][p]
      const submissions = grouped.get(cellKey(id, p)) ?? []
      // A known pre-freeze AC remains known even if the feed contains later submissions.
      if (frozen?.status === 'PENDING') {
        pendingCells.add(cellKey(id, p))
        if (!data.finalResults) {
          if (!submissions.length) throw new Error(`待揭晓题格没有提交记录：${id}/${p}`)
          const ac = submissions.filter(s => s.solved).sort((a, b) => a.time - b.time || a.attempts - b.attempts)[0]
          finalResults[id][p] = { ...frozen, status: ac ? 'SOLVED' : 'FAILED',
            time: ac?.time ?? frozen.time, attempts: ac?.attempts ?? frozen.attempts, fts: false }
        }
      }
      const final = finalResults[id]?.[p]
      if (final === undefined || !validCell(final) || final?.status === 'PENDING'
          || (frozen?.status === 'PENDING' && !final)
          || (frozen?.status === 'SOLVED' && final?.status !== 'SOLVED')) {
        throw new Error(`最终成绩无效：${id}/${p}，请重新生成快照`)
      }
      if (frozen?.status !== 'PENDING' && JSON.stringify(frozen) !== JSON.stringify(final)) {
        // Star flags may differ, but scores of already visible cells cannot change.
        if (frozen?.status !== final?.status || frozen?.time !== final?.time
            || frozen?.attempts !== final?.attempts || frozen?.penalty !== final?.penalty) {
          throw new Error(`已公开成绩与最终成绩不一致：${id}/${p}`)
        }
      }
    }
  }
  const warnings: string[] = []
  const initial = rankTeams(data.results, data)
  if (initial.some((id, i) => id !== data.initialOrder[i])) {
    warnings.push('旧快照初始排序已按解题数、罚时、最后 AC 时间统一校准')
    data.initialOrder = initial
  }
  return { data, finalResults, pendingCells, warnings }
}

export type RollcallModel = ReturnType<typeof normalizeRollcall>
