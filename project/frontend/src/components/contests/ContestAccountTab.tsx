import { useEffect, useRef, useState } from 'react'
import { toast } from 'sonner'
import { KeyRound, Upload, Loader2, ShieldCheck } from 'lucide-react'
import { useQueryClient } from '@tanstack/react-query'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Progress } from '@/components/ui/progress'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import { ContestAccountTable } from './ContestAccountTable'
import {
  useContestAccounts,
  useGenerateAccounts,
  usePushToOj,
  usePushStatus,
  useVerifyPush,
} from '@/hooks/useContests'
import type { Contest, VerifyPushResult } from '@/types/contest'

interface ContestAccountTabProps {
  contestId: number
  contest: Contest
}

export function ContestAccountTab({ contestId, contest }: ContestAccountTabProps) {
  const [generateDialogOpen, setGenerateDialogOpen] = useState(false)
  const [verifyResult, setVerifyResult] = useState<VerifyPushResult | null>(null)
  const [verifyDialogOpen, setVerifyDialogOpen] = useState(false)
  const [isVerifying, setIsVerifying] = useState(false)
  const [passwordLength, setPasswordLength] = useState(String(contest.password_length || 10))
  const [filter, setFilter] = useState('')
  const [viewType, setViewType] = useState<string>('contest')
  const qc = useQueryClient()
  const { data: pushStatus } = usePushStatus(contestId, 'all')
  const isPushRunning = pushStatus?.status === 'running'
  const { data: accounts, isLoading } = useContestAccounts(contestId, isPushRunning ? 3000 : false)
  const generateAccounts = useGenerateAccounts()
  const pushToOj = usePushToOj()
  const verifyPush = useVerifyPush()

  // 跟踪上一次推送状态，用于检测完成时机
  const prevStatusRef = useRef<string | undefined>(undefined)

  const isReadonly = contest.status === 'finished' || contest.status === 'archived'
  const canPush = !!contest.oj_config_id && !isReadonly

  // 推送完成时显示 toast 并刷新账号列表
  useEffect(() => {
    const prev = prevStatusRef.current
    const curr = pushStatus?.status
    prevStatusRef.current = curr

    if (!pushStatus) return

    if (prev === 'running' && (curr === 'completed' || curr === 'failed')) {
      if (curr === 'completed') {
        if (pushStatus.success > 0) {
          toast.success(`推送完成：成功 ${pushStatus.success} 条`)
        }
        if (pushStatus.failed > 0) {
          toast.error(`推送失败 ${pushStatus.failed} 条`)
        }
        if (pushStatus.success === 0 && pushStatus.failed === 0) {
          toast.info('没有需要推送的账号')
        }
      } else {
        toast.error(`推送异常：${pushStatus.errors?.[0] || '未知错误'}`)
      }
      // 刷新账号列表
      qc.invalidateQueries({ queryKey: ['contests', contestId, 'accounts'] })
      qc.invalidateQueries({ queryKey: ['contests', contestId] })
    }
  }, [pushStatus?.status, viewType, contestId, qc, pushStatus?.success, pushStatus?.failed, pushStatus?.errors])

  const handleGenerate = () => {
    generateAccounts.mutate(
      { contestId, passwordLength: parseInt(passwordLength) || 10 },
      {
        onSuccess: (result) => {
          setGenerateDialogOpen(false)
          if (result.generated_count > 0) {
            toast.success(`成功生成 ${result.generated_count} 组账号（正赛+热身赛）`)
          } else {
            toast.info('没有需要生成账号的选手（所有已分配座位的选手都已有账号）')
          }
          if (result.errors.length > 0) {
            toast.warning(result.errors.join('\n'))
          }
        },
        onError: (err) => {
          toast.error(`生成失败：${err.message}`)
        },
      }
    )
  }

  const handlePush = (force: boolean = false) => {
    pushToOj.mutate({ id: contestId, accountType: 'all', force }, {
      onSuccess: () => {
        toast.info(force ? '强制重新推送已启动' : '推送任务已启动')
        qc.invalidateQueries({ queryKey: ['push-status', contestId, 'all'] })
      },
      onError: (err) => {
        toast.error(`启动推送失败：${err.message}`)
      },
    })
  }

  const handleVerify = () => {
    setIsVerifying(true)
    verifyPush.mutate({ contestId, accountType: 'all' }, {
      onSuccess: async (result) => {
        setVerifyResult(result)
        // 有问题时自动修复，等待完成后再显示弹窗
        if (result.issues.length > 0 || (result.orphans && result.orphans.length > 0)) {
          try {
            const resp = await fetch(`/api/contests/${contestId}/fix-push?account_type=all`, { method: 'POST' })
            const data = await resp.json()
            const msgs = []
            if (data.fixed > 0) msgs.push(`重置 ${data.fixed} 条不一致账号`)
            if (data.deleted_orphans > 0) msgs.push(`清理 ${data.deleted_orphans} 条孤儿数据`)
            if (msgs.length > 0) {
              toast.success(msgs.join('，') + '，可重新推送')
            }
            qc.invalidateQueries({ queryKey: ['contests', contestId, 'accounts'] })
          } catch {
            // ignore
          }
        }
        setVerifyDialogOpen(true)
        setIsVerifying(false)
      },
      onError: (err) => {
        toast.error(`校验失败：${err.message}`)
        setIsVerifying(false)
      },
    })
  }

  // 按类型筛选
  const filteredByType = (accounts || []).filter((a) => a.account_type === viewType)

  // 统计
  const totalAccounts = filteredByType.length
  const pendingCount = filteredByType.filter((a) => a.push_status === 'pending').length
  const pushedCount = filteredByType.filter((a) => a.push_status === 'pushed').length
  const failedCount = filteredByType.filter((a) => a.push_status === 'failed').length

  // 推送进度百分比
  const pushProgress = pushStatus && isPushRunning && pushStatus.total > 0
    ? Math.round(((pushStatus.success + pushStatus.failed) / pushStatus.total) * 100)
    : 0

  // 排序+搜索
  const PUSH_ORDER: Record<string, number> = { pending: 0, failed: 1, pushing: 2, pushed: 3 }
  const sortedAndFiltered = filteredByType
    .filter((a) => !filter || a.display_name.includes(filter) || a.username.includes(filter))
    .sort((a, b) => (PUSH_ORDER[a.push_status] ?? 9) - (PUSH_ORDER[b.push_status] ?? 9))

  return (
    <div className="h-full flex flex-col gap-4">
      {/* Action bar */}
      <div className="flex items-center justify-between shrink-0">
        <div className="flex items-center gap-4 text-sm text-muted-foreground">
          <Select value={viewType} onValueChange={setViewType}>
            <SelectTrigger className="w-28 h-8">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="contest">正赛</SelectItem>
              <SelectItem value="warmup">热身赛</SelectItem>
            </SelectContent>
          </Select>
          <span>共 {totalAccounts} 个</span>
          {pendingCount > 0 && <span>{pendingCount} 待推送</span>}
          {pushedCount > 0 && <span className="text-green-600">{pushedCount} 已推送</span>}
          {failedCount > 0 && <span className="text-red-600">{failedCount} 失败</span>}
        </div>

        <div className="flex items-center gap-2">
          <Input
            className="h-8 w-40 text-sm"
            placeholder="搜索姓名/账号..."
            value={filter}
            onChange={(e) => setFilter(e.target.value)}
          />
          <Button
            size="sm"
            variant="outline"
            onClick={() => setGenerateDialogOpen(true)}
            disabled={isReadonly || generateAccounts.isPending}
          >
            <KeyRound className="h-4 w-4 mr-1" />
            生成账号
          </Button>
          <Button
            size="sm"
            variant="outline"
            onClick={handleVerify}
            disabled={!canPush || isPushRunning || isVerifying || pushedCount === 0}
          >
            {isVerifying ? (
              <Loader2 className="h-4 w-4 mr-1 animate-spin" />
            ) : (
              <ShieldCheck className="h-4 w-4 mr-1" />
            )}
            校验
          </Button>
          <Button
            size="sm"
            onClick={() => handlePush()}
            disabled={!canPush || isPushRunning || pushToOj.isPending || totalAccounts === 0}
          >
            {isPushRunning ? (
              <Loader2 className="h-4 w-4 mr-1 animate-spin" />
            ) : (
              <Upload className="h-4 w-4 mr-1" />
            )}
            {isPushRunning ? '推送中...' : '推送到 OJ'}
          </Button>
        </div>
      </div>

      {/* Push progress bar */}
      {isPushRunning && pushStatus && (
        <div className="shrink-0 space-y-1">
          <div className="flex items-center justify-between text-xs text-muted-foreground">
            <span>推送进度</span>
            <span>
              {pushStatus.success + pushStatus.failed} / {pushStatus.total || '...'}
              {pushStatus.failed > 0 && (
                <span className="text-red-600 ml-2">{pushStatus.failed} 失败</span>
              )}
            </span>
          </div>
          <Progress value={pushProgress} className="h-2" />
        </div>
      )}

      {/* Table */}
      {isLoading ? (
        <div className="flex items-center justify-center h-32 text-muted-foreground">
          加载中...
        </div>
      ) : (
        <ContestAccountTable accounts={sortedAndFiltered} />
      )}

      {/* Generate dialog */}
      <Dialog open={generateDialogOpen} onOpenChange={setGenerateDialogOpen}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>生成账号</DialogTitle>
          </DialogHeader>
          <div className="space-y-4 py-2">
            <div className="space-y-2">
              <Label htmlFor="pwd-len">正赛密码长度</Label>
              <Input
                id="pwd-len"
                type="number"
                value={passwordLength}
                onChange={(e) => setPasswordLength(e.target.value)}
                min={6}
                max={20}
              />
            </div>
            <p className="text-xs text-muted-foreground">
              将同时生成正赛账号（随机密码）和热身赛账号（密码=用户名）两套。
            </p>
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setGenerateDialogOpen(false)}>
              取消
            </Button>
            <Button onClick={handleGenerate} disabled={generateAccounts.isPending}>
              {generateAccounts.isPending ? '生成中...' : '确认生成'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>

      {/* Verify result dialog */}
      <Dialog open={verifyDialogOpen} onOpenChange={setVerifyDialogOpen}>
        <DialogContent className="max-w-lg max-h-[80vh] overflow-y-auto">
          <DialogHeader>
            <DialogTitle>推送校验结果</DialogTitle>
          </DialogHeader>
          {verifyResult && (
            <div className="space-y-4 py-2">
              <div className="flex items-center gap-4 text-sm">
                <span>已检查：{verifyResult.total_checked} 条</span>
                <span className="text-green-600">一致：{verifyResult.consistent} 条</span>
                {verifyResult.issues.length > 0 && (
                  <span className="text-red-600">异常：{verifyResult.issues.length} 条</span>
                )}
              </div>

              {verifyResult.issues.length === 0 && verifyResult.total_checked > 0 && (
                <p className="text-sm text-green-600 font-medium">
                  所有已推送账号校验通过，与 DOMjudge 状态一致。
                </p>
              )}

              {verifyResult.total_checked === 0 && (
                <p className="text-sm text-muted-foreground">
                  没有已推送的账号需要校验。
                </p>
              )}

              {verifyResult.issues.length > 0 && (
                <div className="space-y-2">
                  <p className="text-sm font-medium">不一致的账号（{verifyResult.issues.length} 条）：</p>
                  <div className="border rounded-md divide-y max-h-40 overflow-y-auto">
                    {verifyResult.issues.map((item, idx) => (
                      <div key={idx} className="px-3 py-2 text-sm">
                        <div className="font-medium">
                          {item.display_name || item.username}
                          {item.username && (
                            <span className="text-muted-foreground ml-2 font-normal">
                              ({item.username})
                            </span>
                          )}
                        </div>
                        <div className="text-red-600 text-xs mt-0.5">{item.issue}</div>
                      </div>
                    ))}
                  </div>
                </div>
              )}

              {verifyResult.orphans && verifyResult.orphans.length > 0 && (
                <div className="space-y-2">
                  <p className="text-sm font-medium text-amber-700">孤儿数据（{verifyResult.orphans.length} 条）：</p>
                  <p className="text-xs text-muted-foreground">DOMjudge 上存在但本地无记录，修复时将直接删除。</p>
                  <div className="border border-amber-200 rounded-md divide-y max-h-32 overflow-y-auto">
                    {verifyResult.orphans.map((item, idx) => (
                      <div key={idx} className="px-3 py-1.5 text-sm text-amber-800">
                        {item.username} — {item.display_name}
                      </div>
                    ))}
                  </div>
                </div>
              )}

              <p className="text-xs text-muted-foreground">
                不一致的账号已重置为待推送，孤儿数据已清理。重新推送即可修复。
              </p>
            </div>
          )}
          <DialogFooter>
            <Button variant="outline" onClick={() => setVerifyDialogOpen(false)}>
              关闭
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}
