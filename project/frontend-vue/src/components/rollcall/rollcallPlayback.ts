import type { ResolverPlanStep, RollcallAnnouncement } from '../../types/rollcallKernel'
import { cellKey, copyResults, rankTeams } from './rollcallModel'
import type { RollcallEvent, RollcallPlan } from './rollcallPlanner'

/** Business transitions shared by the keyboard, remote controls and auto clock. No DOM/timers. */
export class RollcallPlayback {
  cursor = 0
  currentRow: number
  phase: 'ready' | 'moving' | 'award' | 'complete' = 'ready'
  results: RollcallPlan['model']['data']['results']
  order: string[]
  focus: { team: string; problem: string } | null = null
  announcement: RollcallAnnouncement | null = null
  lastEvent: ResolverPlanStep | null = null
  revealed = new Set<string>()
  announced = new Set<string>()
  finalized = new Set<string>()
  private queued = false

  constructor(readonly plan: RollcallPlan, public giveAwards = true) {
    this.results = copyResults(plan.model.data.results)
    this.order = [...plan.model.data.initialOrder]
    this.currentRow = this.order.length - 1
    this.drainInternal()
  }

  get visibleSteps(): ResolverPlanStep[] {
    return this.plan.events.filter((e): e is ResolverPlanStep =>
      e.k === 'row' || e.k === 'reveal' || (e.k === 'award' && this.giveAwards))
  }

  get step() {
    return this.plan.events.slice(0, this.cursor)
      .filter(e => e.k === 'row' || e.k === 'reveal' || (e.k === 'award' && this.giveAwards)).length
  }

  private drainInternal() {
    while (this.cursor < this.plan.events.length) {
      const e = this.plan.events[this.cursor]!
      if (e.k === 'finalize') {
        this.finalized.add(e.team)
        this.currentRow = e.row - 1
      } else if (e.k === 'complete') {
        this.phase = 'complete'
        this.currentRow = -1
      } else if (e.k !== 'award' || this.giveAwards) break
      this.cursor++
    }
  }

  private apply(e: ResolverPlanStep) {
    this.lastEvent = e
    this.currentRow = e.row
    this.focus = { team: e.team, problem: e.problem ?? '' }
    if (e.k === 'reveal') {
      this.results[e.team]![e.problem!] = { ...e.result! }
      this.revealed.add(cellKey(e.team, e.problem!))
      this.order = rankTeams(this.results, this.plan.model.data)
      const occupant = this.order[e.row]!
      if (occupant !== e.team) {
        // Selection belongs to the processing row before any rank animation starts.
        // lastEvent still identifies the revealed cell for its flash and replay.
        this.focus = { team: occupant, problem: '' }
      }
    }
    this.announcement = e.k === 'award' ? e.announcement! : null
    if (this.announcement) this.announced.add(this.announcement.id)
    this.phase = e.k === 'award' ? 'award' : 'moving'
  }

  advance() {
    if (this.phase === 'complete') return
    if (this.phase === 'moving') { this.queued = true; return }
    if (this.phase === 'award') {
      this.announcement = null
      this.phase = 'ready'
      this.drainInternal()
      return // Dismissing a card never reveals or selects another team.
    }
    this.drainInternal()
    const e = this.plan.events[this.cursor]
    if (!e || e.k === 'finalize' || e.k === 'complete') return
    this.cursor++
    this.apply(e)
  }

  settle() {
    if (this.phase !== 'moving') return
    const revealed = this.lastEvent
    this.phase = 'ready'
    // Keep the completed row as the camera anchor until the next select event.
    // Finalization itself does not produce another user-visible click.
    this.drainInternal()
    const next = this.plan.events[this.cursor]
    if (revealed?.k === 'reveal' && next?.k === 'row' && next.row === revealed.row
        && next.team !== revealed.team) {
      // Focus already transferred before the climb. Acknowledge its row event
      // without another click or revealing the displaced team's next cell.
      this.cursor++
      this.apply(next)
      this.phase = 'ready'
      this.queued = false
      return
    }
    if (this.queued) {
      this.queued = false
      this.advance()
    }
  }

  cancelQueued() { this.queued = false }

  setAwards(on: boolean) {
    if (this.giveAwards === on) return
    this.giveAwards = on
    if (!on && this.phase === 'award') {
      this.phase = 'ready'
      this.announcement = null
    }
    // Do not consume finalization here: changing an option must preserve the current row.
  }

  begin() {
    this.cursor = 0
    this.currentRow = this.plan.model.data.initialOrder.length - 1
    this.results = copyResults(this.plan.model.data.results)
    this.order = [...this.plan.model.data.initialOrder]
    this.focus = null
    this.announcement = null
    this.lastEvent = null
    this.revealed.clear(); this.announced.clear(); this.finalized.clear()
    this.queued = false
    this.phase = 'ready'
    this.drainInternal()
  }

  reverse() {
    this.queued = false
    if (this.phase === 'award') {
      this.announcement = null
      this.phase = 'ready'
      return
    }
    let target = this.cursor - 1
    while (target >= 0) {
      const e = this.plan.events[target]!
      if (e.k === 'row' || e.k === 'reveal' || (e.k === 'award' && this.giveAwards)) break
      target--
    }
    // Undo the last visible event and deterministically reconstruct its predecessor.
    this.begin()
    while (this.cursor < Math.max(0, target)) {
      const e: RollcallEvent = this.plan.events[this.cursor++]!
      if (e.k === 'finalize') { this.finalized.add(e.team); this.currentRow = e.row - 1 }
      else if (e.k !== 'complete' && (e.k !== 'award' || this.giveAwards)) this.apply(e)
    }
    if (!this.announcement && this.lastEvent) this.phase = 'moving'
  }
}
