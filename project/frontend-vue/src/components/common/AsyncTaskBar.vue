<script setup lang="ts">
// 异步任务条/卡片（04 §4.3 冻结规范：推送账号、归档清理、上传统一反馈）
// - 进度条 + 已处理/总数 + 成功/失败计数 + 失败明细（可展开）+ 操作插槽（中止/重试）
// - 可关闭（v-model:open），不阻塞其它操作
import { computed, ref } from 'vue'
import { AlertTriangle, CheckCircle2, ChevronDown, Loader2, X } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

export type AsyncTaskState = 'idle' | 'running' | 'completed' | 'failed'

const props = withDefaults(
  defineProps<{
    title: string
    status: AsyncTaskState
    total?: number
    success?: number
    failed?: number
    errors?: string[]
    /** bar = 紧凑内联（账号推送）；card = 全宽卡片（归档清理） */
    variant?: 'bar' | 'card'
    open?: boolean
  }>(),
  {
    total: 0,
    success: 0,
    failed: 0,
    errors: () => [],
    variant: 'bar',
    open: true,
  },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  'update:status': [value: AsyncTaskState]
  close: []
  abort: []
  retry: []
}>()

const errorsOpen = ref(false)

const running = computed(() => props.status === 'running')
const done = computed(() => props.status === 'completed' || props.status === 'failed')
const hasErrors = computed(() => (props.errors?.length ?? 0) > 0)
const processed = computed(() => props.success + props.failed)
const percent = computed(() =>
  props.total > 0 ? Math.min(100, Math.round((processed.value / props.total) * 100)) : 0,
)
const errorCount = computed(() => props.errors?.length ?? 0)
</script>

<template>
  <div
    v-if="open && status !== 'idle'"
    :class="
      cn(
        'rounded-xl border bg-card text-[13px] shadow-xs',
        variant === 'card' ? 'p-4' : 'p-3',
        status === 'failed' && 'border-destructive/40',
        status === 'completed' && 'border-success/40',
      )
    "
  >
    <div class="flex items-center gap-2">
      <Loader2 v-if="running" class="size-4 shrink-0 animate-spin text-primary" />
      <CheckCircle2 v-else-if="status === 'completed'" class="size-4 shrink-0 text-success" />
      <AlertTriangle v-else-if="status === 'failed'" class="size-4 shrink-0 text-destructive" />
      <span class="font-medium text-foreground">{{ title }}</span>

      <span class="ml-auto text-xs text-muted-foreground">
        <template v-if="running">
          已处理 {{ processed }}<template v-if="total > 0"> / {{ total }}</template>
        </template>
        <template v-else-if="status === 'completed'">
          成功 {{ success }}<template v-if="failed > 0">，失败 {{ failed }}</template>
        </template>
        <template v-else-if="status === 'failed'">失败 {{ failed }} 项</template>
      </span>

      <slot name="actions" />

      <Button
        v-if="variant === 'card'"
        variant="ghost"
        size="icon"
        class="size-6 text-muted-foreground"
        aria-label="关闭"
        @click="emit('close')"
      >
        <X class="size-3.5" />
      </Button>
    </div>

    <!-- 进度条 -->
    <div class="mt-2.5 h-1.5 overflow-hidden rounded-full bg-muted" role="progressbar" :aria-valuenow="percent" aria-valuemin="0" aria-valuemax="100">
      <div
        :class="
          cn(
            'h-full rounded-full transition-all duration-300',
            status === 'failed' ? 'bg-destructive' : 'bg-primary',
            running && total === 0 && 'w-1/3 animate-pulse',
          )
        "
        :style="running && total > 0 ? { width: `${percent}%` } : undefined"
      />
    </div>

    <!-- 失败明细 -->
    <div v-if="hasErrors" class="mt-2">
      <button
        type="button"
        class="inline-flex items-center gap-1 text-xs text-destructive transition-colors hover:text-destructive/80"
        @click="errorsOpen = !errorsOpen"
      >
        <ChevronDown :class="cn('size-3 transition-transform', errorsOpen && 'rotate-180')" />
        失败明细（{{ errorCount }}）
      </button>
      <ul v-if="errorsOpen" class="mt-1.5 max-h-32 space-y-1 overflow-y-auto rounded-md border border-destructive/20 bg-destructive-muted/50 p-2">
        <li v-for="(err, i) in errors" :key="i" class="text-xs leading-relaxed text-destructive">
          {{ err }}
        </li>
      </ul>
    </div>
  </div>
</template>
