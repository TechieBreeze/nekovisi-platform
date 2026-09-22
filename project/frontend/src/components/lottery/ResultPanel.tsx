import { ScrollArea } from '@/components/ui/scroll-area'
import { Button } from '@/components/ui/button'
import type { LotteryRound } from '@/hooks/useLottery'

interface ResultPanelProps {
  results: LotteryRound[]
  onClear: () => void
}

export function ResultPanel({ results, onClear }: ResultPanelProps) {
  if (results.length === 0) return null

  return (
    <div className="flex items-start gap-4" aria-label="抽奖结果列表">
      <span className="text-sm font-medium text-slate-500 shrink-0 pt-0.5">历史结果</span>
      <ScrollArea className="max-h-[80px] flex-1">
        <div className="flex flex-wrap gap-x-6 gap-y-1">
          {results.map((r) => (
            <span key={r.round} className="text-sm text-slate-700">
              第{r.round}轮: <span className="font-medium">{r.winners.join('、')}</span>
            </span>
          ))}
        </div>
      </ScrollArea>
      <Button variant="ghost" size="sm" onClick={onClear} className="text-xs text-slate-400 hover:text-slate-600 shrink-0">
        清空
      </Button>
    </div>
  )
}
