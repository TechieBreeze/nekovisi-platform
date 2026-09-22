import { useState, useEffect } from 'react'
import { useQuery } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select'
import { Switch } from '@/components/ui/switch'
import { Textarea } from '@/components/ui/textarea'
import { Label } from '@/components/ui/label'
import type { LotterySource } from '@/hooks/useLottery'

interface LotterySettingsPanelProps {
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
  fields: { key: string; label: string }[]
}

interface Registration {
  id: number
  data: Record<string, string>
}

export function LotterySettingsPanel({
  source,
  contestId,
  allowRepeat,
  onSourceChange,
  onContestChange,
  onNamesChange,
  onAllowRepeatChange,
}: LotterySettingsPanelProps) {
  const [manualText, setManualText] = useState('')
  const [nameField, setNameField] = useState('')

  // Load registration forms list
  const { data: forms = [] } = useQuery({
    queryKey: ['registration-forms'],
    queryFn: () => fetchAPI<RegistrationForm[]>('/registrations/forms'),
  })

  // Auto-select first form's first field when form changes
  useEffect(() => {
    if (contestId && forms.length > 0) {
      const form = forms.find(f => String(f.id) === contestId)
      if (form && form.fields.length > 0 && !nameField) {
        setNameField(form.fields[0].key)
      }
    }
  }, [contestId, forms, nameField])

  // Load registrations when form selected
  const { data: registrations = [] } = useQuery({
    queryKey: ['registrations', contestId],
    queryFn: () => fetchAPI<Registration[]>(`/registrations/forms/${contestId}/records`),
    enabled: !!contestId && source === 'contest',
  })

  // Update names when registrations load or field changes
  useEffect(() => {
    if (source === 'contest' && registrations.length > 0 && nameField) {
      const names = registrations
        .map((r) => r.data?.[nameField] || '')
        .filter(Boolean)
      onNamesChange(names)
    }
  }, [registrations, source, nameField, onNamesChange])

  // Get current form's fields for dropdown
  const currentFormFields = contestId
    ? forms.find(f => String(f.id) === contestId)?.fields || []
    : []

  const handleManualChange = (text: string) => {
    setManualText(text)
    const names = text
      .split('\n')
      .map((l) => l.trim())
      .filter(Boolean)
    onNamesChange(names)
  }

  return (
    <div className="space-y-5">
      {/* 名单来源 */}
      <div className="space-y-2">
        <Label className="text-xs font-medium text-slate-500 uppercase">名单来源</Label>
        <Select
          value={source}
          onValueChange={(v) => onSourceChange(v as LotterySource)}
        >
          <SelectTrigger className="h-9">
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
            <Label className="text-xs font-medium text-slate-500">报名表</Label>
            <Select
              value={contestId || ''}
              onValueChange={(v) => {
                onContestChange(v || null)
                setNameField('') // Reset field when form changes
              }}
            >
              <SelectTrigger className="h-9">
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
          {currentFormFields.length > 0 && (
            <div className="space-y-2">
              <Label className="text-xs font-medium text-slate-500">显示字段</Label>
              <Select
                value={nameField}
                onValueChange={setNameField}
              >
                <SelectTrigger className="h-9">
                  <SelectValue placeholder="选择字段" />
                </SelectTrigger>
                <SelectContent>
                  {currentFormFields.map((f) => (
                    <SelectItem key={f.key} value={f.key}>
                      {f.label}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            </div>
          )}
        </div>
      )}

      {/* 手动输入 */}
      {source === 'manual' && (
        <div className="space-y-2">
          <Label className="text-xs font-medium text-slate-500">名单（每行一个）</Label>
          <Textarea
            placeholder="张三&#10;李四&#10;王五"
            rows={10}
            value={manualText}
            onChange={(e) => handleManualChange(e.target.value)}
            className="text-sm resize-none"
          />
        </div>
      )}

      {/* 允许重复抽取 */}
      <div className="flex items-center justify-between py-2">
        <div className="space-y-0.5">
          <Label className="text-sm">允许重复</Label>
          <p className="text-xs text-slate-400">关闭时已抽中不再出现</p>
        </div>
        <Switch checked={allowRepeat} onCheckedChange={onAllowRepeatChange} />
      </div>
    </div>
  )
}
