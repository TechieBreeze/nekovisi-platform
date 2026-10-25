import type { ResolverContestData } from '../types/rollcall'

/** Deterministic large board with inactive teams, failures, ties and cross-screen climbs. */
export function largeRollcallContest(count: number): ResolverContestData {
  const problems = ['A', 'B', 'C', 'D', 'E']
  const teams = Array.from({ length: count }, (_, i) => {
    const id = `T${String(i).padStart(3, '0')}`
    return { id, name: `Team ${id}`, label: id, org: '', members: [] }
  })
  const data: ResolverContestData = { contest: { name: `${count} team regression`, duration: 300 },
    problems, teams, initialOrder: teams.map(t => t.id), results: {}, pending: [], firstToSolve: {} }
  teams.forEach((team, i) => {
    const row: ResolverContestData['results'][string] = {}
    data.results[team.id] = row
    problems.forEach((problem, j) => {
      if (i % 11 === 0 || (i + j) % 4 === 0) { row[problem] = null; return }
      const time = 240 + (i * 7 + j * 11) % 59
      const solved = (i + j) % 3 !== 0
      row[problem] = { status: 'PENDING', attempts: 1, time, fts: false }
      data.pending.push({ team: team.id, problem, attempts: 1, time, solved })
      const first = data.firstToSolve![problem]
      if (solved && (!first || time < first.time)) data.firstToSolve![problem] = { team: team.id, time }
    })
  })
  return data
}
