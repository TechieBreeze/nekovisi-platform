import { Trophy } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import type { MedalConfig, GroupMedalConfig } from '@/types/scoreboard'

interface MedalStats {
  gold: number
  silver: number
  bronze: number
}

interface MedalConfigPanelProps {
  medalConfig: MedalConfig
  onConfigChange: (config: MedalConfig) => void
  onSave: () => void
  isSaving: boolean
  medalStats: MedalStats | null
  contestGroups?: string[]
}

const DEFAULT_GROUP_CONFIG: GroupMedalConfig = {
  gold: 10,
  gold_max: 0,
  silver: 20,
  silver_max: 0,
  bronze: 30,
  bronze_max: 0,
}

export function MedalConfigPanel({
  medalConfig,
  onConfigChange,
  onSave,
  isSaving,
  medalStats,
  contestGroups,
}: MedalConfigPanelProps) {
  const hasGroups = contestGroups && contestGroups.length > 0

  const handleGroupChange = (
    groupName: string,
    field: keyof GroupMedalConfig,
    value: number
  ) => {
    const groups = { ...(medalConfig.groups || {}) }
    groups[groupName] = {
      ...(groups[groupName] || DEFAULT_GROUP_CONFIG),
      [field]: value,
    }
    onConfigChange({ ...medalConfig, groups })
  }

  const getGroupConfig = (groupName: string): GroupMedalConfig => {
    return medalConfig.groups?.[groupName] || DEFAULT_GROUP_CONFIG
  }

  return (
    <div className="shrink-0 border rounded-lg p-4 space-y-3">
      <div className="flex items-center gap-2">
        <Trophy className="h-4 w-4 text-yellow-600" />
        <span className="text-sm font-semibold">奖牌配置</span>
      </div>

      {/* 模式选择 + 全局配置 */}
      <div className="flex flex-wrap items-end gap-4">
        <div className="space-y-1">
          <Label className="text-xs">模式</Label>
          <Select
            value={medalConfig.mode}
            onValueChange={(v) => onConfigChange({ ...medalConfig, mode: v as 'percent' | 'count' })}
          >
            <SelectTrigger className="w-28 h-8">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              <SelectItem value="percent">按百分比</SelectItem>
              <SelectItem value="count">按人数</SelectItem>
            </SelectContent>
          </Select>
        </div>
        {!hasGroups && (
          <>
            <div className="space-y-1">
              <Label className="text-xs">金奖{medalConfig.mode === 'percent' ? ' (%)' : ' (人)'}</Label>
              <Input
                type="number"
                className="w-20 h-8"
                value={medalConfig.gold}
                onChange={(e) => onConfigChange({ ...medalConfig, gold: Number(e.target.value) })}
              />
            </div>
            <div className="space-y-1">
              <Label className="text-xs">银奖{medalConfig.mode === 'percent' ? ' (%)' : ' (人)'}</Label>
              <Input
                type="number"
                className="w-20 h-8"
                value={medalConfig.silver}
                onChange={(e) => onConfigChange({ ...medalConfig, silver: Number(e.target.value) })}
              />
            </div>
            <div className="space-y-1">
              <Label className="text-xs">铜奖{medalConfig.mode === 'percent' ? ' (%)' : ' (人)'}</Label>
              <Input
                type="number"
                className="w-20 h-8"
                value={medalConfig.bronze}
                onChange={(e) => onConfigChange({ ...medalConfig, bronze: Number(e.target.value) })}
              />
            </div>
          </>
        )}
        <Button
          size="sm"
          variant="secondary"
          onClick={onSave}
          disabled={isSaving}
        >
          保存配置
        </Button>
      </div>

      {/* 分组配置表格 */}
      {hasGroups && (
        <div className="space-y-2">
          <p className="text-xs font-medium text-muted-foreground">分组奖牌配置</p>
          <div className="overflow-x-auto">
            <table className="w-full text-xs border-collapse">
              <thead>
                <tr className="border-b">
                  <th className="text-left py-1.5 pr-3 font-medium">组别</th>
                  <th className="text-center py-1.5 px-1 font-medium">金 %</th>
                  <th className="text-center py-1.5 px-1 font-medium">金上限</th>
                  <th className="text-center py-1.5 px-1 font-medium">银 %</th>
                  <th className="text-center py-1.5 px-1 font-medium">银上限</th>
                  <th className="text-center py-1.5 px-1 font-medium">铜 %</th>
                  <th className="text-center py-1.5 px-1 font-medium">铜上限</th>
                </tr>
              </thead>
              <tbody>
                {contestGroups.map((group) => {
                  const cfg = getGroupConfig(group)
                  return (
                    <tr key={group} className="border-b last:border-b-0">
                      <td className="py-1.5 pr-3 font-medium whitespace-nowrap">{group}</td>
                      <td className="py-1.5 px-1">
                        <Input type="number" className="w-16 h-7 text-xs mx-auto" value={cfg.gold}
                          onChange={(e) => handleGroupChange(group, 'gold', Number(e.target.value))} />
                      </td>
                      <td className="py-1.5 px-1">
                        <Input type="number" className="w-16 h-7 text-xs mx-auto" value={cfg.gold_max}
                          onChange={(e) => handleGroupChange(group, 'gold_max', Number(e.target.value))} />
                      </td>
                      <td className="py-1.5 px-1">
                        <Input type="number" className="w-16 h-7 text-xs mx-auto" value={cfg.silver}
                          onChange={(e) => handleGroupChange(group, 'silver', Number(e.target.value))} />
                      </td>
                      <td className="py-1.5 px-1">
                        <Input type="number" className="w-16 h-7 text-xs mx-auto" value={cfg.silver_max}
                          onChange={(e) => handleGroupChange(group, 'silver_max', Number(e.target.value))} />
                      </td>
                      <td className="py-1.5 px-1">
                        <Input type="number" className="w-16 h-7 text-xs mx-auto" value={cfg.bronze}
                          onChange={(e) => handleGroupChange(group, 'bronze', Number(e.target.value))} />
                      </td>
                      <td className="py-1.5 px-1">
                        <Input type="number" className="w-16 h-7 text-xs mx-auto" value={cfg.bronze_max}
                          onChange={(e) => handleGroupChange(group, 'bronze_max', Number(e.target.value))} />
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </div>
          <p className="text-xs text-muted-foreground">上限为 0 表示不限制数量</p>
        </div>
      )}

      {medalConfig.mode === 'percent' && !hasGroups && (
        <p className="text-xs text-muted-foreground">
          百分比基于组内有提交的人数计算。金10% 银20% 铜30% 表示：前10%金、前10%-20%银、前20%-30%铜。
        </p>
      )}
      {medalConfig.mode === 'percent' && hasGroups && (
        <p className="text-xs text-muted-foreground">
          百分比基于各组内有提交的人数独立计算，上限为 0 表示不限制。
        </p>
      )}
      <p className="text-xs text-muted-foreground">
        奖牌配置只影响 ContestHelper 榜单展示、Excel 导出和本系统颁奖页。
      </p>
      {medalStats && (
        <div className="flex gap-4 text-xs">
          <span className="text-yellow-700">金奖 {medalStats.gold} 人</span>
          <span className="text-gray-600">银奖 {medalStats.silver} 人</span>
          <span className="text-orange-700">铜奖 {medalStats.bronze} 人</span>
        </div>
      )}
    </div>
  )
}
