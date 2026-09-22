import { toast } from 'sonner'
import { Upload } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import type { Contest } from '@/types/contest'
import { useRegistrationForm } from '@/hooks/useRegistration'
import { useOjConfigs } from '@/hooks/useAccounts'
import { useRooms } from '@/hooks/useRooms'
import { useUpdateContest, useCreateOjContests } from '@/hooks/useContests'
import { GroupRoomMapping } from './GroupRoomMapping'
import { PendingActionBar } from './PendingActionBar'

interface ContestOverviewTabProps {
  contest: Contest
}

export function ContestOverviewTab({ contest }: ContestOverviewTabProps) {
  const { data: form } = useRegistrationForm(contest.form_id)
  const { data: ojConfigs } = useOjConfigs()
  const { data: rooms } = useRooms()
  const updateContest = useUpdateContest()
  const createOjContests = useCreateOjContests()

  const ojConfig = ojConfigs?.find((c) => c.id === contest.oj_config_id)
  const contestRooms = rooms?.filter((r) => contest.room_ids.includes(r.id)) || []
  const totalSeats = contestRooms.reduce((sum, r) => sum + r.seat_count, 0)

  const handleSyncToOj = () => {
    createOjContests.mutate(contest.id, {
      onSuccess: (res) => {
        if (res.errors.length > 0) {
          toast.error(`部分失败：${res.errors.join('; ')}`)
        } else {
          const parts = []
          if (res.contest) parts.push(`正赛: ${res.contest}`)
          if (res.warmup) parts.push(`热身赛: ${res.warmup}`)
          toast.success(parts.length > 0 ? `已创建 ${parts.join(', ')}` : '无需创建（未配置时间）')
        }
      },
      onError: (err) => toast.error(`同步失败：${err.message}`),
    })
  }

  return (
    <div className="space-y-6">
      {/* Pending actions */}
      <PendingActionBar contest={contest} />

      {/* Contest info summary */}
      <div className="rounded-md border p-4 space-y-3">
        <h3 className="text-sm font-semibold">比赛信息</h3>
        <div className="grid grid-cols-2 gap-4 text-sm">
          <div>
            <span className="text-muted-foreground">名称：</span>
            <span>{contest.name}</span>
          </div>
          <div>
            <span className="text-muted-foreground">前缀：</span>
            <span className="font-mono">{contest.prefix}</span>
          </div>
          <div>
            <span className="text-muted-foreground">关联报名表：</span>
            <span>{form?.name || '-'}</span>
          </div>
          <div>
            <span className="text-muted-foreground">关联 OJ：</span>
            <span>{ojConfig?.name || '未配置'}</span>
          </div>
          <div>
            <span className="text-muted-foreground">机房/座位：</span>
            <span>{contestRooms.length} 个机房 / {totalSeats} 个座位</span>
          </div>
          <div>
            <span className="text-muted-foreground">选手数：</span>
            <span>{contest.registration_count}</span>
          </div>
          <div>
            <span className="text-muted-foreground">正赛 ID：</span>
            <span className="font-mono">{contest.oj_contest_id || <span className="text-muted-foreground">未创建</span>}</span>
          </div>
          <div>
            <span className="text-muted-foreground">热身赛 ID：</span>
            <span className="font-mono">{contest.oj_warmup_id || <span className="text-muted-foreground">未创建</span>}</span>
          </div>
        </div>
      </div>

      {/* Contest time configuration */}
      <div className="rounded-md border p-4 space-y-4">
        <div className="flex items-center justify-between">
          <h3 className="text-sm font-semibold">比赛时间配置</h3>
          <Button
            variant="outline"
            size="sm"
            className="h-7 text-xs"
            onClick={handleSyncToOj}
            disabled={createOjContests.isPending || !contest.oj_config_id || contest.status === 'archived' || contest.status === 'archiving'}
          >
            <Upload className="h-3.5 w-3.5 mr-1" />
            {createOjContests.isPending ? '同步中...' : '同步到 DOMjudge'}
          </Button>
        </div>

        <TimeConfigSection
          contest={contest}
          updateContest={updateContest}
        />
      </div>

      {/* Group-Room Mapping */}
      <GroupRoomMapping contest={contest} />
    </div>
  )
}

// --- Time Config Section ---

function parseDuration(val: string | null | undefined): { h: string; m: string } {
  if (!val) return { h: '0', m: '0' }
  const parts = val.split(':')
  return { h: parts[0] || '0', m: parts[1] || '0' }
}

function toLocalDatetime(iso: string | null | undefined): string {
  if (!iso) return ''
  try {
    const d = new Date(iso)
    // format as YYYY-MM-DDTHH:mm for datetime-local input
    const pad = (n: number) => String(n).padStart(2, '0')
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
  } catch {
    return ''
  }
}

