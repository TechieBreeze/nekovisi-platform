import { useState, useEffect, useRef } from 'react'
import { Link } from 'react-router-dom'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { CustomSelect } from '@/components/ui/select'
import { Progress } from '@/components/ui/progress'
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogCancel,
} from '@/components/ui/alert-dialog'
import { useOjConfigs, usePushBatch, useAccountBatch } from '@/hooks/useAccounts'

interface PushDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  batchId: number
  pendingCount: number
}

export function PushDialog({ open, onOpenChange, batchId, pendingCount }: PushDialogProps) {
  const [selectedOjId, setSelectedOjId] = useState<number | ''>('')
  const [isPushing, setIsPushing] = useState(false)
  const [pushProgress, setPushProgress] = useState(0)
  const pollRef = useRef<ReturnType<typeof setInterval> | null>(null)

  const { data: ojConfigs } = useOjConfigs()
  const pushBatch = usePushBatch()
  const { refetch: refetchAccounts } = useAccountBatch(batchId)

  // Only show domjudge configs
  const domjudgeConfigs = ojConfigs?.filter((c) => c.oj_type === 'domjudge')

  // Cleanup polling on unmount
  useEffect(() => {
    return () => {
      if (pollRef.current) clearInterval(pollRef.current)
    }
  }, [])
  const handlePush = () => {
    if (!selectedOjId) {
      toast.error('请选择 OJ')
      return
    }

    setIsPushing(true)
    setPushProgress(0)

    pushBatch.mutate(
      { batchId, data: { oj_config_id: Number(selectedOjId) } },
      {
        onSuccess: () => {
          // Start polling for progress
          pollRef.current = setInterval(async () => {
            const { data: updatedAccounts } = await refetchAccounts()
            if (!updatedAccounts) return

            const total = updatedAccounts.length
            const done = updatedAccounts.filter(
              (a) => a.status === 'pushed' || a.status === 'failed'
            ).length
            const pending = updatedAccounts.filter((a) => a.status === 'pending').length

            setPushProgress(total > 0 ? Math.round((done / total) * 100) : 0)

            if (pending === 0) {
              // Push complete
              if (pollRef.current) clearInterval(pollRef.current)
              setIsPushing(false)

              const pushed = updatedAccounts.filter((a) => a.status === 'pushed').length
              const failed = updatedAccounts.filter((a) => a.status === 'failed').length
              const ojName = domjudgeConfigs?.find((c) => c.id === selectedOjId)?.name || 'OJ'

              if (failed === 0) {
                toast.success(`成功推送 ${pushed} 个账号到 ${ojName}`)
              } else {
                toast.warning(`推送完成：${pushed} 成功，${failed} 失败`)
              }
              onOpenChange(false)
            }
          }, 2000)
        },
        onError: (err) => {
          setIsPushing(false)
          toast.error(`推送失败: ${err.message}`)
        },
      }
    )
  }

  const handleClose = () => {
    if (!isPushing) {
      onOpenChange(false)
    }
  }

  return (
    <AlertDialog open={open} onOpenChange={handleClose}>
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>推送到 OJ</AlertDialogTitle>
          <AlertDialogDescription>
            将 {pendingCount} 个待推送账号推送到 OJ
          </AlertDialogDescription>
        </AlertDialogHeader>

        {!domjudgeConfigs || domjudgeConfigs.length === 0 ? (
          <div className="py-4 text-center">
            <p className="text-sm text-slate-600 mb-2">请先在设置中配置 OJ 连接</p>
            <Link
              to="/settings/oj"
              className="text-sm text-primary underline hover:no-underline"
              onClick={() => onOpenChange(false)}
            >
              前往 OJ 配置
            </Link>
          </div>
        ) : isPushing ? (
          <div className="py-4 space-y-3">
            <Progress value={pushProgress} />
            <p className="text-sm text-center text-slate-600">
              正在推送 {Math.round((pushProgress / 100) * pendingCount)}/{pendingCount}...
            </p>
          </div>
        ) : (
          <div className="py-4 space-y-3">
            <CustomSelect
              value={selectedOjId ? String(selectedOjId) : ''}
              onChange={(v) => setSelectedOjId(v ? Number(v) : '')}
              placeholder="选择 OJ..."
              options={domjudgeConfigs.map(config => ({ value: String(config.id), label: `${config.name} (${config.base_url})` }))}
            />
          </div>
        )}

        <AlertDialogFooter>
          <AlertDialogCancel disabled={isPushing}>取消</AlertDialogCancel>
          {domjudgeConfigs && domjudgeConfigs.length > 0 && !isPushing && (
            <Button onClick={handlePush} disabled={!selectedOjId}>
              推送到 OJ
            </Button>
          )}
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  )
}
