<script setup lang="ts">
// 通用状态徽标（04 §3.3 冻结规范）
// - 比赛状态 5 值：preparing(蓝) / running(绿+光点) / finished(灰) / archiving(琥珀+spinner) / archived(紫)
// - 账号推送状态 4 值：pending(灰) / pushing(蓝+光点) / pushed(绿) / failed(红)
// 只消费语义令牌，禁止页面各自实现。
import { computed } from 'vue'

import { Badge } from '@/components/ui/badge'
import { cn } from '@/lib/utils'

type ContestStatus = 'preparing' | 'running' | 'finished' | 'archiving' | 'archived'
type AccountPushStatus = 'pending' | 'pushing' | 'pushed' | 'failed'

const props = withDefaults(
  defineProps<{
    /** 状态值（比赛状态 或 账号推送状态） */
    status: string
    /** 是否显示呼吸光点（running/pushing 自动开启） */
    dot?: boolean
    className?: string
  }>(),
  { dot: true, className: '' },
)

interface BadgeStyle {
  label: string
  variant: 'default' | 'secondary' | 'outline' | 'success' | 'warning' | 'destructive' | 'info' | 'neutral'
  textClass?: string
  pulse?: boolean
  spinner?: boolean
}

const CONTEST_STYLES: Record<ContestStatus, BadgeStyle> = {
  preparing: { label: '准备中', variant: 'info' },
  running: { label: '进行中', variant: 'success', pulse: true },
  finished: { label: '已结束', variant: 'neutral' },
  archiving: { label: '归档清理中', variant: 'warning', spinner: true },
  archived: { label: '已归档', variant: 'outline', textClass: 'text-status-archived' },
}

const ACCOUNT_STYLES: Record<AccountPushStatus, BadgeStyle> = {
  pending: { label: '未推送', variant: 'neutral' },
  pushing: { label: '推送中', variant: 'info', pulse: true },
  pushed: { label: '已推送', variant: 'success' },
  failed: { label: '失败', variant: 'destructive' },
}

const style = computed<BadgeStyle>(() => {
  if (props.status in CONTEST_STYLES) return CONTEST_STYLES[props.status as ContestStatus]
  if (props.status in ACCOUNT_STYLES) return ACCOUNT_STYLES[props.status as AccountPushStatus]
  return { label: props.status, variant: 'neutral' }
})

const showDot = computed(() => props.dot && (style.value.pulse || style.value.spinner))
</script>

<template>
  <Badge :variant="style.variant" :class="cn('whitespace-nowrap', style.textClass, className)">
    <span
      v-if="showDot"
      :class="
        cn(
          'inline-block size-1.5 rounded-full',
          style.spinner && 'animate-spin border',
          style.pulse && 'animate-pulse bg-current',
        )
      "
      aria-hidden="true"
    />
    {{ style.label }}
  </Badge>
</template>
