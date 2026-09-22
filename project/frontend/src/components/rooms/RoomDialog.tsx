import { useState } from 'react'
import { toast } from 'sonner'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { useCreateRoom, useUpdateRoom } from '@/hooks/useRooms'
import type { Room } from '@/types/contest'

interface RoomDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  room?: Room // 编辑模式时传入
}

export function RoomDialog({ open, onOpenChange, room }: RoomDialogProps) {
  const [name, setName] = useState(room?.name ?? '')
  const createRoom = useCreateRoom()
  const updateRoom = useUpdateRoom()
  const isEdit = !!room

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault()
    const trimmed = name.trim()
    if (!trimmed) return

    if (isEdit) {
      updateRoom.mutate(
        { id: room.id, data: { name: trimmed } },
        {
          onSuccess: () => {
            toast.success('机房已更新')
            onOpenChange(false)
          },
          onError: (err) => toast.error(err.message),
        }
      )
    } else {
      createRoom.mutate(
        { name: trimmed },
        {
          onSuccess: () => {
            toast.success('机房已创建')
            setName('')
            onOpenChange(false)
          },
          onError: (err) => toast.error(err.message),
        }
      )
    }
  }

  const handleOpenChange = (open: boolean) => {
    if (!open) setName(room?.name ?? '')
    onOpenChange(open)
  }

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent className="sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{isEdit ? '编辑机房' : '添加机房'}</DialogTitle>
        </DialogHeader>
        <form onSubmit={handleSubmit}>
          <div className="space-y-4 py-4">
            <div className="space-y-2">
              <Label htmlFor="room-name">机房名称</Label>
              <Input
                id="room-name"
                value={name}
                onChange={(e) => setName(e.target.value)}
                placeholder="例如：机房A"
                maxLength={100}
                autoFocus
              />
            </div>
          </div>
          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              onClick={() => onOpenChange(false)}
            >
              取消
            </Button>
            <Button
              type="submit"
              disabled={!name.trim() || createRoom.isPending || updateRoom.isPending}
            >
              {isEdit ? '保存' : '创建'}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  )
}