import { Label } from '@/components/ui/label'
import { Checkbox as CheckboxUI } from '@/components/ui/checkbox'

function TimeConfigSection({ contest, updateContest }: { contest: Contest; updateContest: ReturnType<typeof useUpdateContest> }) {
  const dur = parseDuration(contest.duration)
  const freeze = parseDuration(contest.freeze_duration)
  const warmupDur = parseDuration(contest.warmup_duration)

  const save = (data: Record<string, unknown>) => {
    updateContest.mutate(
      { id: contest.id, data },
      {
        onSuccess: () => toast.success('已保存'),
        onError: (err: Error) => toast.error(`保存失败：${err.message}`),
      }
    )
  }

  const saveDuration = (field: string, h: string, m: string) => {
    save({ [field]: `${parseInt(h) || 0}:${String(parseInt(m) || 0).padStart(2, '0')}:00` })
  }

  const saveTime = (field: string, localValue: string) => {
    save({ [field]: localValue ? new Date(localValue).toISOString() : null })
  }

  return (
    <div className="space-y-4 text-sm">
      {/* 正赛 */}
      <div className="space-y-2">
        <span className="text-xs font-semibold text-muted-foreground">正赛</span>
        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-1">
            <Label className="text-xs">开始时间</Label>
            <Input
              type="datetime-local"
              className="h-8 text-sm w-48"
              defaultValue={toLocalDatetime(contest.start_time)}
              onBlur={(e) => saveTime('start_time', e.target.value)}
            />
          </div>
          <div className="space-y-1">
            <Label className="text-xs">时长</Label>
            <div className="flex items-center gap-1">
              <Input className="w-14 h-8" type="number" min={0} max={24} defaultValue={dur.h} onBlur={(e) => saveDuration('duration', e.target.value, dur.m)} />
              <span className="text-xs text-muted-foreground">时</span>
              <Input className="w-14 h-8" type="number" min={0} max={59} defaultValue={dur.m} onBlur={(e) => saveDuration('duration', dur.h, e.target.value)} />
              <span className="text-xs text-muted-foreground">分</span>
            </div>
          </div>
        </div>
        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-1">
            <Label className="text-xs">封榜时长</Label>
            <div className="flex items-center gap-1">
              <Input className="w-14 h-8" type="number" min={0} max={24} defaultValue={freeze.h} onBlur={(e) => saveDuration('freeze_duration', e.target.value, freeze.m)} />
              <span className="text-xs text-muted-foreground">时</span>
              <Input className="w-14 h-8" type="number" min={0} max={59} defaultValue={freeze.m} onBlur={(e) => saveDuration('freeze_duration', freeze.h, e.target.value)} />
              <span className="text-xs text-muted-foreground">分</span>
            </div>
          </div>
          <div className="space-y-1">
            <Label className="text-xs">罚时（分钟）</Label>
            <Input className="w-20 h-8" type="number" min={0} defaultValue={contest.penalty_time} onBlur={(e) => save({ penalty_time: parseInt(e.target.value) || 20 })} />
          </div>
        </div>
      </div>

      {/* 热身赛 */}
      <div className="space-y-2">
        <span className="text-xs font-semibold text-muted-foreground">热身赛</span>
        <div className="grid grid-cols-2 gap-3">
          <div className="space-y-1">
            <Label className="text-xs">开始时间</Label>
            <Input
              type="datetime-local"
              className="h-8 text-sm w-48"
              defaultValue={toLocalDatetime(contest.warmup_start_time)}
              onBlur={(e) => saveTime('warmup_start_time', e.target.value)}
            />
          </div>
          <div className="space-y-1">
            <Label className="text-xs">时长</Label>
            <div className="flex items-center gap-1">
              <Input className="w-14 h-8" type="number" min={0} max={24} defaultValue={warmupDur.h} onBlur={(e) => saveDuration('warmup_duration', e.target.value, warmupDur.m)} />
              <span className="text-xs text-muted-foreground">时</span>
              <Input className="w-14 h-8" type="number" min={0} max={59} defaultValue={warmupDur.m} onBlur={(e) => saveDuration('warmup_duration', warmupDur.h, e.target.value)} />
              <span className="text-xs text-muted-foreground">分</span>
            </div>
          </div>
        </div>
      </div>

      {/* 公开 */}
      <div className="flex items-center gap-2">
        <CheckboxUI
          id="is-public"
          checked={contest.is_public}
          onCheckedChange={(checked) => save({ is_public: !!checked })}
        />
        <label htmlFor="is-public" className="text-sm cursor-pointer">公开榜单</label>
      </div>
    </div>
  )
}
