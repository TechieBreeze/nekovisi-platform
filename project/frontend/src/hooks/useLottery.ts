import { useState, useCallback, useMemo } from 'react'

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

const initialState: LotteryState = {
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

/** Fisher-Yates shuffle (in-place) */
function shuffle<T>(arr: T[]): T[] {
  const a = [...arr]
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[a[i], a[j]] = [a[j], a[i]]
  }
  return a
}

export function useLottery() {
  const [state, setState] = useState<LotteryState>(initialState)

  const setSource = useCallback((source: LotterySource) => {
    setState((s) => ({ ...s, source }))
  }, [])

  const setContestId = useCallback((id: string | null) => {
    setState((s) => ({ ...s, contestId: id }))
  }, [])

  const setNames = useCallback((names: string[]) => {
    setState((s) => ({ ...s, names, drawnNames: new Set(), results: [], currentWinners: [] }))
  }, [])

  const setAllowRepeat = useCallback((allowRepeat: boolean) => {
    setState((s) => ({ ...s, allowRepeat }))
  }, [])

  const setDrawCount = useCallback((drawCount: number) => {
    setState((s) => ({ ...s, drawCount: Math.max(1, drawCount) }))
  }, [])

  const startDraw = useCallback(() => {
    setState((s) => {
      const available = s.allowRepeat
        ? s.names
        : s.names.filter((n) => !s.drawnNames.has(n))
      if (available.length < s.drawCount) return s

      const shuffled = shuffle(available)
      const winners = shuffled.slice(0, s.drawCount)

      return { ...s, status: 'rolling' as LotteryStatus, currentWinners: winners }
    })
  }, [])

  const completeDraw = useCallback(() => {
    setState((s) => {
      const newDrawn = new Set(s.drawnNames)
      for (const w of s.currentWinners) {
        newDrawn.add(w)
      }
      const newRound: LotteryRound = {
        round: s.results.length + 1,
        winners: s.currentWinners,
      }
      return {
        ...s,
        status: 'complete' as LotteryStatus,
        results: [...s.results, newRound],
        drawnNames: newDrawn,
      }
    })
  }, [])

  const clearResults = useCallback(() => {
    setState((s) => ({
      ...s,
      results: [],
      drawnNames: new Set(),
      currentWinners: [],
      status: 'idle' as LotteryStatus,
    }))
  }, [])

  const resetStatus = useCallback(() => {
    setState((s) => ({ ...s, status: 'idle' as LotteryStatus }))
  }, [])

  const availableNames = useMemo(
    () => (state.allowRepeat ? state.names : state.names.filter((n) => !state.drawnNames.has(n))),
    [state.allowRepeat, state.names, state.drawnNames]
  )

  const canDraw = state.names.length > 0 && availableNames.length >= state.drawCount && state.status !== 'rolling'
  const isExhausted = !state.allowRepeat && availableNames.length === 0 && state.names.length > 0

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
