import { useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { Plus, Trash2 } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import { Skeleton } from '@/components/ui/skeleton'
import { ContestStatusBadge } from '@/components/contests/ContestStatusBadge'
import { ContestCreateDialog } from '@/components/contests/ContestCreateDialog'
import { useContests, useDeleteContest } from '@/hooks/useContests'

export function ContestList() {
  const [createOpen, setCreateOpen] = useState(false)
  const [deleteTarget, setDeleteTarget] = useState<{ id: number; name: string } | null>(null)
  const { data: contests, isLoading, error } = useContests()
  const navigate = useNavigate()
  const deleteContest = useDeleteContest()

  if (error) {
    return (
      <div className="flex items-center justify-center h-64">
        <p className="text-destructive">加载比赛列表失败，请检查网络后重试</p>
      </div>
    )
  }

  return (
    <div className="h-full overflow-auto space-y-6">
      <div className="flex items-center justify-between">
        <h1 className="text-xl font-semibold">比赛管理</h1>
        <Button onClick={() => setCreateOpen(true)}>
          <Plus className="h-4 w-4 mr-1" />
          创建比赛
        </Button>
      </div>

      {isLoading ? (
        <div className="space-y-3">
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : contests && contests.length > 0 ? (
        <div className="rounded-md border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>比赛名称</TableHead>
                <TableHead>报名表</TableHead>
                <TableHead>状态</TableHead>
                <TableHead>选手数</TableHead>
                <TableHead>创建时间</TableHead>
                <TableHead>操作</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {contests.map((contest) => (
                <TableRow key={contest.id}>
                  <TableCell className="font-medium">{contest.name}</TableCell>
                  <TableCell>{contest.form_name}</TableCell>
                  <TableCell>
                    <ContestStatusBadge status={contest.status} />
                  </TableCell>
                  <TableCell>
                    {contest.registration_count}
                  </TableCell>
                  <TableCell className="text-sm text-muted-foreground">
                    {new Date(contest.created_at).toLocaleDateString()}
                  </TableCell>
                  <TableCell>
                    <div className="flex items-center gap-1">
                      <Button
                        variant="outline"
                        size="sm"
                        onClick={() => navigate(`/contests/${contest.id}`)}
                      >
                        {contest.status === 'finished' || contest.status === 'archived'
                          ? '查看'
                          : '管理'}
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        className="text-destructive hover:text-destructive"
                        onClick={() => setDeleteTarget({ id: contest.id, name: contest.name })}
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </Button>
                    </div>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      ) : (
        <div className="flex flex-col items-center justify-center h-64 text-center">
          <p className="text-lg font-medium text-muted-foreground">暂无比赛</p>
          <p className="text-sm text-muted-foreground mt-1">
            创建比赛后可管理座位分配、账号生成和 OJ 同步。点击"创建比赛"开始。
          </p>
        </div>
      )}

      <ContestCreateDialog open={createOpen} onOpenChange={setCreateOpen} />

      <Dialog open={!!deleteTarget} onOpenChange={(open) => { if (!open) setDeleteTarget(null) }}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>删除比赛</DialogTitle>
          </DialogHeader>
          <p className="text-sm py-2">
            确定删除比赛「{deleteTarget?.name}」及其所有数据（座位分配、账号等）？此操作不可撤销。
          </p>
          <DialogFooter>
            <Button variant="outline" onClick={() => setDeleteTarget(null)}>取消</Button>
            <Button
              variant="destructive"
              onClick={() => {
                if (!deleteTarget) return
                deleteContest.mutate(deleteTarget.id, {
                  onSuccess: () => {
                    toast.success('比赛已删除')
                    setDeleteTarget(null)
                  },
                  onError: (err) => toast.error(`删除失败：${err.message}`),
                })
              }}
              disabled={deleteContest.isPending}
            >
              {deleteContest.isPending ? '删除中...' : '确认删除'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}
