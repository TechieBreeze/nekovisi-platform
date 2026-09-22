import { useState } from 'react'
import { Pencil, Trash2, Plus, ChevronDown, ChevronRight } from 'lucide-react'
import { toast } from 'sonner'
import { Card, CardHeader, CardContent } from '@/components/ui/card'
import { Button } from '@/components/ui/button'
import { Badge } from '@/components/ui/badge'
import {
  Collapsible,
  CollapsibleContent,
  CollapsibleTrigger,
} from '@/components/ui/collapsible'
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogTrigger,
} from '@/components/ui/alert-dialog'
import { useDeleteRoom } from '@/hooks/useRooms'
import { RoomDialog } from './RoomDialog'
import { SeatEditor } from './SeatEditor'
import type { Room } from '@/types/contest'

interface RoomCardProps {
  room: Room
}

export function RoomCard({ room }: RoomCardProps) {
  const [isOpen, setIsOpen] = useState(false)
  const [editOpen, setEditOpen] = useState(false)
  const [seatEditorOpen, setSeatEditorOpen] = useState(false)
  const deleteRoom = useDeleteRoom()

  const handleDelete = () => {
    deleteRoom.mutate(room.id, {
      onSuccess: () => toast.success(`机房「${room.name}」已删除`),
      onError: (err) => toast.error(err.message),
    })
  }

  return (
    <>
      <Card>
        <CardHeader className="flex flex-row items-center justify-between space-y-0 pb-2">
          <div className="flex items-center gap-3">
            <h3 className="text-lg font-semibold">{room.name}</h3>
            <Badge variant="secondary">{room.seat_count} 个座位</Badge>
          </div>
          <div className="flex items-center gap-1">
            <Button
              variant="ghost"
              size="icon"
              onClick={() => setSeatEditorOpen(true)}
              aria-label="添加座位"
            >
              <Plus className="h-4 w-4" />
            </Button>
            <Button
              variant="ghost"
              size="icon"
              onClick={() => setEditOpen(true)}
              aria-label="编辑"
            >
              <Pencil className="h-4 w-4" />
            </Button>
            <AlertDialog>
              <AlertDialogTrigger asChild>
                <Button variant="ghost" size="icon" aria-label="删除">
                  <Trash2 className="h-4 w-4 text-destructive" />
                </Button>
              </AlertDialogTrigger>
              <AlertDialogContent>
                <AlertDialogHeader>
                  <AlertDialogTitle>删除机房</AlertDialogTitle>
                  <AlertDialogDescription>
                    删除机房「{room.name}」：确认删除该机房及其所有座位？已关联比赛的座位分配不受影响。
                  </AlertDialogDescription>
                </AlertDialogHeader>
                <AlertDialogFooter>
                  <AlertDialogCancel>取消</AlertDialogCancel>
                  <AlertDialogAction onClick={handleDelete}>确认删除</AlertDialogAction>
                </AlertDialogFooter>
              </AlertDialogContent>
            </AlertDialog>
          </div>
        </CardHeader>
        <CardContent>
          {room.seats.length > 0 ? (
            <Collapsible open={isOpen} onOpenChange={setIsOpen}>
              <CollapsibleTrigger asChild>
                <Button variant="ghost" size="sm" className="gap-1 px-0 text-muted-foreground">
                  {isOpen ? <ChevronDown className="h-3 w-3" /> : <ChevronRight className="h-3 w-3" />}
                  {isOpen ? '收起座位列表' : '展开座位列表'}
                </Button>
              </CollapsibleTrigger>
              <CollapsibleContent className="mt-2">
                <div className="rounded-md bg-muted p-3">
                  <p className="text-sm font-mono leading-relaxed">
                    {room.seats.map((s) => s.label).join(', ')}
                  </p>
                </div>
              </CollapsibleContent>
            </Collapsible>
          ) : (
            <p className="text-sm text-muted-foreground">暂无座位，点击 + 添加</p>
          )}
        </CardContent>
      </Card>

      <RoomDialog open={editOpen} onOpenChange={setEditOpen} room={room} />
      <SeatEditor open={seatEditorOpen} onOpenChange={setSeatEditorOpen} room={room} />
    </>
  )
}