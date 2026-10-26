import { describe, expect, it } from 'vitest'
import { buildRollcallPlan } from '../components/rollcall/rollcallPlanner'
import { RollcallPlayback } from '../components/rollcall/rollcallPlayback'
import { DEMO_ROLLCALL_DATA } from '../data/demoRollcallData'
import type { ResolverContestData } from '../types/rollcall'
import { largeRollcallContest } from './rollcallFixtures'

function contest(): ResolverContestData {
  const c = (time: number) => ({ status: 'PENDING' as const, attempts: 1, time, fts: false })
  return { contest: { name: 'Test', duration: 300 }, problems: ['A', 'B'],
    teams: ['X', 'Y'].map(id => ({ id, name: id, label: id, org: '', members: [] })),
    initialOrder: ['X', 'Y'], results: { X: { A: c(250), B: null }, Y: { A: c(260), B: c(270) } },
    pending: [{ team: 'X', problem: 'A', attempts: 1, time: 250, solved: true },
      { team: 'Y', problem: 'A', attempts: 1, time: 260, solved: true },
      { team: 'Y', problem: 'B', attempts: 1, time: 270, solved: true }],
    firstToSolve: { A: { team: 'X', time: 250 }, B: { team: 'Y', time: 270 } },
  }
}

function drain(p: RollcallPlayback) {
  const seen: string[] = []
  for (let guard = 0; guard < 10000 && p.phase !== 'complete'; guard++) {
    const before = p.cursor
    if (p.phase === 'moving') p.settle()
    else p.advance()
    if (p.cursor !== before && p.lastEvent) seen.push(p.lastEvent.id)
  }
  expect(p.phase).toBe('complete')
  return seen
}

