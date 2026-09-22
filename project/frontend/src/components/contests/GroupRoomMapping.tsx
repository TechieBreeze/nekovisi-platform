import { useState, useMemo } from 'react'
import { toast } from 'sonner'
import { Plus, Pencil, Trash2 } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Label } from '@/components/ui/label'
import { Checkbox } from '@/components/ui/checkbox'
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
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table'
import { useRooms } from '@/hooks/useRooms'
import { useUpdateGroupMappings } from '@/hooks/useContests'
import { useRegistrationForm } from '@/hooks/useRegistration'
import type { Contest, GroupRoomMapping as GroupRoomMappingType } from '@/types/contest'

interface GroupRoomMappingProps {
  contest: Contest
}

export function GroupRoomMapping({ contest }: GroupRoomMappingProps) {
  const { data: rooms } = useRooms()
  const { data: form } = useRegistrationForm(contest.form_id)
  const updateMappings = useUpdateGroupMappings()
  const [editOpen, setEditOpen] = useState(false)
  const [editGroupName, setEditGroupName] = useState('')
  const [editRoomIds, setEditRoomIds] = useState<number[]>([])
  const [isNew, setIsNew] = useState(false)

  const roomMap = new Map(rooms?.map((r) => [r.id, r]) || [])

  // 只显示"被本比赛通过 ContestRoom 引用的机房"
  const contestRoomIds = useMemo(
    () => new Set(contest.room_ids ?? []),
    [contest.room_ids]
  )
  const selectableRooms = useMemo(
    () => (rooms ?? []).filter((r) => contestRoomIds.has(r.id)),
    [rooms, contestRoomIds]
  )

  // 从报名表 source_groups 中提取去重的组别值
  const availableGroups = useMemo(() => {
    if (!form?.source_groups) return []
    const groups = new Set(Object.values(form.source_groups))
    return Array.from(groups).sort()
  }, [form])

  // 计算每个组别的人数（从 source_counts + source_groups 聚合）
  const groupCounts = useMemo(() => {
    if (!form?.source_groups || !form?.source_counts) return {} as Record<string, number>
    const counts: Record<string, number> = {}
    for (const [source, group] of Object.entries(form.source_groups)) {
      counts[group] = (counts[group] || 0) + (form.source_counts[source] || 0)
    }
    return counts
  }, [form])

  // 计算每个机房被哪些组别选中
  const roomUsedByGroups = useMemo(() => {
    const map: Record<number, string[]> = {}
    for (const mapping of contest.group_mappings) {
      for (const rid of mapping.room_ids) {
        if (!map[rid]) map[rid] = []
        map[rid].push(mapping.group_name)
      }
    }
    return map
  }, [contest.group_mappings])

  // 当前编辑中选中的机房总座位数
  const selectedSeatsTotal = useMemo(() => {
    return editRoomIds.reduce((sum, rid) => {
      const room = roomMap.get(rid)
      return sum + (room?.seat_count || 0)
    }, 0)
  }, [editRoomIds, roomMap])

  const handleEdit = (mapping: GroupRoomMappingType) => {
    setEditGroupName(mapping.group_name)
    setEditRoomIds([...mapping.room_ids])
    setIsNew(false)
    setEditOpen(true)
  }

  const handleAdd = () => {
    setEditGroupName('')
    setEditRoomIds([])
    setIsNew(true)
    setEditOpen(true)
  }

  const handleDelete = (groupName: string) => {
    const newMappings = contest.group_mappings.filter(
      (m) => m.group_name !== groupName
    )
    updateMappings.mutate(
      { id: contest.id, mappings: newMappings },
      {
        onSuccess: () => toast.success('映射已删除'),
        onError: (err) => toast.error(`操作失败：${err.message}`),
      }
    )
  }

  const handleSave = () => {
    if (!editGroupName.trim()) {
      toast.error('请选择组别')
      return
    }
    if (editRoomIds.length === 0) {
      toast.error('请至少选择一个机房')
      return
    }

    let newMappings: GroupRoomMappingType[]
    if (isNew) {
      // Check duplicate group name
      if (contest.group_mappings.some((m) => m.group_name === editGroupName.trim())) {
        toast.error('该组别已存在映射')
        return
      }
      newMappings = [
        ...contest.group_mappings,
        { group_name: editGroupName.trim(), room_ids: editRoomIds },
      ]
    } else {
      newMappings = contest.group_mappings.map((m) =>
        m.group_name === editGroupName
          ? { ...m, room_ids: editRoomIds }
          : m
      )
    }

    updateMappings.mutate(
      { id: contest.id, mappings: newMappings },
      {
        onSuccess: () => {
          toast.success('映射已更新')
          setEditOpen(false)
        },
        onError: (err) => toast.error(`操作失败：${err.message}`),
      }
    )
  }

  const toggleRoom = (roomId: number) => {
    setEditRoomIds((prev) =>
      prev.includes(roomId) ? prev.filter((id) => id !== roomId) : [...prev, roomId]
    )
  }

  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between">
        <h3 className="text-sm font-semibold">组别-机房映射</h3>
        <Button variant="outline" size="sm" onClick={handleAdd}>
          <Plus className="h-3 w-3 mr-1" />
          添加映射
        </Button>
      </div>

      {contest.group_mappings.length > 0 ? (
        <div className="rounded-md border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>组别</TableHead>
                <TableHead>分配机房</TableHead>
                <TableHead className="w-24 text-right">操作</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {contest.group_mappings.map((mapping) => (
                <TableRow key={mapping.group_name}>
                  <TableCell className="font-medium">{mapping.group_name}</TableCell>
                  <TableCell>
                    {mapping.room_ids
                      .map((id) => roomMap.get(id)?.name || `#${id}`)
                      .join(', ')}
                  </TableCell>
                  <TableCell className="text-right">
                    <div className="flex justify-end gap-1">
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => handleEdit(mapping)}
                        aria-label="编辑"
                      >
                        <Pencil className="h-3.5 w-3.5" />
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        onClick={() => handleDelete(mapping.group_name)}
                        aria-label="删除"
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
        <p className="text-sm text-muted-foreground">
          暂无映射。添加映射后可按组别分配座位到指定机房。
        </p>
      )}

      <Dialog open={editOpen} onOpenChange={setEditOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{isNew ? '添加映射' : '编辑映射'}</DialogTitle>
          </DialogHeader>
          <div className="space-y-4 py-4">
            <div className="space-y-2">
              <Label>组别名称</Label>
              {isNew ? (
                <Select value={editGroupName} onValueChange={setEditGroupName}>
                  <SelectTrigger>
                    <SelectValue placeholder="选择组别..." />
                  </SelectTrigger>
                  <SelectContent>
                    {availableGroups
                      .filter((g) => !contest.group_mappings.some((m) => m.group_name === g))
                      .map((group) => (
                        <SelectItem key={group} value={group}>
                          {group}（{groupCounts[group] || 0} 人）
                        </SelectItem>
                      ))}
                  </SelectContent>
                </Select>
              ) : (
                <div className="flex h-9 w-full items-center rounded-md border border-input bg-muted px-3 text-sm">
                  {editGroupName}
                </div>
              )}
              {editGroupName && (
                <p className="text-xs text-muted-foreground">
                  该组别共 {groupCounts[editGroupName] || 0} 人
                </p>
              )}
              {isNew && availableGroups.length === 0 && (
                <p className="text-xs text-muted-foreground">
                  报名表未配置数据源组别，请先在报名管理中设置。
                </p>
              )}
            </div>
            <div className="space-y-2">
              <div className="flex items-center justify-between">
                <Label>选择机房</Label>
                {editRoomIds.length > 0 && (
                  <span className="text-xs text-muted-foreground">
                    已选 {editRoomIds.length} 个，共 {selectedSeatsTotal} 座
                  </span>
                )}
              </div>
              <div className="max-h-40 overflow-y-auto space-y-2 rounded-md border p-3">
                {selectableRooms.length === 0 ? (
                  <p className="text-xs text-muted-foreground">
                    本比赛暂未引用任何机房，请先在机房管理中把机房加入本比赛。
                  </p>
                ) : (
                  selectableRooms.map((room) => {
                    const usedBy = roomUsedByGroups[room.id]?.filter((g) => g !== editGroupName) || []
                    return (
                      <div key={room.id} className="flex items-center gap-2">
                        <Checkbox
                          id={`mapping-room-${room.id}`}
                          checked={editRoomIds.includes(room.id)}
                          onCheckedChange={() => toggleRoom(room.id)}
                        />
                        <label
                          htmlFor={`mapping-room-${room.id}`}
                          className="text-sm cursor-pointer flex-1"
                        >
                          {room.name}（{room.seat_count} 座）
                          {usedBy.length > 0 && (
                            <span className="text-xs text-muted-foreground ml-1">
                              · 已分配给：{usedBy.join('、')}
                            </span>
                          )}
                        </label>
                      </div>
                    )
                  })
                )}
              </div>
            </div>
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setEditOpen(false)}>
              取消
            </Button>
            <Button onClick={handleSave} disabled={updateMappings.isPending}>
              保存
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}