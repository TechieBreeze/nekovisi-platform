<script setup lang="ts">
// 抽奖结果滚屏（05 §12）：本轮结果 + 历史 + 清除
import { Button } from '@/components/ui/button'
import type { LotteryRound } from '@/composables/useLottery'

defineProps<{
  results: LotteryRound[]
}>()

const emit = defineEmits<{
  clear: []
}>()
</script>

<template>
  <div v-if="results.length > 0" class="flex items-start gap-4" aria-label="抽奖结果列表">
    <span class="shrink-0 pt-0.5 text-sm font-medium text-muted-foreground">历史结果</span>
    <div class="max-h-20 min-w-0 flex-1 overflow-y-auto">
      <div class="flex flex-wrap gap-x-6 gap-y-1">
        <span v-for="r in results" :key="r.round" class="text-sm text-foreground">
          第{{ r.round }}轮:
          <span class="font-medium">{{ r.winners.join('、') }}</span>
        </span>
      </div>
    </div>
    <Button
      variant="ghost"
      size="sm"
      class="shrink-0 text-xs text-muted-foreground hover:text-foreground"
      @click="emit('clear')"
    >
      清空
    </Button>
  </div>
</template>
