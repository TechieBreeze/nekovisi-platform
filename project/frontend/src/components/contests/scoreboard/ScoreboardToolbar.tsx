import { Download, RefreshCw } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Badge } from '@/components/ui/badge'
import type { ScoreboardSource } from '@/types/scoreboard'

interface ScoreboardToolbarProps {
  onFetch: () => void
  onExport: () => void
  isFetching: boolean
  isExporting: boolean
  hasScoreboard: boolean
  mockMode: boolean
  onToggleMockMode: (checked: boolean) => void
  scoreboardSource: ScoreboardSource
  hasLastGood: boolean
  onRestoreLastGood: () => void
  isRestoring: boolean
}

const sourceStatus: Partial<Record<ScoreboardSource, { text: string; className: string }>> = {
  last_good: {
    text: '当前显示：上次成功滚榜数据',
    className: 'border-transparent bg-blue-100 text-blue-800',
  },
  draft: {
    text: '当前显示：新拉取数据（启动成功后保存）',
    className: 'border-transparent bg-orange-100 text-orange-800',
  },
  mock: {
    text: '当前显示：Mock 临时数据（不保存）',
    className: 'border-transparent bg-orange-100 text-orange-800',
  },
}

export function ScoreboardToolbar({
  onFetch,
  onExport,
  isFetching,
  isExporting,
  hasScoreboard,
  mockMode,
  onToggleMockMode,
  scoreboardSource,
  hasLastGood,
  onRestoreLastGood,
  isRestoring,
}: ScoreboardToolbarProps) {
  const status = sourceStatus[scoreboardSource]
  const showRestoreLastGood = hasLastGood && scoreboardSource !== 'last_good'

  return (
    <div className="shrink-0 flex flex-wrap items-center gap-3">
      <Button onClick={onFetch} disabled={isFetching} className="min-w-[140px]">
        <RefreshCw className={`mr-2 h-4 w-4 ${isFetching ? 'animate-spin' : ''}`} />
        {isFetching ? '生成中...' : mockMode ? '生成 Mock 数据' : '拉取榜单'}
      </Button>
      <Button variant="outline" onClick={onExport} disabled={isExporting || !hasScoreboard}>
        <Download className="mr-2 h-4 w-4" />
        导出 Excel
      </Button>
      {showRestoreLastGood && (
        <Button variant="outline" onClick={onRestoreLastGood} disabled={isRestoring}>
          {isRestoring ? '恢复中...' : '恢复上次成功数据'}
        </Button>
      )}
      <label className="flex items-center gap-1.5 text-sm cursor-pointer ml-2">
        <Checkbox checked={mockMode} onCheckedChange={onToggleMockMode} />
        Mock 测试
      </label>
      {status && <Badge className={status.className}>{status.text}</Badge>}
      {mockMode && (
        <span className="text-xs text-orange-600">
          使用随机生成的模拟数据
        </span>
      )}
    </div>
  )
}
