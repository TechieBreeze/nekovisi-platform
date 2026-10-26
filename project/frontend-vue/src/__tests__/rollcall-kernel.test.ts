import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { mountResolver } from '../components/rollcall/resolverKernel'
import type { ProblemResult, ResolverContestData } from '../types/rollcall'
import type { ResolverKernel } from '../types/rollcallKernel'
import { DEMO_ROLLCALL_DATA } from '../data/demoRollcallData'

const cell = (status: NonNullable<ProblemResult>['status'], time: number): ProblemResult =>
  ({ status, time, attempts: 1, fts: false })

export function climbingContest(): ResolverContestData {
  return {
    contest: { name: 'Regression', duration: 300 }, problems: ['A', 'B'],
    teams: ['X', 'Y'].map(id => ({ id, name: id, label: id, org: '', members: [] })),
    initialOrder: ['X', 'Y'],
    results: { X: { A: cell('PENDING', 250), B: null },
      Y: { A: cell('PENDING', 260), B: cell('PENDING', 270) } },
    pending: [{ team: 'X', problem: 'A', time: 250, attempts: 1, solved: true },
      { team: 'Y', problem: 'A', time: 260, attempts: 1, solved: true },
      { team: 'Y', problem: 'B', time: 270, attempts: 1, solved: true }],
  }
}

describe('rollcall kernel business regressions', () => {
  let kernel: ResolverKernel | undefined
  beforeEach(() => {
    vi.useFakeTimers()
    vi.spyOn(Range.prototype, 'getBoundingClientRect').mockReturnValue({ width: 0 } as DOMRect)
    document.body.innerHTML = '<div id="root"></div>'
  })
  afterEach(() => { kernel?.destroy(); kernel = undefined; vi.clearAllTimers(); vi.restoreAllMocks(); vi.useRealTimers() })
  function mount(data: ResolverContestData) {
    kernel = mountResolver(document.getElementById('root')!, data, { showHud: false })
    return kernel
  }

  it('lets displaced teams finish the original row before giving medals', () => {
    const plan = mount(climbingContest()).getPlan()
    expect(plan.map(s => `${s.k}:${s.team}${s.problem ? '.' + s.problem : ''}`)).toEqual([
      'row:Y', 'reveal:Y.A', 'row:X', 'reveal:X.A', 'row:Y', 'reveal:Y.B',
      'row:X', 'award:X', 'row:Y', 'award:Y',
    ])
  })

  it('retains a first solve when a later failed cell finishes the team', () => {
    const d = climbingContest()
    d.problems.push('C', 'D')
    d.results.X = { A: null, B: null, C: cell('SOLVED', 30), D: cell('SOLVED', 40) }
    d.results.Y.C = null; d.results.Y.D = null
    d.pending = d.pending.filter(p => p.team === 'Y').map(p => ({ ...p, solved: p.problem === 'A' }))
    d.firstToSolve = { A: { team: 'Y', time: 260 } }
    const plan = mount(d).getPlan()
    expect(plan.filter(s => s.k === 'award').map(s => [s.team, s.why])).toEqual([
      ['Y', 'first'], ['Y', 'medal'], ['X', 'medal'],
    ])
  })

  it('visits and awards a solved team even when there are no pending cells', () => {
    const d = climbingContest()
    d.teams = d.teams.slice(0, 1); d.initialOrder = ['X']; d.pending = []
    d.results = { X: { A: cell('SOLVED', 30), B: null } }
    expect(mount(d).getPlan().map(s => [s.k, s.team])).toEqual([['row', 'X'], ['award', 'X']])
  })

  it('previews and blinks the next cell on selection without revealing it', () => {
    const k = mount(climbingContest())
    k.advance(); settle()
    expect(k.getState().cur).toEqual({ team: 'Y', problem: 'A' })
    expect(document.querySelector('.row[data-team="Y"] .cube.blink')?.getAttribute('data-p')).toBe('A')
    expect((document.querySelector('#ifbox') as HTMLElement).style.display).not.toBe('none')
    expect(k.getDebug().revealed).toHaveLength(0)
  })

  function settle() {
    for (let i = 0; i < 1000 && kernel?.getState().phase === 'moving'; i++) vi.advanceTimersByTime(40)
  }
  function finish(k: ResolverKernel) {
    for (let i = 0; i < 2000 && !k.getState().complete; i++) { k.advance(); settle() }
    expect(k.getState().complete).toBe(true)
  }

  it('switches the DOM focus before moving rows and keeps it on the displaced team', () => {
    const k = mount(climbingContest())
    k.advance(); settle()
    const rising = document.querySelector('.row[data-team="Y"]') as HTMLElement
    const displaced = document.querySelector('.row[data-team="X"]') as HTMLElement
    const startY = rising.style.transform, startX = displaced.style.transform
    k.advance()
    expect(k.getState().cur).toEqual({ team: 'X', problem: 'A' })
    expect(rising.classList.contains('focus')).toBe(false)
    expect(displaced.classList.contains('focus')).toBe(true)
    expect(rising.style.transform).toBe(startY)
    expect(displaced.style.transform).toBe(startX)
    expect(k.getState().phase).toBe('moving')
    expect(k.getDebug().order.map(t => t.id)).toEqual(['Y', 'X'])
    const camera = k.getDebug().scrollTarget
    vi.advanceTimersByTime(40)
    expect(rising.style.transform).not.toBe(startY)
    expect(k.getState().cur?.team).toBe('X')
    expect(displaced.classList.contains('focus')).toBe(true)
    k.advance(); k.advance(); k.advance()
    settle()
    expect(k.getState().cur?.team).toBe('X')
    expect(k.getState().step).toBe(3)
    expect(k.getDebug().scrollTarget).toBe(camera)
    expect(k.getDebug().revealed).toHaveLength(1)
  })

  it('has the same full results and announcements in manual and automatic playback', () => {
    const k = mount(DEMO_ROLLCALL_DATA)
    k.applySettings({ speed: 8 })
    finish(k)
    const expected = k.getDebug()
    k.begin(); k.applySettings({ speed: 8 }); (k as any).setAuto(true)
    for (let i = 0; i < 2000 && !k.getState().complete; i++) vi.advanceTimersByTime(1000)
    expect(k.getState().complete).toBe(true)
    expect(k.getState().auto).toBe(false)
    expect(k.getDebug().order).toEqual(expected.order)
    expect(k.getDebug().announced).toEqual(expected.announced)
    expect(k.getDebug().finalized).toHaveLength(DEMO_ROLLCALL_DATA.teams.length)
  })

  it('keeps medal card identity and score stable until dismissed and skips no cells on toggle', () => {
    const k = mount(climbingContest())
    for (let i = 0; i < 100 && k.getState().view !== 'award'; i++) { k.advance(); settle() }
    expect(k.getState().cur?.team).toBe('X')
    expect(document.querySelector('#awName')?.textContent).toBe('X')
    const order = k.getDebug().order
    k.setGiveAwards(false)
    expect(k.getState().view).toBe('board')
    expect(k.getDebug().order).toEqual(order)
    k.setGiveAwards(true)
    finish(k)
    expect(k.getDebug().order.map(t => t.id)).toEqual(['Y', 'X'])
    expect(k.getDebug().revealed).toHaveLength(3)
  })

  it('cleans keyboard handlers on remount', () => {
    mount(climbingContest()).destroy()
    const k = mount(climbingContest())
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ' }))
    settle()
    expect(k.getState().step).toBe(1)
    k.destroy(); kernel = undefined
    expect(() => window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ' }))).not.toThrow()
  })
})
