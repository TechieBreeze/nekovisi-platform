<script setup lang="ts">
// 精密机械老虎机：单 rAF 直接驱动 GPU translate3d（滚动期零 Vue 重渲染），100% 跟随主站亮暗语义令牌
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Dice5 } from 'lucide-vue-next'

import type { LotteryStatus } from '@/composables/useLottery'

const ITEM_HEIGHT = 72
const VISIBLE_ITEMS = 5
const VIEWPORT_HEIGHT = ITEM_HEIGHT * VISIBLE_ITEMS
const CENTER_TOP = (VIEWPORT_HEIGHT - ITEM_HEIGHT) / 2

const props = defineProps<{
  names: string[]
  allNames?: string[]
  winners: string[]
  status: LotteryStatus
  prizeLabel?: string
  roundNumber?: number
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

interface ColumnModel {
  id: number
  displayList: string[]
  winnerIdx: number
  targetOffset: number
  stopped: boolean
}

interface AnimTrack {
  startAt: number
  duration: number
  targetOffset: number
  done: boolean
}

const columns = ref<ColumnModel[]>([])
const stripEls = new Map<number, HTMLElement>()
let animTracks: AnimTrack[] = []
let sharedRaf = 0
let colSeq = 0

function setStripRef(idx: number, el: unknown) {
  if (el instanceof HTMLElement) {
    stripEls.set(idx, el)
  } else {
    stripEls.delete(idx)
  }
}

const poolForDisplay = computed(() => {
  if (props.allNames && props.allNames.length > 0) return props.allNames
  return props.names
})

const hasPool = computed(() => poolForDisplay.value.length > 0)

function stopLoop() {
  if (sharedRaf) {
    cancelAnimationFrame(sharedRaf)
    sharedRaf = 0
  }
  animTracks = []
}

/**
 * 全局 C∞ 连续机械滚轮缓动（无分段拐点、无速度突变）：
 * 速度剖面 v(t) = 20 * t * (1 - t)^3，从 0 平滑加速至 t=0.25 峰值，随后单调丝滑减速至 0。
 * 精确闭式积分：f(t) = 1 - (1 - t)^4 * (1 + 4t)
 */
function reelEase(t: number): number {
  if (t <= 0) return 0
  if (t >= 1) return 1
  const inv = 1 - t
  const inv2 = inv * inv
  return 1 - inv2 * inv2 * (1 + 4 * t)
}

function applyOffsetDirect(idx: number, offset: number) {
  const el = stripEls.get(idx)
  if (el) {
    el.style.transform = `translate3d(0, ${-offset.toFixed(2)}px, 0)`
  }
}

/** 切回页面或水合历史记录时，直接定格在上一轮中奖位置 */
async function hydrateSettledColumns() {
  if (props.status === 'rolling') return
  stopLoop()
  if (props.winners.length === 0) {
    columns.value = []
    return
  }
  const pool = poolForDisplay.value.length > 0 ? poolForDisplay.value : props.winners
  columns.value = props.winners.map((winner) => {
    const others = pool.filter((n) => n !== winner)
    const pick = (i: number) => others[i % others.length] || winner
    const strip = [pick(0), pick(1), winner, pick(2), pick(3)]
    const winnerIdx = 2
    const targetOffset = winnerIdx * ITEM_HEIGHT - CENTER_TOP
    return {
      id: ++colSeq,
      displayList: strip,
      winnerIdx,
      targetOffset,
      stopped: true,
    }
  })
  await nextTick()
  columns.value.forEach((col, idx) => applyOffsetDirect(idx, col.targetOffset))
}

async function startSpin() {
  stopLoop()
  const basePool = poolForDisplay.value.length > 0 ? poolForDisplay.value : props.winners
  const created: ColumnModel[] = props.winners.map((winner) => {
    const others = shuffle(basePool.filter((n) => n !== winner))
    const strip: string[] = []
    // 42 项长度配合全局 C∞ 缓动曲线，起步轻快、末段自然减速落定
    for (let i = 0; i < 42; i++) {
      strip.push(others[i % others.length] || basePool[i % basePool.length] || winner)
    }
    const winnerIdx = strip.length
    strip.push(winner)
    for (let i = 0; i < 4; i++) {
      strip.push(others[(i + 5) % others.length] || basePool[i % basePool.length] || winner)
    }
    return {
      id: ++colSeq,
      displayList: strip,
      winnerIdx,
      targetOffset: winnerIdx * ITEM_HEIGHT - CENTER_TOP,
      stopped: false,
    }
  })

  columns.value = created
  await nextTick()

  const baseNow = performance.now()
  animTracks = created.map((col, idx) => {
    applyOffsetDirect(idx, 0)
    return {
      startAt: baseNow + idx * 120,
      duration: 2800 + idx * 380,
      targetOffset: col.targetOffset,
      done: false,
    }
  })

  const frame = (now: number) => {
    let allDone = true
    for (let i = 0; i < animTracks.length; i++) {
      const tr = animTracks[i]!
      if (tr.done) continue
      const elapsed = now - tr.startAt
      if (elapsed <= 0) {
        allDone = false
        continue
      }
      const progress = Math.min(elapsed / tr.duration, 1)
      const offset = reelEase(progress) * tr.targetOffset
      applyOffsetDirect(i, offset)

      if (progress >= 1) {
        tr.done = true
        applyOffsetDirect(i, tr.targetOffset)
        // 仅在单列真正落定那一帧触发一次响应式更新
        if (columns.value[i]) {
          columns.value[i]!.stopped = true
        }
      } else {
        allDone = false
      }
    }

    if (allDone) {
      sharedRaf = 0
      emit('complete')
      return
    }
    sharedRaf = requestAnimationFrame(frame)
  }

  sharedRaf = requestAnimationFrame(frame)
}

onMounted(() => {
  void hydrateSettledColumns()
})

watch(
  () => props.status,
  (status) => {
    if (status === 'rolling') {
      void startSpin()
    } else if (status === 'idle' && props.winners.length === 0) {
      stopLoop()
      columns.value = []
    } else if (status === 'idle' && props.winners.length > 0 && columns.value.length === 0) {
      void hydrateSettledColumns()
    }
  },
)

watch(
  () => props.winners,
  (winners) => {
    if (props.status !== 'rolling') {
      if (winners.length === 0) {
        stopLoop()
        columns.value = []
      } else if (
        columns.value.length !== winners.length ||
        columns.value.some((c, i) => c.displayList[c.winnerIdx] !== winners[i])
      ) {
        void hydrateSettledColumns()
      }
    }
  },
)

onBeforeUnmount(() => {
  stopLoop()
  stripEls.clear()
})

const reelCount = computed(() => Math.max(columns.value.length, props.winners.length, 1))

const reelWidthClass = computed(() => {
  const n = reelCount.value
  if (n <= 1) return 'w-full max-w-[440px]'
  if (n === 2) return 'w-[290px] sm:w-[340px]'
  if (n === 3) return 'w-[220px] sm:w-[252px]'
  if (n <= 5) return 'w-[172px] sm:w-[196px]'
  return 'w-[152px] sm:w-[168px]'
})

const winnerTextSize = computed(() => {
  const n = reelCount.value
  if (n <= 1) return 'text-4xl'
  if (n === 2) return 'text-3xl'
  if (n === 3) return 'text-2xl'
  return 'text-xl'
})

const statusMeta = computed(() => {
  if (props.status === 'rolling') {
    return { label: '抽取中', dot: 'bg-primary animate-pulse', text: 'text-primary' }
  }
  if (props.status === 'complete' || (props.winners.length > 0 && columns.value.length > 0)) {
    return { label: '结果已锁定', dot: 'bg-success', text: 'text-success' }
  }
  return { label: '就绪', dot: 'bg-muted-foreground/40', text: 'text-muted-foreground' }
})
</script>

<template>
  <!-- 无名单空态 -->
  <div
    v-if="!hasPool"
    class="mx-auto flex w-full max-w-2xl flex-col items-center justify-center gap-3 rounded-lg border border-dashed border-border bg-card px-8 py-16 text-center"
    :style="{ minHeight: `${VIEWPORT_HEIGHT + 72}px` }"
  >
    <div class="flex size-12 items-center justify-center rounded-md border border-border bg-muted text-muted-foreground">
      <Dice5 class="size-6" />
    </div>
    <p class="text-base font-medium text-foreground">在左侧面板加载名单后开始抽奖</p>
    <p class="text-xs text-muted-foreground">支持从报名表加载字段或手动粘贴名单，所有抽奖记录自动持久化</p>
  </div>

  <!-- 精密机械老虎机面板（完全对齐主站卡片与边框语言） -->
  <div v-else class="mx-auto w-full max-w-5xl overflow-hidden rounded-lg border border-border bg-card shadow-md">
    <!-- 顶部机械状态栏 -->
    <div class="flex items-center justify-between gap-3 border-b border-border bg-muted/50 px-5 py-3">
      <div class="flex items-center gap-2.5 text-xs">
        <span class="font-mono font-semibold tracking-wider text-muted-foreground">
          {{ roundNumber ? `ROUND ${String(roundNumber).padStart(2, '0')}` : 'READY' }}
        </span>
        <span v-if="prizeLabel" class="h-3.5 w-px bg-border" />
        <span
          v-if="prizeLabel"
          class="rounded-sm border border-primary/25 bg-primary-muted px-2 py-0.5 font-medium text-primary"
        >
          {{ prizeLabel }}
        </span>
      </div>

      <div class="flex items-center gap-2 text-xs font-medium" :class="statusMeta.text">
        <span class="size-2 rounded-full" :class="statusMeta.dot" />
        <span>{{ statusMeta.label }}</span>
      </div>
    </div>

    <!-- 滚轮视窗舱 -->
    <div class="relative bg-muted/35 px-5 py-6 sm:px-7">
      <!-- 左右中奖标尺刻度 -->
      <div
        class="pointer-events-none absolute left-2 top-1/2 z-20 flex -translate-y-1/2 items-center gap-1 text-primary"
        aria-hidden="true"
      >
        <span class="block h-4 w-1 rounded-xs bg-primary" />
        <span class="block h-[2px] w-2 bg-primary/70" />
      </div>
      <div
        class="pointer-events-none absolute right-2 top-1/2 z-20 flex -translate-y-1/2 items-center gap-1 text-primary"
        aria-hidden="true"
      >
        <span class="block h-[2px] w-2 bg-primary/70" />
        <span class="block h-4 w-1 rounded-xs bg-primary" />
      </div>

      <!-- 待机槽 -->
      <div v-if="columns.length === 0" class="flex items-center justify-center">
        <div class="w-full max-w-[440px]">
          <div
            class="reel-viewport relative overflow-hidden rounded-md border border-border bg-card"
            :style="{ height: `${VIEWPORT_HEIGHT}px` }"
          >
            <div class="absolute inset-0 flex flex-col items-center justify-center gap-1.5">
              <span class="font-mono text-5xl font-bold text-muted-foreground/25">?</span>
              <span class="font-mono text-[11px] tracking-[0.18em] text-muted-foreground/60 uppercase">
                PRESS SPACE TO DRAW
              </span>
            </div>
            <div
              class="pointer-events-none absolute inset-x-0 border-y border-dashed border-border bg-muted/25"
              :style="{ top: `${CENTER_TOP}px`, height: `${ITEM_HEIGHT}px` }"
            />
            <div class="reel-fade-top pointer-events-none absolute inset-x-0 top-0 h-20" />
            <div class="reel-fade-bottom pointer-events-none absolute inset-x-0 bottom-0 h-20" />
          </div>
        </div>
      </div>

      <!-- 滚动 / 定格滚轮列 -->
      <div v-else class="flex flex-wrap items-center justify-center gap-3.5 sm:gap-4">
        <div
          v-for="(col, idx) in columns"
          :key="col.id"
          class="flex flex-col gap-1.5"
          :class="reelWidthClass"
        >
          <!-- 单列编号与锁定灯 -->
          <div class="flex items-center justify-between px-1 font-mono text-[11px]">
            <span class="text-muted-foreground">#{{ String(idx + 1).padStart(2, '0') }}</span>
            <span class="inline-flex items-center gap-1.5" :class="col.stopped ? 'text-primary' : 'text-muted-foreground/60'">
              <span
                class="size-1.5 rounded-xs transition-colors"
                :class="col.stopped ? 'bg-primary' : 'bg-muted-foreground/30'"
              />
              {{ col.stopped ? 'LOCKED' : 'SPIN' }}
            </span>
          </div>

          <div
            class="reel-viewport relative w-full overflow-hidden rounded-md border bg-card transition-colors duration-200"
            :class="col.stopped ? 'border-primary/60' : 'border-border'"
            :style="{ height: `${VIEWPORT_HEIGHT}px` }"
          >
            <!-- 中央选框底衬 -->
            <div
              class="pointer-events-none absolute inset-x-0 border-y transition-colors duration-200"
              :class="col.stopped ? 'border-primary bg-primary-muted/55' : 'border-border bg-muted/40'"
              :style="{ top: `${CENTER_TOP}px`, height: `${ITEM_HEIGHT}px` }"
            />

            <!-- GPU 独立合成滚轮纸带 -->
            <div
              :ref="(el) => setStripRef(idx, el)"
              class="reel-strip absolute inset-x-0 top-0"
            >
              <div
                v-for="(name, i) in col.displayList"
                :key="i"
                class="flex items-center justify-center overflow-hidden px-3 text-center"
                :style="{ height: `${ITEM_HEIGHT}px` }"
              >
                <span
                  class="truncate font-semibold tracking-tight"
                  :class="
                    col.stopped && i === col.winnerIdx
                      ? `${winnerTextSize} reel-winner-pop font-bold text-primary`
                      : 'text-xl text-muted-foreground/65'
                  "
                  :title="name"
                >
                  {{ name }}
                </span>
              </div>
            </div>

            <!-- 无缝匹配 bg-card 的上下淡出遮罩（亮暗主题自动一致） -->
            <div class="reel-fade-top pointer-events-none absolute inset-x-0 top-0 h-20" />
            <div class="reel-fade-bottom pointer-events-none absolute inset-x-0 bottom-0 h-20" />
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.reel-viewport {
  contain: layout style paint;
}

.reel-strip {
  will-change: transform;
  backface-visibility: hidden;
  transform: translate3d(0, 0, 0);
}

.reel-fade-top {
  background: linear-gradient(
    to bottom,
    var(--color-card) 0%,
    color-mix(in oklch, var(--color-card) 75%, transparent) 45%,
    transparent 100%
  );
}

.reel-fade-bottom {
  background: linear-gradient(
    to top,
    var(--color-card) 0%,
    color-mix(in oklch, var(--color-card) 75%, transparent) 45%,
    transparent 100%
  );
}

@keyframes reel-pop {
  0% {
    transform: scale(0.95);
  }
  55% {
    transform: scale(1.04);
  }
  100% {
    transform: scale(1);
  }
}

.reel-winner-pop {
  animation: reel-pop 240ms cubic-bezier(0.22, 1, 0.36, 1) both;
}
</style>
