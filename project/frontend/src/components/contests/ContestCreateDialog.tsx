import { useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { Checkbox } from '@/components/ui/checkbox'
import { useCreateContest } from '@/hooks/useContests'
import { useRegistrationForms } from '@/hooks/useRegistration'
import { useOjConfigs } from '@/hooks/useAccounts'
import { useRooms } from '@/hooks/useRooms'

interface ContestCreateDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
}

export function ContestCreateDialog({ open, onOpenChange }: ContestCreateDialogProps) {
  const [name, setName] = useState('')
  const [prefix, setPrefix] = useState('')
  const [formId, setFormId] = useState<string>('')
  const [ojConfigId, setOjConfigId] = useState<string>('')
  const [selectedRoomIds, setSelectedRoomIds] = useState<number[]>([])
  // 比赛时间
  const [startTime, setStartTime] = useState('')
  const [durationH, setDurationH] = useState('5')
  const [durationM, setDurationM] = useState('0')
  const [freezeH, setFreezeH] = useState('1')
  const [freezeM, setFreezeM] = useState('0')
  const [penaltyTime, setPenaltyTime] = useState('20')
  const [warmupStartTime, setWarmupStartTime] = useState('')
  const [warmupH, setWarmupH] = useState('2')
  const [warmupM, setWarmupM] = useState('0')

  const { data: forms } = useRegistrationForms()
  const { data: ojConfigs } = useOjConfigs()
  const { data: rooms } = useRooms()
  const createContest = useCreateContest()

  const toDuration = (h: string, m: string) => `${parseInt(h) || 0}:${String(parseInt(m) || 0).padStart(2, '0')}:00`

  const handleSubmit = () => {
    if (!name.trim() || !prefix.trim() || !formId) {
      toast.error('请填写必填字段（名称、前缀、报名表）')
      return
    }

    if (!/^[a-zA-Z0-9_-]+$/.test(prefix)) {
      toast.error('前缀只允许字母、数字、下划线和连字符')
      return
    }

    if (warmupStartTime && !warmupH && !warmupM) {
      toast.error('设置了热身赛开始时间，请同时填写热身赛时长')
      return
    }

    createContest.mutate(
      {
        name: name.trim(),
        prefix: prefix.trim(),
        form_id: parseInt(formId),
        oj_config_id: ojConfigId ? parseInt(ojConfigId) : null,
        room_ids: selectedRoomIds,
        start_time: startTime ? new Date(startTime).toISOString() : undefined,
        duration: toDuration(durationH, durationM),
        freeze_duration: toDuration(freezeH, freezeM),
        penalty_time: parseInt(penaltyTime) || 20,
        warmup_start_time: warmupStartTime ? new Date(warmupStartTime).toISOString() : undefined,
        warmup_duration: warmupStartTime ? toDuration(warmupH, warmupM) : undefined,
      },
      {
        onSuccess: () => {
          toast.success('比赛创建成功')
          onOpenChange(false)
          resetForm()
        },
        onError: (err) => {
          toast.error(`创建失败：${err.message}`)
        },
      }
    )
  }

  const resetForm = () => {
    setName('')
    setPrefix('')
    setFormId('')
    setOjConfigId('')
    setSelectedRoomIds([])
    setStartTime('')
    setDurationH('5')
    setDurationM('0')
    setFreezeH('1')
    setFreezeM('0')
    setPenaltyTime('20')
    setWarmupStartTime('')
    setWarmupH('2')
    setWarmupM('0')
  }

  const toggleRoom = (roomId: number) => {
    setSelectedRoomIds((prev) =>
      prev.includes(roomId) ? prev.filter((id) => id !== roomId) : [...prev, roomId]
    )
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-lg max-h-[85vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>创建比赛</DialogTitle>
        </DialogHeader>
        <div className="space-y-5 py-4">
          {/* 基本信息 */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-muted-foreground">基本信息</h4>
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1">
                <Label htmlFor="contest-name">比赛名称 *</Label>
                <Input
                  id="contest-name"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder="如：2025新生赛"
                  maxLength={200}
                />
              </div>
              <div className="space-y-1">
                <Label htmlFor="contest-prefix">前缀 *</Label>
                <Input
                  id="contest-prefix"
                  value={prefix}
                  onChange={(e) => setPrefix(e.target.value)}
                  placeholder="如：2025fr"
                  maxLength={50}
                />
              </div>
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1">
                <Label>关联报名表 *</Label>
                <Select value={formId} onValueChange={setFormId}>
                  <SelectTrigger>
                    <SelectValue placeholder="选择报名表" />
                  </SelectTrigger>
                  <SelectContent>
                    {forms?.map((form) => (
                      <SelectItem key={form.id} value={String(form.id)}>
                        {form.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
              <div className="space-y-1">
                <Label>关联 OJ</Label>
                <Select value={ojConfigId} onValueChange={setOjConfigId}>
                  <SelectTrigger>
                    <SelectValue placeholder="选择 OJ" />
                  </SelectTrigger>
                  <SelectContent>
                    {ojConfigs?.map((oj) => (
                      <SelectItem key={oj.id} value={String(oj.id)}>
                        {oj.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
            </div>
          </div>

          {/* 正赛时间 */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-muted-foreground">正赛配置</h4>
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1">
                <Label htmlFor="start-time">开始时间</Label>
                <Input
                  id="start-time"
                  type="datetime-local"
                  value={startTime}
                  onChange={(e) => setStartTime(e.target.value)}
                />
              </div>
              <div className="space-y-1">
                <Label>时长</Label>
                <div className="flex items-center gap-1">
                  <Input className="w-16" type="number" min={0} max={24} value={durationH} onChange={(e) => setDurationH(e.target.value)} />
                  <span className="text-xs text-muted-foreground">时</span>
                  <Input className="w-16" type="number" min={0} max={59} value={durationM} onChange={(e) => setDurationM(e.target.value)} />
                  <span className="text-xs text-muted-foreground">分</span>
                </div>
              </div>
            </div>
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1">
                <Label>封榜时长</Label>
                <div className="flex items-center gap-1">
                  <Input className="w-16" type="number" min={0} max={24} value={freezeH} onChange={(e) => setFreezeH(e.target.value)} />
                  <span className="text-xs text-muted-foreground">时</span>
                  <Input className="w-16" type="number" min={0} max={59} value={freezeM} onChange={(e) => setFreezeM(e.target.value)} />
                  <span className="text-xs text-muted-foreground">分</span>
                </div>
              </div>
              <div className="space-y-1">
                <Label htmlFor="penalty">罚时（分钟）</Label>
                <Input
                  id="penalty"
                  type="number"
                  value={penaltyTime}
                  onChange={(e) => setPenaltyTime(e.target.value)}
                  min={0}
                />
              </div>
            </div>
          </div>

          {/* 热身赛时间 */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-muted-foreground">热身赛配置（选填）</h4>
            <div className="grid grid-cols-2 gap-3">
              <div className="space-y-1">
                <Label htmlFor="warmup-start">开始时间</Label>
                <Input
                  id="warmup-start"
                  type="datetime-local"
                  value={warmupStartTime}
                  onChange={(e) => setWarmupStartTime(e.target.value)}
                />
              </div>
              <div className="space-y-1">
                <Label>时长</Label>
                <div className="flex items-center gap-1">
                  <Input className="w-16" type="number" min={0} max={24} value={warmupH} onChange={(e) => setWarmupH(e.target.value)} />
                  <span className="text-xs text-muted-foreground">时</span>
                  <Input className="w-16" type="number" min={0} max={59} value={warmupM} onChange={(e) => setWarmupM(e.target.value)} />
                  <span className="text-xs text-muted-foreground">分</span>
                </div>
              </div>
            </div>
          </div>

          {/* 机房选择 */}
          <div className="space-y-3">
            <h4 className="text-sm font-semibold text-muted-foreground">机房</h4>
            <div className="max-h-32 overflow-y-auto space-y-2 rounded-md border p-3">
              {rooms && rooms.length > 0 ? (
                rooms.map((room) => (
                  <div key={room.id} className="flex items-center gap-2">
                    <Checkbox
                      id={`room-${room.id}`}
                      checked={selectedRoomIds.includes(room.id)}
                      onCheckedChange={() => toggleRoom(room.id)}
                    />
                    <label
                      htmlFor={`room-${room.id}`}
                      className="text-sm cursor-pointer"
                    >
                      {room.name}（{room.seat_count} 座）
                    </label>
                  </div>
                ))
              ) : (
                <p className="text-sm text-muted-foreground">暂无机房，请先在机房管理中添加</p>
              )}
            </div>
          </div>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>
            取消
          </Button>
          <Button onClick={handleSubmit} disabled={createContest.isPending}>
            {createContest.isPending ? '创建中...' : '创建比赛'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
