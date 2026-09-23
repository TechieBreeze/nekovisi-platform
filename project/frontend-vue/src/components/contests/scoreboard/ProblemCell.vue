<script setup lang="ts">
// 榜单单题结果单元格（05 §8.6）：AC 绿 / WA 红 / 未交灰 / first-solve 高亮；亮暗双套令牌
import { cn } from '@/lib/utils'
import type { ProblemResult } from '@/types/contest'

defineProps<{
  result?: ProblemResult
}>()
</script>

<template>
  <span v-if="!result" class="text-muted-foreground/30">·</span>
  <span
    v-else-if="result.solved"
    :class="
      cn(
        'inline-block rounded px-1.5 py-0.5 font-mono text-xs',
        'bg-success-muted text-success',
        result.first_to_solve && 'font-bold',
      )
    "
  >
    {{ result.first_to_solve ? '★' : '' }}{{ result.time }}<span v-if="result.num_judged > 1" class="text-[10px] opacity-70">/{{ result.num_judged }}</span>
  </span>
  <span v-else-if="result.num_judged > 0" class="inline-block rounded bg-destructive-muted px-1.5 py-0.5 font-mono text-xs text-destructive">
    -{{ result.num_judged }}
  </span>
  <span v-else-if="result.num_pending > 0" class="font-mono text-xs text-info">?</span>
  <span v-else class="text-muted-foreground/30">·</span>
</template>
