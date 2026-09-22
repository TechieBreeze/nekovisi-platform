import { useState } from 'react'
import { Monitor, Play, Presentation, Square } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import type { Contest } from '@/types/contest'

interface LiveControlPanelProps {
  contestId: number
  contest: Contest
  resolverRunning: boolean
  resolverStarting: boolean
  resolverPhase: string
  onStartResolver: () => void
  onStopResolver: () => void
  awardWinRef: React.MutableRefObject<Window | null>
}

export function LiveControlPanel({
  contestId,
  resolverRunning,
  resolverStarting,
  resolverPhase,
  onStartResolver,
  onStopResolver,
  awardWinRef,
}: LiveControlPanelProps) {
  const [perRound, setPerRound] = useState(5)

  const handleOpenAward = () => {
    const url = perRound > 0 ? `/award/${contestId}?perRound=${perRound}` : `/award/${contestId}`
    if (awardWinRef.current && !awardWinRef.current.closed) {
      awardWinRef.current.location.href = url
      awardWinRef.current.focus()
    } else {
      awardWinRef.current = window.open(url, 'award')
    }
  }

  return (
    <div className="shrink-0 border rounded-lg p-4 space-y-3">
      <div className="flex items-center gap-2">
        <Monitor className="h-4 w-4 text-blue-600" />
        <span className="text-sm font-semibold">现场操控台</span>
        <span className="text-xs text-muted-foreground">（ICPC Resolver + 颁奖页）</span>
      </div>

      {/* ICPC Resolver 滚榜 */}
      <div className="flex flex-wrap items-center gap-3">
        {resolverRunning ? (
          <Button variant="destructive" size="sm" onClick={onStopResolver}>
            <Square className="mr-1.5 h-3.5 w-3.5" />
            停止滚榜
          </Button>
        ) : (
          <Button variant="outline" size="sm" onClick={onStartResolver} disabled={resolverStarting}>
            <Play className="mr-1.5 h-3.5 w-3.5" />
            {resolverStarting ? '启动中...' : '启动滚榜'}
          </Button>
        )}
        {resolverPhase && (
          <span className="text-xs text-blue-600 flex items-center gap-1">
            <span className="h-2 w-2 rounded-full bg-blue-500 animate-pulse" />
            {resolverPhase}
          </span>
        )}
        {resolverRunning && !resolverPhase && (
          <span className="text-xs text-green-600 flex items-center gap-1">
            <span className="h-2 w-2 rounded-full bg-green-500 animate-pulse" />
            运行中 — 等待 GUI 窗口出现
          </span>
        )}
      </div>
      <p className="text-xs text-muted-foreground">
        ICPC Resolver 是独立 Java 桌面应用，启动后将出现在桌面任务栏。将其拖到投屏显示器上，按空格键逐步揭晓排名。
      </p>

      {/* 颁奖页 */}
      <div className="flex flex-wrap items-center gap-3 pt-2 border-t">
        <Button variant="outline" size="sm" onClick={handleOpenAward}>
          <Presentation className="mr-1.5 h-3.5 w-3.5" />
          打开颁奖页
        </Button>
        <div className="flex items-center gap-1.5">
          <span className="text-xs text-muted-foreground">每轮上台</span>
          <Input
            type="number"
            className="w-14 h-7 text-xs"
            min={0}
            value={perRound}
            onChange={(e) => setPerRound(Math.max(0, parseInt(e.target.value) || 0))}
          />
          <span className="text-xs text-muted-foreground">人</span>
        </div>
        <span className="text-xs text-muted-foreground">
          （0 = 不分轮）
        </span>
      </div>
    </div>
  )
}
