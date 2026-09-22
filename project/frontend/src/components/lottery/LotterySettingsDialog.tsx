import { useState, useEffect } from 'react'
import { useQuery } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from '@/components/ui/dialog'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Switch } from '@/components/ui/switch'
import { Textarea } from '@/components/ui/textarea'
import { Label } from '@/components/ui/label'
import type { LotterySource } from '@/hooks/useLottery'

interface LotterySettingsDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  source: LotterySource
  contestId: string | null
  allowRepeat: boolean
  onSourceChange: (source: LotterySource) => void
  onContestChange: (id: string | null) => void
  onNamesChange: (names: string[]) => void
  onAllowRepeatChange: (allow: boolean) => void
}

interface RegistrationForm {
  id: number
  name: string
}

interface Registration {
  id: number
  data: Record<string, string>
}

export function LotterySettingsDialog({
  open,
  onOpenChange,
  source,
  contestId,
  allowRepeat,
  onSourceChange,
  onContestChange,
  onNamesChange,
  onAllowRepeatChange,
}: LotterySettingsDialogProps) {
  const [manualText, setManualText] = useState('')
  const [nameField, setNameField] = useState('name')

  // Load registration forms list
  const { data: forms = [] } = useQuery({
    queryKey: ['registration-forms'],
    queryFn: () => fetchAPI<RegistrationForm[]>('/registrations/forms'),
    enabled: open,
  })

  // Load registrations when form selected
  const { data: registrations = [] } = useQuery({
    queryKey: ['registrations', contestId],
    queryFn: () => fetchAPI<Registration[]>(`/registrations/forms/${contestId}/records`),
    enabled: !!contestId && source === 'contest',
  })

  // Update names when registrations load
  useEffect(() => {
    if (source === 'contest' && registrations.length > 0) {
      const names = registrations
        .map((r) => r.data?.[nameField] || '')
        .filter(Boolean)
      onNamesChange(names)
    }
  }, [registrations, source, nameField, onNamesChange])

  const handleManualChange = (text: string) => {
    setManualText(text)
    const names = text
      .split('\n')
      .map((l) => l.trim())
      .filter(Boolean)
    onNamesChange(names)
  }

  const nameCount =
    source === 'contest'
      ? registrations.filter((r) => r.data?.[nameField]).length
      : manualText.split('\n').filter((l) => l.trim()).length

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-md">
        <DialogHeader>
          <DialogTitle>抽奖设置</DialogTitle>
          <DialogDescription>配置抽奖名单来源和规则</DialogDescription>
        </DialogHeader>

        <div className="space-y-6 py-4">
          {/* 名单来源 */}
          <div className="space-y-2">
            <Label>名单来源</Label>
            <Select
              value={source}
              onValueChange={(v) => onSourceChange(v as LotterySource)}
            >
              <SelectTrigger>
                <SelectValue placeholder="选择来源" />
              </SelectTrigger>
              <SelectContent>
                <SelectItem value="contest">从报名表加载</SelectItem>
                <SelectItem value="manual">手动输入</SelectItem>
              </SelectContent>
            </Select>
          </div>

          {/* 报名表选择 */}
          {source === 'contest' && (
            <div className="space-y-3">
              <div className="space-y-2">
                <Label>选择报名表</Label>
                <Select
                  value={contestId || ''}
                  onValueChange={(v) => onContestChange(v || null)}
                >
                  <SelectTrigger>
                    <SelectValue placeholder="选择报名表" />
                  </SelectTrigger>
                  <SelectContent>
                    {forms.map((f) => (
                      <SelectItem key={f.id} value={String(f.id)}>
                        {f.name}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
              <div className="space-y-2">
                <Label>姓名字段 key</Label>
                <input
                  className="flex h-9 w-full rounded-md border border-input bg-transparent px-3 py-1 text-sm"
                  value={nameField}
                  onChange={(e) => setNameField(e.target.value)}
                  placeholder="name"
                />
                <p className="text-xs text-slate-400">报名数据中用作显示名的字段 key（如 name、姓名）</p>
              </div>
            </div>
          )}

          {/* 手动输入 */}
          {source === 'manual' && (
            <div className="space-y-2">
              <Label>名单</Label>
              <Textarea
                placeholder="每行输入一个名字"
                rows={6}
                value={manualText}
                onChange={(e) => handleManualChange(e.target.value)}
              />
            </div>
          )}

          {/* 允许重复抽取 */}
          <div className="flex items-center justify-between">
            <div className="space-y-0.5">
              <Label>允许重复抽取</Label>
              <p className="text-xs text-slate-400">关闭时已抽中的人不会再次出现</p>
            </div>
            <Switch checked={allowRepeat} onCheckedChange={onAllowRepeatChange} />
          </div>

          {/* 名单统计 */}
          <p className="text-sm text-slate-500">当前名单: {nameCount} 人</p>
        </div>
      </DialogContent>
    </Dialog>
  )
}
