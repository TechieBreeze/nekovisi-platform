import { useEffect } from 'react'
import { useNavigate } from 'react-router-dom'
import { ArrowLeft, Dice5 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { useLottery } from '@/hooks/useLottery'
import { SlotMachine } from '@/components/lottery/SlotMachine'
import { CountSelector } from '@/components/lottery/CountSelector'
import { ResultPanel } from '@/components/lottery/ResultPanel'
import { LotterySettingsPanel } from '@/components/lottery/LotterySettingsPanel'

export function LotteryPage() {
  const lottery = useLottery()
  const navigate = useNavigate()

  // Keyboard shortcuts
  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement)?.tagName
      if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return

      if (e.key === ' ' || e.key === 'Enter') {
        e.preventDefault()
        if (lottery.canDraw && lottery.state.status !== 'rolling') {
          lottery.startDraw()
        }
      }
      if (e.key === 'Escape') {
        navigate('/')
      }
    }
    window.addEventListener('keydown', handler)
    return () => window.removeEventListener('keydown', handler)
  }, [lottery.state.status, lottery.canDraw, navigate, lottery])

  // Auto reset status after animation completes
  useEffect(() => {
    if (lottery.state.status === 'complete') {
      const timer = setTimeout(() => lottery.resetStatus(), 1500)
      return () => clearTimeout(timer)
    }
  }, [lottery.state.status, lottery])

  return (
    <div className="h-screen w-screen bg-gradient-to-br from-slate-50 via-white to-blue-50/30 flex">
      {/* Left panel: settings */}
      <div className="w-80 border-r bg-white/80 backdrop-blur flex flex-col shrink-0 shadow-sm">
        {/* Header */}
        <div className="h-14 px-4 flex items-center gap-3 border-b border-slate-100 shrink-0">
          <Button
            variant="ghost"
            size="icon"
            onClick={() => navigate('/')}
            aria-label="返回主页"
            className="h-8 w-8"
          >
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <Dice5 className="h-4 w-4 text-blue-500" />
          <span className="text-base font-semibold text-slate-900">抽奖</span>
        </div>

        {/* Settings content */}
        <div className="flex-1 overflow-auto p-4">
          <LotterySettingsPanel
            source={lottery.state.source}
            contestId={lottery.state.contestId}
            allowRepeat={lottery.state.allowRepeat}
            onSourceChange={lottery.setSource}
            onContestChange={lottery.setContestId}
            onNamesChange={lottery.setNames}
            onAllowRepeatChange={lottery.setAllowRepeat}
          />
        </div>

        {/* Stats */}
        <div className="shrink-0 border-t px-4 py-3 text-sm text-slate-500 bg-slate-50/50">
          {lottery.state.names.length > 0 ? (
            <div className="flex items-center justify-between">
              <span>可抽 <strong className="text-slate-700">{lottery.availableNames.length}</strong> 人</span>
              <span className="text-xs text-slate-400">共 {lottery.state.names.length} 人</span>
            </div>
          ) : (
            <span className="text-slate-400">未加载名单</span>
          )}
        </div>
      </div>

      {/* Right: main lottery area */}
      <div className="flex-1 flex flex-col min-h-0" role="main">
        {/* Slot machine area */}
        <div className="flex-1 flex items-center justify-center px-12">
          <div className="w-full max-w-5xl">
            <SlotMachine
              names={lottery.availableNames}
              winners={lottery.state.currentWinners}
              status={lottery.state.status}
              onComplete={lottery.completeDraw}
            />
          </div>
        </div>

        {/* Bottom controls */}
        <div className="shrink-0 border-t bg-white/60 backdrop-blur px-8 py-5">
          <div className="max-w-5xl mx-auto flex items-center justify-between">
            <CountSelector
              value={lottery.state.drawCount}
              onChange={lottery.setDrawCount}
              max={lottery.availableNames.length}
            />

            <Button
              size="lg"
              className="rounded-full px-12 py-4 text-lg font-semibold bg-blue-600 hover:bg-blue-700 text-white shadow-lg shadow-blue-200/50 hover:shadow-blue-300/50 transition-all"
              disabled={!lottery.canDraw || lottery.state.status === 'rolling'}
              onClick={() => lottery.startDraw()}
              aria-label="开始抽奖"
            >
              {lottery.state.status === 'rolling' ? '抽取中...' : '开始抽奖'}
            </Button>

            <div className="w-[180px] text-right">
              {lottery.isExhausted && (
                <p className="text-sm text-orange-500 font-medium">全部抽完</p>
              )}
            </div>
          </div>

          {/* Results */}
          {lottery.state.results.length > 0 && (
            <div className="max-w-5xl mx-auto mt-4 pt-4 border-t border-slate-200/60">
              <ResultPanel results={lottery.state.results} onClear={lottery.clearResults} />
            </div>
          )}
        </div>
      </div>
    </div>
  )
}
