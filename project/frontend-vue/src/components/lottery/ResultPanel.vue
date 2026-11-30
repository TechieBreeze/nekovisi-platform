<script setup lang="ts">
// 抽奖历史面板：统一消费主站语义令牌，支持复制、导出 CSV、撤销上轮、清空
import { computed } from 'vue'
import { Copy, Download, RotateCcw, Trash2, Trophy } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { Button } from '@/components/ui/button'
import type { LotteryRound } from '@/composables/useLottery'

const props = defineProps<{
  results: LotteryRound[]
  disabled?: boolean
}>()

const emit = defineEmits<{
  undo: []
  clear: []
}>()

const orderedResults = computed(() => [...props.results].reverse())
const totalWinners = computed(() => props.results.reduce((acc, r) => acc + r.winners.length, 0))

async function copyAll() {
  if (props.results.length === 0) return
  const lines = props.results.map((r) => {
    const tag = r.prizeLabel ? ` [${r.prizeLabel}]` : ''
    const time = r.timestamp ? ` (${r.timestamp})` : ''
    return `第${r.round}轮${tag}${time}：${r.winners.join('、')}`
  })
  try {
    await navigator.clipboard.writeText(lines.join('\n'))
    toast.success('已复制全部中奖记录')
  } catch {
    toast.error('复制失败，请检查剪贴板权限')
  }
}

function exportCsv() {
  if (props.results.length === 0) return
  const escape = (v: string) => (/[",\n]/.test(v) ? `"${v.replace(/"/g, '""')}"` : v)
  const rows = [['轮次', '奖项', '中奖者', '时间'].join(',')]
  for (const r of props.results) {
    for (const w of r.winners) {
      rows.push([`第${r.round}轮`, r.prizeLabel ?? '', w, r.timestamp ?? ''].map(escape).join(','))
    }
  }
  const blob = new Blob([`\uFEFF${rows.join('\n')}\n`], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `抽奖结果_${new Date().toISOString().slice(0, 10)}.csv`
  a.click()
  URL.revokeObjectURL(url)
}
</script>

<template>
  <div class="flex h-full flex-col bg-card text-card-foreground" aria-label="抽奖结果列表">
    <!-- 头部统计 -->
    <div class="flex h-14 shrink-0 items-center justify-between border-b border-border px-4">
      <div class="flex items-center gap-2">
        <Trophy class="size-4 text-primary" />
        <span class="text-sm font-semibold text-foreground">中奖记录</span>
        <span class="rounded-sm bg-muted px-1.5 py-0.5 text-[11px] font-medium tabular-nums text-muted-foreground">
          {{ results.length }} 轮 · {{ totalWinners }} 人
        </span>
      </div>
      <div v-if="results.length > 0" class="flex items-center gap-0.5">
        <Button
          variant="ghost"
          size="icon"
          class="size-7 text-muted-foreground hover:text-foreground"
          aria-label="复制全部结果"
          title="复制全部结果"
          @click="copyAll"
        >
          <Copy class="size-3.5" />
        </Button>
        <Button
          variant="ghost"
          size="icon"
          class="size-7 text-muted-foreground hover:text-foreground"
          aria-label="导出 CSV"
          title="导出 CSV"
          @click="exportCsv"
        >
          <Download class="size-3.5" />
        </Button>
      </div>
    </div>

    <!-- 空态 -->
    <div v-if="results.length === 0" class="flex flex-1 flex-col items-center justify-center gap-1.5 px-6 text-center">
      <Trophy class="size-7 text-muted-foreground/30" />
      <p class="text-xs font-medium text-muted-foreground">暂无抽奖记录</p>
      <p class="text-[11px] text-muted-foreground/70">抽取完成后自动本地保存，切换页面不丢失</p>
    </div>

    <!-- 历史卡片 -->
    <div v-else class="flex-1 space-y-2.5 overflow-y-auto p-3.5">
      <div
        v-for="r in orderedResults"
        :key="r.round"
        class="rounded-md border border-border bg-muted/35 p-3"
      >
        <div class="mb-2 flex items-center justify-between gap-2 text-[11px]">
          <div class="flex items-center gap-1.5">
            <span class="font-semibold text-foreground">第 {{ r.round }} 轮</span>
            <span
              v-if="r.prizeLabel"
              class="rounded-sm border border-primary/25 bg-primary-muted px-1.5 py-0.5 text-[10px] font-medium text-primary"
            >
              {{ r.prizeLabel }}
            </span>
          </div>
          <span v-if="r.timestamp" class="font-mono text-[10px] text-muted-foreground">{{ r.timestamp }}</span>
        </div>
        <div class="flex flex-wrap gap-1.5">
          <span
            v-for="(w, wi) in r.winners"
            :key="`${r.round}-${wi}`"
            class="rounded-sm border border-border bg-card px-2 py-0.5 text-xs font-medium text-foreground"
          >
            {{ w }}
          </span>
        </div>
      </div>
    </div>

    <!-- 底部操作 -->
    <div v-if="results.length > 0" class="flex shrink-0 items-center justify-between gap-2 border-t border-border px-3.5 py-2.5">
      <Button
        variant="ghost"
        size="sm"
        class="h-8 gap-1.5 text-xs text-muted-foreground hover:text-foreground"
        :disabled="disabled"
        @click="emit('undo')"
      >
        <RotateCcw class="size-3.5" />
        撤销上轮
      </Button>
      <Button
        variant="ghost"
        size="sm"
        class="h-8 gap-1.5 text-xs text-destructive hover:bg-destructive-muted hover:text-destructive"
        :disabled="disabled"
        @click="emit('clear')"
      >
        <Trash2 class="size-3.5" />
        清空记录
      </Button>
    </div>
  </div>
</template>
