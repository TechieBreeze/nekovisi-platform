<script setup lang="ts">
// 老虎机（05 §12）：每列独立 rAF 滚动动画，winner 停在视口中央；全部列停稳后 emit complete
import { onBeforeUnmount, ref, watch } from 'vue'
import { Dice5 } from 'lucide-vue-next'

import { cn } from '@/lib/utils'
import type { LotteryStatus } from '@/composables/useLottery'

const ITEM_HEIGHT = 72
const VISIBLE_ITEMS = 5
const VIEWPORT_HEIGHT = ITEM_HEIGHT * VISIBLE_ITEMS

const props = defineProps<{
  names: string[]
  winners: string[]
  status: LotteryStatus
}>()

const emit = defineEmits<{
  complete: []
}>()

function shuffle<T>(arr: T[]): T[] {
  const a = [...arr]
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1))
    ;[a[i], a[j]] = [a[j], a[i]]
  }
  return a
}

interface ColumnState {
  displayList: string[]
  offset: number
  winnerIdx: number
  stopped: boolean
  raf: number
  startTime: number
}

const columns = ref<ColumnState[]>([])
const stoppedRef = new Set<number>()

watch(
  () => props.status,
  (status) => {
    if (status === 'rolling') {
      stoppedRef.clear()
      columns.value = props.winners.map((winner, idx) => {
        const col = createColumn(winner, idx)
        animateColumn(col, idx, winner)
        return col
      })
    }
  },
)

function createColumn(winner: string, idx: number): ColumnState {
  const others = shuffle(props.names.filter((n) => n !== winner))
  const strip: string[] = []
  for (let i = 0; i < 50; i++) {
    strip.push(others[i % others.length] || props.names[i % props.names.length])
  }
  const wIdx = strip.length
  strip.push(winner)
  for (let i = 0; i < 4; i++) {
    strip.push(others[(i + 7) % others.length] || props.names[i % props.names.length])
  }
  return { displayList: strip, offset: 0, winnerIdx: wIdx, stopped: false, raf: 0, startTime: 0 }
}

function animateColumn(col: ColumnState, idx: number, winner: string) {
  const delay = idx * 500
  const totalDuration = 3500 + delay
  const targetOffset = col.winnerIdx * ITEM_HEIGHT - (VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2

  col.startTime = performance.now() + delay

  const step = (now: number) => {
    const elapsed = now - col.startTime
    if (elapsed < 0) {
      col.raf = requestAnimationFrame(step)
      return
    }
    const progress = Math.min(elapsed / totalDuration, 1)
    const eased =
      progress < 0.3
        ? (progress / 0.3) * (progress / 0.3) * 0.3
        : 0.3 + 0.7 * (1 - Math.pow(1 - (progress - 0.3) / 0.7, 4))
    col.offset = eased * targetOffset

    if (progress >= 1) {
      col.offset = targetOffset
      col.stopped = true
      stoppedRef.add(idx)
      if (stoppedRef.size === props.winners.length) {
        emit('complete')
      }
      return
    }
    col.raf = requestAnimationFrame(step)
  }
  col.raf = requestAnimationFrame(step)
}

onBeforeUnmount(() => {
  for (const col of columns.value) {
    if (col.raf) cancelAnimationFrame(col.raf)
  }
})

function columnWidth(): string {
  const count = Math.max(props.winners.length, 1)
  if (count <= 1) return 'w-[380px]'
  if (count <= 2) return 'w-[320px]'
  if (count <= 3) return 'w-[270px]'
  if (count <= 5) return 'w-[220px]'
  return 'w-[180px]'
}
</script>

<template>
  <!-- 无名单 -->
  <div v-if="names.length === 0" class="flex flex-col items-center justify-center gap-4" :style="{ height: `${VIEWPORT_HEIGHT}px` }">
    <Dice5 class="size-16 text-muted-foreground/30" />
    <p class="text-lg text-muted-foreground">在左侧面板加载名单后开始抽奖</p>
  </div>

  <!-- 空闲占位 -->
  <div v-else-if="status === 'idle' && winners.length === 0" class="flex items-center justify-center gap-5">
    <div :class="columnWidth()">
      <div
        class="relative overflow-hidden rounded-2xl border bg-gradient-to-b from-muted to-card shadow-inner"
        :style="{ height: `${VIEWPORT_HEIGHT}px` }"
      >
        <div class="absolute inset-0 flex items-center justify-center">
          <span class="text-5xl font-black text-muted-foreground/20">?</span>
        </div>
        <div class="absolute inset-x-0 top-0 h-20 bg-gradient-to-b from-background to-transparent" />
        <div class="absolute inset-x-0 bottom-0 h-20 bg-gradient-to-t from-background to-transparent" />
        <div
          class="absolute inset-x-0 rounded-lg border-2 border-dashed border-muted-foreground/20"
          :style="{ top: `${(VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2}px`, height: `${ITEM_HEIGHT}px` }"
        />
      </div>
    </div>
  </div>

  <!-- 滚动列 -->
  <div v-else class="flex flex-wrap items-center justify-center gap-5">
    <div v-for="(col, idx) in columns" :key="`col-${idx}`" :class="columnWidth()">
      <div
        class="relative overflow-hidden rounded-2xl border bg-gradient-to-b from-muted to-card shadow-inner"
        :style="{ height: `${VIEWPORT_HEIGHT}px` }"
      >
        <div class="absolute w-full" :style="{ transform: `translateY(${-col.offset}px)` }">
          <div
            v-for="(name, i) in col.displayList"
            :key="`${idx}-${i}`"
            class="flex items-center justify-center overflow-hidden whitespace-nowrap px-4"
            :style="{ height: `${ITEM_HEIGHT}px` }"
          >
            <span
              class="font-bold transition-all duration-500"
              :class="
                col.stopped && i === col.winnerIdx
                  ? 'scale-110 text-4xl text-primary'
                  : 'text-2xl text-muted-foreground'
              "
            >
              {{ name }}
            </span>
          </div>
        </div>
        <!-- 中央高亮 -->
        <div
          class="absolute inset-x-0 rounded-lg border-2 transition-colors duration-300"
          :class="col.stopped && col.winnerIdx >= 0 ? 'border-primary bg-primary-muted/40' : 'border-primary/30 bg-primary-muted/20'"
          :style="{ top: `${(VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2}px`, height: `${ITEM_HEIGHT}px` }"
        />
        <!-- 渐隐遮罩 -->
        <div class="pointer-events-none absolute inset-x-0 top-0 h-24 bg-gradient-to-b from-background via-background/80 to-transparent" />
        <div class="pointer-events-none absolute inset-x-0 bottom-0 h-24 bg-gradient-to-t from-background via-background/80 to-transparent" />
      </div>
    </div>
  </div>
</template>
