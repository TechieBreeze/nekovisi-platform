import { useEffect, useState } from 'react'
import { useParams, useNavigate } from 'react-router-dom'
import { ArrowLeft, Loader2 } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { ContestStatusBadge } from '@/components/contests/ContestStatusBadge'
import { ContestOverviewTab } from '@/components/contests/ContestOverviewTab'
import { SeatAssignmentTab } from '@/components/contests/SeatAssignmentTab'
import { ContestAccountTab } from '@/components/contests/ContestAccountTab'
import { ExportTab } from '@/components/contests/ExportTab'
import { ScoreboardTab } from '@/components/contests/ScoreboardTab'
import { useContest, useUpdateContestStatus, useCleanupStatus } from '@/hooks/useContests'
import type { ContestStatus } from '@/types/contest'

const STATUS_LABELS: Record<ContestStatus, string> = {
  preparing: '准备中',
  running: '进行中',
  finished: '已结束',
  archiving: '归档清理中',
  archived: '已归档',
}

const VALID_TRANSITIONS: Record<ContestStatus, ContestStatus[]> = {
  preparing: ['running'],
  running: ['preparing', 'finished'],
  finished: ['running', 'archived'],
  archiving: ['finished'],
  archived: [],
}

const TRANSITION_CONSEQUENCES: Record<string, string> = {
  'preparing→running': '切换后将无法重新分配已有座位和账号，只能进行增量操作。',
  'running→preparing': '回退到准备中，可重新分配座位和账号。',
  'running→finished': '切换后比赛数据将变为只读。',
  'finished→running': '回退到进行中，可继续增量操作。',
  'finished→archived': '⚠️ 归档是不可逆操作。将清理 DOMjudge 上该比赛的所有数据（team、user、group、organization、contest），清理完成后无法恢复。',
  'archiving→finished': '中止归档清理，回退到已结束状态。已清理的数据无法恢复。',
}

