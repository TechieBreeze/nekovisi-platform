<script setup lang="ts">
// 统计卡：支持可选路由跳转、tabular-nums 数字对齐、语义化无障碍结构
import type { Component } from 'vue'
import { ArrowUpRight } from 'lucide-vue-next'

import { cn } from '@/lib/utils'

type Tone = 'primary' | 'success' | 'info' | 'warning'

const props = withDefaults(
  defineProps<{
    label: string
    value: string | number
    hint?: string
    icon?: Component
    to?: string
    /** 图标底色语义（仅装饰，数值与标签不依赖颜色传达信息） */
    tone?: Tone
  }>(),
  { hint: '', icon: undefined, to: undefined, tone: 'primary' },
)

const TONE_CLASS: Record<Tone, string> = {
  primary: 'bg-primary-soft text-primary ring-primary/10',
  success: 'bg-success-muted text-success ring-success/15',
  info: 'bg-info-muted text-info ring-info/15',
  warning: 'bg-warning-muted text-warning ring-warning/20',
}

const cardClass =
  'group block rounded-xl border border-border/80 bg-card p-4 text-left shadow-sm transition-[box-shadow,transform,border-color] duration-200 hover:border-primary/30 hover:shadow-md motion-safe:hover:-translate-y-0.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring'
</script>

<template>
  <RouterLink v-if="to" :to="to" :class="cardClass">
    <div class="flex items-start justify-between gap-3">
      <div class="min-w-0">
        <span class="text-[13px] font-medium text-muted-foreground">{{ label }}</span>
        <div class="mt-1.5 text-3xl font-semibold leading-none tabular-nums tracking-tight text-foreground">
          {{ value }}
        </div>
      </div>
      <span
        v-if="icon"
        :class="cn('flex size-9 shrink-0 items-center justify-center rounded-xl ring-1', TONE_CLASS[props.tone])"
        aria-hidden="true"
      >
        <component :is="icon" class="size-4" />
      </span>
    </div>
    <div class="mt-3 flex items-center justify-between gap-2">
      <p v-if="hint" class="truncate text-xs text-muted-foreground">{{ hint }}</p>
      <ArrowUpRight
        class="ml-auto size-3.5 shrink-0 text-muted-foreground opacity-0 transition-[opacity,transform] group-hover:opacity-100 motion-safe:group-hover:-translate-y-0.5 motion-safe:group-hover:translate-x-0.5"
        aria-hidden="true"
      />
    </div>
  </RouterLink>

  <div v-else class="rounded-xl border border-border/80 bg-card p-4 shadow-sm">
    <div class="flex items-start justify-between gap-3">
      <div class="min-w-0">
        <span class="text-[13px] font-medium text-muted-foreground">{{ label }}</span>
        <div class="mt-1.5 text-3xl font-semibold leading-none tabular-nums tracking-tight text-foreground">
          {{ value }}
        </div>
      </div>
      <span
        v-if="icon"
        :class="cn('flex size-9 shrink-0 items-center justify-center rounded-xl ring-1', TONE_CLASS[props.tone])"
        aria-hidden="true"
      >
        <component :is="icon" class="size-4" />
      </span>
    </div>
    <p v-if="hint" class="mt-3 truncate text-xs text-muted-foreground">{{ hint }}</p>
  </div>
</template>
