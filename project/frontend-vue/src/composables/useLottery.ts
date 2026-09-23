// 抽奖状态机（移植自 project/frontend/src/hooks/useLottery.ts，Vue composable）
import { computed, reactive } from 'vue'

export type LotterySource = 'contest' | 'manual'
export type LotteryStatus = 'idle' | 'rolling' | 'revealing' | 'complete'

export interface LotteryRound {
  round: number
  winners: string[]
}

export interface LotteryState {
  source: LotterySource
  contestId: string | null
  names: string[]
  allowRepeat: boolean
  drawCount: number
  status: LotteryStatus
  currentWinners: string[]
  results: LotteryRound[]
  drawnNames: Set<string>
}

function initialState(): LotteryState {
  return {
    source: 'contest',
    contestId: null,
    names: [],
    allowRepeat: false,
    drawCount: 1,
    status: 'idle',
    currentWinners: [],
    results: [],
    drawnNames: new Set(),
  }
}

/** Fisher-Yates shuffle（原地） */
function shuffle<T>(arr: T[]): T[] {
  const a = [...arr]
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[a[i], a[j]] = [a[j], a[i]]
  }
  return a
}

export function useLottery() {
  const state = reactive<LotteryState>(initialState())

  function setSource(source: LotterySource) {
    state.source = source
  }

  function setContestId(id: string | null) {
    state.contestId = id
  }

  function setNames(names: string[]) {
    state.names = names
    state.drawnNames = new Set()
    state.results = []
    state.currentWinners = []
  }

  function setAllowRepeat(allow: boolean) {
    state.allowRepeat = allow
  }

  function setDrawCount(count: number) {
    state.drawCount = Math.max(1, Math.min(count || 1, state.names.length || 999))
  }

  function startDraw() {
    const available = state.allowRepeat ? state.names : state.names.filter((n) => !state.drawnNames.has(n))
    if (available.length < state.drawCount || state.status === 'rolling') return
    const winners = shuffle(available).slice(0, state.drawCount)
    state.status = 'rolling'
    state.currentWinners = winners
  }

  function completeDraw() {
    const newDrawn = new Set(state.drawnNames)
    for (const w of state.currentWinners) newDrawn.add(w)
    state.results.push({ round: state.results.length + 1, winners: [...state.currentWinners] })
    state.status = 'complete'
    state.drawnNames = newDrawn
  }

  function clearResults() {
    state.results = []
    state.drawnNames = new Set()
    state.currentWinners = []
    state.status = 'idle'
  }

  function resetStatus() {
    state.status = 'idle'
  }

  const availableNames = computed(() =>
    state.allowRepeat ? state.names : state.names.filter((n) => !state.drawnNames.has(n)),
  )

  const canDraw = computed(
    () => state.names.length > 0 && availableNames.value.length >= state.drawCount && state.status !== 'rolling',
  )

  const isExhausted = computed(
    () => !state.allowRepeat && availableNames.value.length === 0 && state.names.length > 0,
  )

  return {
    state,
    setSource,
    setContestId,
    setNames,
    setAllowRepeat,
    setDrawCount,
    startDraw,
    completeDraw,
    clearResults,
    resetStatus,
    availableNames,
    canDraw,
    isExhausted,
  }
}
