<script setup lang="ts">
// 分段控制器（05 §7 比赛列表状态筛选）：全部/准备中/进行中/已结束/已归档，带计数
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

export interface SegmentOption {
  value: string
  label: string
  count?: number
}

const props = withDefaults(
  defineProps<{
    options: SegmentOption[]
    modelValue: string
    showCount?: boolean
  }>(),
  { showCount: true },
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()
</script>

<template>
  <div role="tablist" aria-label="状态筛选" class="inline-flex flex-wrap items-center gap-1 rounded-xl border border-border/80 bg-card p-1 shadow-xs">
    <button
      v-for="opt in options"
      :key="opt.value"
      type="button"
      role="tab"
      :aria-selected="modelValue === opt.value"
      :class="
        cn(
          'inline-flex h-7 items-center gap-1.5 rounded-lg px-3 text-xs font-medium transition-[color,background-color,box-shadow] focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-ring',
          modelValue === opt.value
            ? 'bg-primary text-primary-foreground shadow-sm'
            : 'text-muted-foreground hover:bg-accent hover:text-foreground',
        )
      "
      @click="emit('update:modelValue', opt.value)"
    >
      {{ opt.label }}
      <span v-if="showCount && opt.count !== undefined" :class="cn('text-[11px]', modelValue === opt.value ? 'text-primary-foreground/80' : 'text-muted-foreground')">
        {{ opt.count }}
      </span>
    </button>
  </div>
</template>
