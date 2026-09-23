<script setup lang="ts" generic="T extends Record<string, unknown>">
import { RefreshCw } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'
import EmptyState from '@/components/common/EmptyState.vue'
import { DataTable, type DataColumn } from '@/components/common'

/**
 * 参数化 OJ 代理只读表（05 §5 / 04 §3.4 OjProxyTable）
 * 纯只读：计数行 + 刷新 + DataTable（紧凑密度、sticky 表头、无分页）
 */
const props = withDefaults(
  defineProps<{
    columns: DataColumn<T>[]
    data: T[]
    loading?: boolean
    error?: boolean
    errorMessage?: string
    countText: string
    refreshing?: boolean
    emptyTitle?: string
    emptyDescription?: string
  }>(),
  {
    loading: false,
    error: false,
    errorMessage: '',
    refreshing: false,
    emptyTitle: '暂无数据',
    emptyDescription: '',
  },
)

const emit = defineEmits<{
  refresh: []
}>()
</script>

<template>
  <div class="flex min-h-0 flex-1 flex-col gap-3">
    <div class="flex shrink-0 items-center justify-between">
      <p class="text-[13px] text-muted-foreground">{{ props.countText }}</p>
      <Button
        variant="outline"
        size="sm"
        class="h-7 text-xs"
        :disabled="props.refreshing"
        @click="emit('refresh')"
      >
        <RefreshCw :class="cn('size-3.5', props.refreshing && 'animate-spin')" />
        刷新
      </Button>
    </div>

    <div class="min-h-0 flex-1">
      <DataTable
        :columns="props.columns"
        :data="props.data"
        :loading="props.loading"
        :error="props.error"
        :error-message="props.errorMessage"
        :pagination="false"
        :show-count="false"
        density="compact"
        class="h-full"
        @retry="emit('refresh')"
      >
        <template #empty>
          <EmptyState
            :title="props.emptyTitle"
            :description="props.emptyDescription"
          />
        </template>
      </DataTable>
    </div>
  </div>
</template>