export function ContestDetail() {
  const { contestId } = useParams<{ contestId: string }>()
  const navigate = useNavigate()
  const id = contestId ? parseInt(contestId) : undefined
  const { data: contest, isLoading, error } = useContest(id)
  const updateStatus = useUpdateContestStatus()

  const [confirmOpen, setConfirmOpen] = useState(false)
  const [targetStatus, setTargetStatus] = useState<ContestStatus | null>(null)
  const [selectKey, setSelectKey] = useState(0)

  // 归档清理进度轮询
  const isArchiving = contest?.status === 'archiving'
  const { data: cleanupStatus } = useCleanupStatus(id, isArchiving)

  // 清理完成后刷新比赛数据
  useEffect(() => {
    if (cleanupStatus?.status === 'completed' || cleanupStatus?.status === 'failed') {
      // 停止轮询后刷新
    }
  }, [cleanupStatus?.status])

  if (isLoading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-8 w-64" />
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-64 w-full" />
      </div>
    )
  }

  if (error || !contest) {
    return (
      <div className="flex items-center justify-center h-64">
        <p className="text-destructive">加载比赛详情失败</p>
      </div>
    )
  }

  const allowedTransitions = VALID_TRANSITIONS[contest.status] || []

  const confirmStatusChange = () => {
    if (!targetStatus || !id) return
    updateStatus.mutate(
      { id, status: targetStatus },
      {
        onSuccess: () => {
          toast.success(`状态已切换为「${STATUS_LABELS[targetStatus]}」`)
          setConfirmOpen(false)
          setTargetStatus(null)
          setSelectKey((k) => k + 1)
        },
        onError: (err) => {
          toast.error(`状态切换失败：${err.message}`)
          setConfirmOpen(false)
          setSelectKey((k) => k + 1)
        },
      }
    )
  }

  const consequenceKey = targetStatus
    ? `${contest.status}→${targetStatus}`
    : ''

  return (
    <div className="h-full flex flex-col gap-4">
      <div className="flex items-center justify-between shrink-0">
        <div className="flex items-center gap-3">
          <Button
            variant="ghost"
            size="sm"
            onClick={() => navigate('/contests')}
          >
            <ArrowLeft className="h-4 w-4" />
          </Button>
          <h1 className="text-xl font-semibold">{contest.name}</h1>
          <ContestStatusBadge status={contest.status} />
        </div>

        {allowedTransitions.length > 0 && !isArchiving && (
          <Select
            key={selectKey}
            onValueChange={(v) => { setTargetStatus(v as ContestStatus); setConfirmOpen(true) }}
          >
            <SelectTrigger className="w-36">
              <SelectValue placeholder="切换状态..." />
            </SelectTrigger>
            <SelectContent>
              {allowedTransitions.map((s) => (
                <SelectItem key={s} value={s}>
                  {STATUS_LABELS[s]}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </div>

      {/* 归档清理进度 */}
      {isArchiving && (
        <div className="bg-muted/50 border rounded-lg p-4 flex items-center gap-3">
          <Loader2 className="h-5 w-5 animate-spin text-muted-foreground" />
          <div className="flex-1">
            <p className="text-sm font-medium">正在清理 DOMjudge 数据...</p>
            {cleanupStatus && cleanupStatus.status === 'running' && (
              <p className="text-xs text-muted-foreground mt-1">
                已删除 {cleanupStatus.deleted} 个实体
                {cleanupStatus.failed > 0 && `，${cleanupStatus.failed} 个失败`}
              </p>
            )}
            {cleanupStatus?.status === 'failed' && (
              <p className="text-xs text-destructive mt-1">
                清理失败：{cleanupStatus.errors[0] || '未知错误'}
              </p>
            )}
          </div>
          <Button
            variant="outline"
            size="sm"
            onClick={() => { setTargetStatus('finished'); setConfirmOpen(true) }}
          >
            中止归档
          </Button>
        </div>
      )}

      {/* Tabs */}
      <Tabs defaultValue="overview" className="flex-1 min-h-0 flex flex-col">
        <TabsList className="shrink-0">
          <TabsTrigger value="overview">概览</TabsTrigger>
          <TabsTrigger value="seats">座位分配</TabsTrigger>
          <TabsTrigger value="accounts">账号</TabsTrigger>
          <TabsTrigger value="export">导出</TabsTrigger>
          <TabsTrigger value="scoreboard">榜单</TabsTrigger>
        </TabsList>

        <TabsContent value="overview" className="flex-1 min-h-0 overflow-auto">
          <ContestOverviewTab contest={contest} />
        </TabsContent>

        <TabsContent value="seats" className="flex-1 min-h-0 overflow-auto">
          <SeatAssignmentTab contestId={id!} contest={contest} />
        </TabsContent>

        <TabsContent value="accounts" className="flex-1 min-h-0 flex flex-col">
          <ContestAccountTab contestId={id!} contest={contest} />
        </TabsContent>

        <TabsContent value="export" className="flex-1 min-h-0 flex flex-col">
          <ExportTab contestId={id!} contest={contest} />
        </TabsContent>

        <TabsContent value="scoreboard" className="flex-1 min-h-0 overflow-auto">
          <ScoreboardTab contestId={id!} contest={contest} />
        </TabsContent>
      </Tabs>

      {/* Status transition confirmation */}
      <Dialog open={confirmOpen} onOpenChange={(open) => { setConfirmOpen(open); if (!open) setSelectKey((k) => k + 1) }}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>确认状态切换</DialogTitle>
          </DialogHeader>
          <div className="py-2 space-y-2 text-sm">
            <p>
              将比赛状态从「{STATUS_LABELS[contest.status]}」切换为「{targetStatus ? STATUS_LABELS[targetStatus] : ''}」？
            </p>
            {consequenceKey && TRANSITION_CONSEQUENCES[consequenceKey] && (
              <p className="text-muted-foreground">
                {TRANSITION_CONSEQUENCES[consequenceKey]}
              </p>
            )}
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setConfirmOpen(false)}>
              取消
            </Button>
            <Button onClick={confirmStatusChange} disabled={updateStatus.isPending}>
              {updateStatus.isPending ? '切换中...' : '确认切换'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}
