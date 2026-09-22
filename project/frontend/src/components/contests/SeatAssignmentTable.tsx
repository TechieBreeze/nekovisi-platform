import { useState } from 'react'
import { ChevronRight } from 'lucide-react'
import type { RoomAssignmentGroup } from '@/types/contest'
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { cn } from '@/lib/utils'

interface SeatAssignmentTableProps {
  rooms: RoomAssignmentGroup[]
  unassignedCount: number
  sourceGroups?: Record<string, string>
}

export function SeatAssignmentTable({
  rooms,
  unassignedCount,
  sourceGroups,
}: SeatAssignmentTableProps) {
  const [expandedRooms, setExpandedRooms] = useState<Set<number>>(new Set())

  if (rooms.length === 0 && unassignedCount === 0) {
    return (
      <div className="flex items-center justify-center h-32 text-muted-foreground">
        暂无分配数据，请先配置组别映射后执行座位分配。
      </div>
    )
  }

  const toggleRoom = (roomId: number) => {
    setExpandedRooms((prev) => {
      const next = new Set(prev)
      if (next.has(roomId)) {
        next.delete(roomId)
      } else {
        next.add(roomId)
      }
      return next
    })
  }

  return (
    <div className="space-y-2">
      {rooms.map((room) => (
        <div key={room.room_id} className="rounded-md border">
          <button
            type="button"
            onClick={() => toggleRoom(room.room_id)}
            className="flex w-full items-center justify-between px-4 py-3 bg-muted/50 hover:bg-muted/70 transition-colors text-left"
          >
            <div className="flex items-center gap-2">
              <ChevronRight
                className={cn(
                  'h-4 w-4 text-muted-foreground transition-transform',
                  expandedRooms.has(room.room_id) && 'rotate-90'
                )}
              />
              <h4 className="text-sm font-semibold">{room.room_name}</h4>
            </div>
            <span className="text-xs text-muted-foreground">
              已分配 {room.assigned_count} / {room.total_seats} 座
            </span>
          </button>
          {expandedRooms.has(room.room_id) && (
            room.assignments.length > 0 ? (
              <div className="max-h-64 overflow-auto">
                <Table>
                  <TableHeader className="sticky top-0 bg-white z-10">
                    <TableRow>
                      <TableHead className="w-24">座位号</TableHead>
                      <TableHead>姓名</TableHead>
                      <TableHead>组别</TableHead>
                      <TableHead>学校</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {room.assignments.map((a) => (
                      <TableRow key={a.id}>
                        <TableCell className="font-mono text-sm">
                          {a.seat_label}
                        </TableCell>
                        <TableCell>
                          {a.registration_data?.['姓名'] ||
                            a.registration_data?.['name'] ||
                            '-'}
                        </TableCell>
                      <TableCell>
                        {(() => {
                          const source = a.registration_data?.['__source__'] || ''
                          return (sourceGroups && source ? sourceGroups[source] : null) ||
                            a.registration_data?.['组别'] ||
                            a.registration_data?.['group'] ||
                            '-'
                        })()}
                      </TableCell>
                        <TableCell>
                          {a.registration_data?.['学校'] ||
                            a.registration_data?.['school'] ||
                            '-'}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </div>
            ) : (
              <div className="px-4 py-6 text-center text-sm text-muted-foreground">
                该机房暂无分配
              </div>
            )
          )}
        </div>
      ))}

      {unassignedCount > 0 && (
        <div className="rounded-md border border-amber-200 bg-amber-50 px-4 py-3">
          <p className="text-sm text-amber-800">
            还有 <span className="font-semibold">{unassignedCount}</span>{' '}
            名选手未分配座位
          </p>
        </div>
      )}
    </div>
  )
}
