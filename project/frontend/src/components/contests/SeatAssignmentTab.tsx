import { useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from '@/components/ui/alert-dialog'
import { SeatAssignmentTable } from './SeatAssignmentTable'
import { useSeatAssignments, useAssignSeats } from '@/hooks/useContests'
import { useRegistrationForm } from '@/hooks/useRegistration'
import type { Contest } from '@/types/contest'

interface SeatAssignmentTabProps {
  contestId: number
  contest: Contest
}

export function SeatAssignmentTab({
  contestId,
  contest,
}: SeatAssignmentTabProps) {
  const { data, isLoading } = useSeatAssignments(contestId)
  const { data: form } = useRegistrationForm(contest.form_id)
  const assignSeats = useAssignSeats()
  const [reassignOpen, setReassignOpen] = useState(false)
  const [mode, setMode] = useState<string>('sequential')

  const canAssign = contest.status === 'preparing' || contest.status === 'running'
  const canReassign = contest.status === 'preparing'

  const handleAssign = () => {
    assignSeats.mutate(
      { id: contestId, force: false, mode },
      {
        onSuccess: (result) => {
          if (result.assigned_count > 0) {
            toast.success(`座位分配完成：共分配 ${result.assigned_count} 人`)
          } else if (result.errors.length === 0) {
            toast.info('没有需要分配的选手')
          }
          if (result.errors.length > 0) {
            result.errors.forEach((err) => toast.error(err))
          }
        },
        onError: (err) => {
          toast.error(`分配失败：${err.message}`)
        },
      }
    )
  }

  const handleReassign = () => {
    assignSeats.mutate(
      { id: contestId, force: true, mode },
      {
        onSuccess: (result) => {
          toast.success(`座位重新分配完成：共分配 ${result.assigned_count} 人`)
          if (result.errors.length > 0) {
            result.errors.forEach((err) => toast.error(err))
          }
          setReassignOpen(false)
        },
        onError: (err) => {
          toast.error(`重新分配失败：${err.message}`)
          setReassignOpen(false)
        },
      }
    )
  }

  if (isLoading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-10 w-48" />
        <Skeleton className="h-64 w-full" />
      </div>
    )
  }

  return (
    <div className="space-y-4">
      {/* Action bar */}
      <div className="flex items-center gap-3">
        {canAssign && (
          <>
            <Select value={mode} onValueChange={setMode}>
              <SelectTrigger className="w-32">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="random">随机分配</SelectItem>
                <SelectItem value="sequential">顺序分配</SelectItem>
              </SelectContent>
            </Select>
            <Button
              onClick={handleAssign}
              disabled={assignSeats.isPending}
            >
              {assignSeats.isPending ? '分配中...' : '分配座位'}
            </Button>
          </>
        )}
        {canReassign && (
          <Button
            variant="outline"
            onClick={() => setReassignOpen(true)}
            disabled={assignSeats.isPending}
          >
            重新分配
          </Button>
        )}
      </div>

      {/* Assignment table */}
      <SeatAssignmentTable
        rooms={data?.rooms || []}
        unassignedCount={data?.unassigned_count || 0}
        sourceGroups={form?.source_groups}
      />

      {/* Reassign confirmation */}
      <AlertDialog open={reassignOpen} onOpenChange={setReassignOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>重新分配座位</AlertDialogTitle>
            <AlertDialogDescription>
              将清除当前所有座位分配并重新随机分配。已推送的账号关联不受影响。确认继续？
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>取消</AlertDialogCancel>
            <AlertDialogAction onClick={handleReassign}>
              确认重新分配
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  )
}