describe('row planner and playback', () => {
  it('keeps the original row through three climbs and only finalizes stable teams', () => {
    const { events } = buildRollcallPlan(contest())
    expect(events.filter(e => e.k === 'reveal').map(e => [e.team, e.row])).toEqual([
      ['Y', 1], ['X', 1], ['Y', 1],
    ])
    expect(events.filter(e => e.k === 'finalize').map(e => [e.team, e.row])).toEqual([['X', 1], ['Y', 0]])
    const lastReveal = events.findLastIndex(e => e.k === 'reveal')
    expect(events.findIndex(e => e.k === 'award')).toBeGreaterThan(lastReveal)
  })

  it('hands focus off before the climb and ignores repeated clicks during the handoff', () => {
    const p = new RollcallPlayback(buildRollcallPlan(contest()))
    p.advance(); p.settle() // row Y
    p.advance() // Y.A climbs
    expect(p.focus?.team).toBe('X')
    expect(p.lastEvent?.team).toBe('Y') // Reveal identity stays separate from selection.
    expect(p.phase).toBe('moving')
    expect(p.currentRow).toBe(1)
    const cursor = p.cursor
    p.advance(); p.advance(); p.advance()
    expect(p.cursor).toBe(cursor)
    p.settle()
    expect(p.focus?.team).toBe('X')
    expect(p.lastEvent?.k).toBe('row')
    expect(p.currentRow).toBe(1)
    expect(p.revealed.size).toBe(1)
  })

  it('retains the displaced team focus throughout the climb without another click', () => {
    const p = new RollcallPlayback(buildRollcallPlan(contest()))
    p.advance(); p.settle(); p.advance()
    expect(p.focus?.team).toBe('X')
    p.settle()
    expect(p.focus?.team).toBe('X')
    expect(p.currentRow).toBe(1)
    expect(p.revealed.size).toBe(1)
  })

  it('hands off to the original-row occupant when jumping multiple ranks and on replay', () => {
    const d = contest()
    d.teams.push({ id: 'Z', name: 'Z', label: 'Z', org: '', members: [] })
    d.initialOrder.push('Z')
    d.results.Z = { A: { status: 'PENDING', attempts: 1, time: 280, fts: false }, B: null }
    d.pending.push({ team: 'Z', problem: 'A', attempts: 1, time: 280, solved: true })
    const p = new RollcallPlayback(buildRollcallPlan(d))
    p.advance(); p.settle(); p.advance()
    expect(p.order).toEqual(['Z', 'X', 'Y'])
    expect(p.focus?.team).toBe('Y')
    expect(p.currentRow).toBe(2)
    p.reverse(); p.settle()
    expect(p.focus?.team).toBe('Z')
    expect(p.revealed.size).toBe(0)
    p.advance()
    expect(p.focus?.team).toBe('Y')
    expect(p.revealed.size).toBe(1)
  })

  it('keeps focus on the revealed team when the rank does not change', () => {
    const d = contest()
    d.pending.find(s => s.team === 'Y' && s.problem === 'A')!.solved = false
    const p = new RollcallPlayback(buildRollcallPlan(d))
    p.advance(); p.settle(); p.advance()
    expect(p.order).toEqual(['X', 'Y'])
    expect(p.focus).toEqual({ team: 'Y', problem: 'A' })
    p.settle()
    expect(p.focus?.team).toBe('Y')
    expect(p.revealed.size).toBe(1)
  })

  it('changes announcement visibility without revealing or undoing a cell', () => {
    const p = new RollcallPlayback(buildRollcallPlan(contest()))
    for (let i = 0; i < 100 && p.phase !== 'award'; i++) {
      if (p.phase === 'moving') p.settle(); else p.advance()
    }
    expect(p.phase).toBe('award')
    const results = JSON.stringify(p.results), order = [...p.order], row = p.currentRow
    p.setAwards(false)
    expect(JSON.stringify(p.results)).toBe(results)
    expect(p.order).toEqual(order)
    expect(p.currentRow).toBe(row)
    expect(p.phase).not.toBe('award')
    p.setAwards(true)
    expect(JSON.stringify(p.results)).toBe(results)
    drain(p)
    expect(p.order).toEqual(['Y', 'X'])
  })

  it('replays stars and announcements after reverse and resets identically', () => {
    const p = new RollcallPlayback(buildRollcallPlan(contest()))
    const firstRun = drain(p)
    expect(p.announced).toEqual(new Set(['first:X', 'medal:X', 'first:Y', 'medal:Y']))
    p.reverse()
    expect(p.phase).not.toBe('complete')
    drain(p)
    p.begin()
    expect(p.revealed.size).toBe(0)
    expect(p.announced.size).toBe(0)
    expect(drain(p)).toEqual(firstRun)
  })

  it('has identical event order when driven automatically or manually', () => {
    const plan = buildRollcallPlan(contest())
    const manual = new RollcallPlayback(plan), auto = new RollcallPlayback(plan)
    expect(drain(auto)).toEqual(drain(manual))
    expect(auto.results).toEqual(manual.results)
    expect(auto.finalized.size).toBe(2)
  })

  it('uses the supplied problem order and merges raw submissions once', () => {
    const d = contest()
    d.problems = ['B', 'A']
    d.pending.push({ team: 'Y', problem: 'B', attempts: 2, time: 280, solved: false })
    d.results.Y.B!.attempts = 2; d.results.Y.B!.time = 280
    const { events } = buildRollcallPlan(d)
    const reveals = events.filter(e => e.k === 'reveal')
    expect(reveals.filter(e => e.team === 'Y').map(e => e.problem)).toEqual(['B', 'A'])
    expect(reveals.find(e => e.team === 'Y' && e.problem === 'B')?.result?.time).toBe(270)
    expect(reveals).toHaveLength(3)
  })

  it('uses explicit medal assignments and gives no medals to zero-solve teams', () => {
    const d = contest(); d.medals = { X: null, Y: 'bronze' }
    expect(buildRollcallPlan(d).events.filter(e => e.k === 'award' && e.why === 'medal')
      .map(e => e.announcement?.medal)).toEqual(['bronze'])
    d.pending.forEach(p => { p.solved = false })
    expect(buildRollcallPlan(d).events.filter(e => e.k === 'award')).toHaveLength(0)
  })

  it('completes an empty contest and visits every team without pending', () => {
    const d = contest(); d.pending = []
    for (const row of Object.values(d.results)) for (const p of d.problems) row[p] = null
    const p = new RollcallPlayback(buildRollcallPlan(d)); drain(p)
    expect([...p.finalized]).toEqual(['Y', 'X'])
    d.teams = []; d.initialOrder = []; d.results = {}
    expect(new RollcallPlayback(buildRollcallPlan(d)).phase).toBe('complete')
  })

  it('rejects inconsistent inputs instead of silently skipping pending cells', () => {
    const d = contest(); d.initialOrder = ['X', 'X']
    expect(() => buildRollcallPlan(d)).toThrow(/初始名次/)
    const bad = contest(); bad.pending = []
    expect(() => buildRollcallPlan(bad)).toThrow(/提交记录/)
    const missingFinal = contest()
    missingFinal.finalResults = buildRollcallPlan(missingFinal).model.finalResults
    missingFinal.finalResults!.Y.A = null
    expect(() => buildRollcallPlan(missingFinal)).toThrow(/最终成绩/)
  })

  it('keeps organization champion citations on the stable medal announcement', () => {
    const d = contest(); d.teams.forEach(t => { t.org = 'Example University' })
    const medals = buildRollcallPlan(d).events.filter(e => e.k === 'award' && e.why === 'medal')
    expect(medals.find(e => e.team === 'Y')?.announcement?.organizationChampion).toBe('Example University')
    expect(medals.find(e => e.team === 'X')?.announcement?.organizationChampion).toBeUndefined()
  })

  it('plays the bundled demo completely without mutating the input', () => {
    const original = JSON.stringify(DEMO_ROLLCALL_DATA)
    const plan = buildRollcallPlan(DEMO_ROLLCALL_DATA)
    const p = new RollcallPlayback(plan); drain(p)
    expect(p.finalized.size).toBe(DEMO_ROLLCALL_DATA.teams.length)
    expect(p.revealed.size).toBe(plan.model.pendingCells.size)
    expect(p.order).toEqual(plan.finalOrder)
    expect(JSON.stringify(DEMO_ROLLCALL_DATA)).toBe(original)
  })

  it.each([40, 120])('finishes all %i teams and every cell with a stable suffix', count => {
    const d = largeRollcallContest(count)
    const plan = buildRollcallPlan(d), p = new RollcallPlayback(plan)
    const finishedRanks = new Map<string, number>()
    for (let guard = 0; guard < 10000 && p.phase !== 'complete'; guard++) {
      if (p.phase === 'moving') p.settle(); else p.advance()
      for (const [team, rank] of finishedRanks) expect(p.order.indexOf(team)).toBe(rank)
      for (const team of p.finalized) finishedRanks.set(team, p.order.indexOf(team))
    }
    expect(p.phase).toBe('complete')
    expect(p.finalized.size).toBe(count)
    expect(p.revealed.size).toBe(d.pending.length)
    // Independent final score oracle: this fixture has one attempt per problem.
    const scored = d.teams.map((t, frozen) => {
      const ac = d.pending.filter(s => s.team === t.id && s.solved)
      return { id: t.id, n: ac.length, pen: ac.reduce((n, s) => n + s.time, 0),
        last: ac.length ? Math.max(...ac.map(s => s.time)) : -1, frozen }
    }).sort((a, b) => b.n - a.n || a.pen - b.pen || a.last - b.last || a.frozen - b.frozen)
    expect(p.order).toEqual(scored.map(t => t.id))
    expect(p.results).not.toBe(d.results)
  })
})
