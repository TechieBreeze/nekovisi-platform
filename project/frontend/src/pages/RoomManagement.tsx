import { useState } from 'react'
import { Plus } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import { useRooms } from '@/hooks/useRooms'
import { RoomCard } from '@/components/rooms/RoomCard'
import { RoomDialog } from '@/components/rooms/RoomDialog'

export function RoomManagement() {
  const [createOpen, setCreateOpen] = useState(false)
  const { data: rooms, isLoading, isError } = useRooms()

  if (isLoading) {
    return (
      <div className="space-y-4">
        <div className="flex items-center justify-between">
          <h1 className="text-2xl font-semibold">机房管理</h1>
        </div>
        <div className="space-y-3">
          <Skeleton className="h-24 w-full" />
          <Skeleton className="h-24 w-full" />
        </div>
      </div>
    )
  }

  if (isError) {
    return (
      <div className="space-y-4">
        <h1 className="text-2xl font-semibold">机房管理</h1>
        <p className="text-destructive">加载机房列表失败，请检查网络后重试</p>
      </div>
    )
  }

  return (
    <div className="h-full overflow-auto space-y-4">
      <div className="flex items-center justify-between">
        <h1 className="text-2xl font-semibold">机房管理</h1>
        <Button onClick={() => setCreateOpen(true)}>
          <Plus className="h-4 w-4 mr-1" />
          添加机房
        </Button>
      </div>

      {rooms && rooms.length > 0 ? (
        <div className="space-y-3">
          {rooms.map((room) => (
            <RoomCard key={room.id} room={room} />
          ))}
        </div>
      ) : (
        <div className="flex flex-col items-center justify-center py-16 text-center">
          <h2 className="text-lg font-semibold text-muted-foreground">暂无机房</h2>
          <p className="mt-1 text-sm text-muted-foreground">
            添加机房后可在比赛中分配座位。点击"添加机房"开始。
          </p>
        </div>
      )}

      <RoomDialog open={createOpen} onOpenChange={setCreateOpen} />
    </div>
  )
}
