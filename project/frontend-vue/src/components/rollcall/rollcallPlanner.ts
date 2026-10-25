import type { ResolverContestData } from '../../types/rollcall'
import type { ResolverPlanStep, RollcallAnnouncement, RollcallMedal } from '../../types/rollcallKernel'
import { cellKey, copyResults, normalizeRollcall, rankTeams, scoreOf } from './rollcallModel'

export type RollcallEvent = ResolverPlanStep
  | { k: 'finalize'; id: string; team: string; row: number }
  | { k: 'complete'; id: string; team: ''; row: -1 }

export function buildRollcallPlan(source: ResolverContestData) {
  const model = normalizeRollcall(source)
  const { data, finalResults } = model
  const results = copyResults(data.results)
  const remaining = new Set(model.pendingCells)
  const firsts = new Map<string, string[]>()
  const finalOrder = rankTeams(finalResults, data)
  const events: RollcallEvent[] = []
  let order = [...data.initialOrder]
  let row = order.length - 1
  let selected: string | null = null
  const add = (event: Omit<ResolverPlanStep, 'id'>) => {
    events.push({ ...event, id: `${events.length}:${event.k}:${event.team}` })
  }
  const medalFor = (team: string, rank: number, solved: number): RollcallMedal | null => {
    if (!solved) return null
    if (data.medals) return data.medals[team] ?? null
    // Compatibility for old snapshots/demo; new server snapshots carry configured medals.
    return rank < 4 ? 'gold' : rank < 8 ? 'silver' : rank < 12 ? 'bronze' : null
  }
  while (row >= 0) {
    const team = order[row]!
    if (selected !== team) {
      add({ k: 'row', team, row })
      selected = team
    }
    const problem = data.problems.find(p => remaining.has(cellKey(team, p)))
    if (problem !== undefined) {
      const result = { ...finalResults[team]![problem]! }
      const fts = result.status === 'SOLVED' && data.firstToSolve?.[problem]?.team === team
      result.fts = fts
      if (fts) firsts.set(team, [...(firsts.get(team) ?? []), problem])
      results[team]![problem] = result
      remaining.delete(cellKey(team, problem))
      add({ k: 'reveal', row, team, problem, solved: result.status === 'SOLVED', fts, result })
      const before = order
      order = rankTeams(results, data)
      if (order.indexOf(team) > row || before.slice(row + 1).some((id, i) => order[row + 1 + i] !== id)) {
        throw new Error(`揭晓破坏已完成名次：${team}/${problem}`)
      }
      continue // The original row stays active, including when this was the team's last cell.
    }
    const score = scoreOf(results, team, data.problems, data.contest.penaltyTime)
    if (finalOrder[row] !== team) throw new Error(`队伍名次尚未稳定：${team}`)
    const medal = medalFor(team, row, score.solved)
    const announce = (kind: 'first' | 'medal', problems: string[]) => {
      const announcement: RollcallAnnouncement = {
        id: `${kind}:${team}`, team, kind, rank: row, solved: score.solved,
        penalty: score.penalty, medal: kind === 'medal' ? medal : null, problems,
      }
      const org = data.teams.find(t => t.id === team)!.org
      if (kind === 'medal' && org
          && finalOrder.find(id => data.teams.find(t => t.id === id)!.org === org) === team) {
        announcement.organizationChampion = org
      }
      add({ k: 'award', row, team, why: kind, announcement })
    }
    const problems = firsts.get(team) ?? []
    if (problems.length) announce('first', problems)
    if (medal) announce('medal', [])
    events.push({ k: 'finalize', id: `finalize:${team}`, row, team })
    row--
    selected = null
  }
  if (remaining.size) throw new Error('滚榜结束仍存在未揭晓题格')
  events.push({ k: 'complete', id: 'complete', team: '', row: -1 })
  return { model, events, finalOrder }
}

export type RollcallPlan = ReturnType<typeof buildRollcallPlan>
