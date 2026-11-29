<script setup lang="ts">
// 榜单工具栏（05 §8.6）：拉取/刷新（Mock 开关）+ 导出 Excel + 恢复上次成功 + 数据源徽标
import { Download, RefreshCw } from 'lucide-vue-next'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import type { ScoreboardSource } from '@/types/contest'

defineProps<{
  isFetching: boolean
  isExporting: boolean
  hasScoreboard: boolean
  mockMode: boolean
  scoreboardSource: ScoreboardSource
  hasLastGood: boolean
  isRestoring: boolean
  archived?: boolean
}>()

const emit = defineEmits<{
  fetch: []
  export: []
  toggleMock: [checked: boolean]
  restoreLastGood: []
}>()

const sourceStatus: Partial<Record<ScoreboardSource, { text: string; variant: 'info' | 'warning' }>> = {
  last_good: { text: '当前显示：上次成功滚榜数据', variant: 'info' },
  draft: { text: '当前显示：新拉取数据（启动成功后保存）', variant: 'warning' },
  mock: { text: '当前显示：Mock 临时数据（不保存）', variant: 'warning' },
  archived: { text: '当前显示：已归档终榜（离线档案）', variant: 'info' },
}
</script>

<template>
  <div class="flex shrink-0 flex-wrap items-center gap-3">
    <Button v-if="!archived" :disabled="isFetching" class="min-w-[140px]" @click="emit('fetch')">
      <RefreshCw :class="['mr-2 size-4', isFetching && 'animate-spin']" />
      {{ isFetching ? '生成中...' : mockMode ? '生成 Mock 数据' : '拉取榜单' }}
    </Button>
    <Button variant="outline" :disabled="isExporting || !hasScoreboard" @click="emit('export')">
      <Download class="mr-2 size-4" />
      导出 Excel
    </Button>
    <Button v-if="!archived && hasLastGood && scoreboardSource !== 'last_good'" variant="outline" :disabled="isRestoring" @click="emit('restoreLastGood')">
      {{ isRestoring ? '恢复中...' : '恢复上次成功数据' }}
    </Button>
    <label v-if="!archived" class="ml-2 flex cursor-pointer items-center gap-1.5 text-sm">
      <Checkbox :model-value="mockMode" @update:model-value="(v: boolean | 'indeterminate') => emit('toggleMock', v === true)" />
      Mock 测试
    </label>
    <Badge v-if="sourceStatus[scoreboardSource]" :variant="sourceStatus[scoreboardSource]!.variant">
      {{ sourceStatus[scoreboardSource]!.text }}
    </Badge>
    <span v-if="!archived && mockMode" class="text-xs text-warning">使用随机生成的模拟数据</span>
  </div>
</template>
