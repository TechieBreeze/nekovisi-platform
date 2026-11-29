<script setup lang="ts">
// 现场操控台（scoreboard/LiveControlPanel）：ICPC Resolver 启动/停止 + 颁奖页打开
import { ref } from 'vue'
import { Monitor, Play, Presentation, Square } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'

const props = withDefaults(
  defineProps<{
    resolverRunning: boolean
    resolverStarting: boolean
    resolverPhase: string
    archived?: boolean
  }>(),
  { resolverRunning: false, resolverStarting: false, resolverPhase: '', archived: false },
)

const emit = defineEmits<{
  startResolver: []
  stopResolver: []
}>()

const contestId = defineModel<number>('contestId', { required: true })
const perRound = ref('5')

function openAward() {
  const n = parseInt(perRound.value) || 0
  const url = n > 0 ? `/award/${contestId.value}?perRound=${n}` : `/award/${contestId.value}`
  window.open(url, 'award')
}
</script>

<template>
  <div class="shrink-0 space-y-3 rounded-lg border bg-card p-4">
    <div class="flex items-center gap-2">
      <Monitor class="size-4 text-info" />
      <span class="text-sm font-semibold">现场操控台</span>
      <span class="text-xs text-muted-foreground">（ICPC Resolver + 颁奖页）</span>
    </div>

    <template v-if="!props.archived">
      <div class="flex flex-wrap items-center gap-3">
        <Button v-if="resolverRunning" variant="destructive" size="sm" @click="emit('stopResolver')">
          <Square class="mr-1.5 size-3.5" />
          停止滚榜
        </Button>
        <Button v-else variant="outline" size="sm" :disabled="resolverStarting" @click="emit('startResolver')">
          <Play class="mr-1.5 size-3.5" />
          {{ resolverStarting ? '启动中...' : '启动滚榜' }}
        </Button>
        <span v-if="resolverPhase" class="flex items-center gap-1 text-xs text-info">
          <span class="size-2 animate-pulse rounded-full bg-info" />
          {{ resolverPhase }}
        </span>
        <span v-if="resolverRunning && !resolverPhase" class="flex items-center gap-1 text-xs text-success">
          <span class="size-2 animate-pulse rounded-full bg-success" />
          运行中 — 等待 GUI 窗口出现
        </span>
      </div>
      <p class="text-xs text-muted-foreground">
        ICPC Resolver 是独立 Java 桌面应用，启动后将出现在桌面任务栏。将其拖到投屏显示器上，按空格键逐步揭晓排名。
      </p>
    </template>

    <div class="flex flex-wrap items-center gap-3" :class="!props.archived && 'border-t pt-2'">
      <Button variant="outline" size="sm" @click="openAward">
        <Presentation class="mr-1.5 size-3.5" />
        打开颁奖页
      </Button>
      <div class="flex items-center gap-1.5">
        <span class="text-xs text-muted-foreground">每轮上台</span>
        <Input v-model="perRound" type="number" class="h-7 w-14 text-xs" min="0" />
        <span class="text-xs text-muted-foreground">人</span>
      </div>
      <span class="text-xs text-muted-foreground">（0 = 不分轮）</span>
    </div>
  </div>
</template>
