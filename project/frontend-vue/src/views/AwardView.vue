<script setup lang="ts">
// 颁奖全屏 /award/:contestId（05 §11）：组 × 奖牌 × 轮次 幻灯片
// 点击/空格/Enter/→ 下一页、← 上一页；左上角返回 + Esc 退出；可选自动播放（每页 8s）
// 深色展示屏：仅消费设计令牌（medal-* 奖牌主题色 + background/card），不硬编码色值。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowLeft, Play, Square } from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'

import { getScoreboard } from '@/api/contests'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'
import type { ScoreboardRow } from '@/types/contest'

interface AwardSlide {
  group: string
  medal: 'gold' | 'silver' | 'bronze'
  label: string
  emoji: string
  rows: ScoreboardRow[]
  round: number
  totalRounds: number
}

const MEDAL_DEFS: Array<{ medal: 'gold' | 'silver' | 'bronze'; label: string; emoji: string }> = [
  { medal: 'bronze', label: '铜奖', emoji: '🥉' },
  { medal: 'silver', label: '银奖', emoji: '🥈' },
  { medal: 'gold', label: '金奖', emoji: '🥇' },
]

const route = useRoute()
const router = useRouter()
const contestId = computed(() => String(route.params.contestId ?? ''))
const perRound = computed(() => {
  const v = Number(route.query.perRound ?? 0)
  return Number.isFinite(v) && v > 0 ? v : 0
})

// ─── 数据加载 ──────────────────────────────────────────────────
const loading = ref(true)
const error = ref('')
const rows = ref<ScoreboardRow[]>([])

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await getScoreboard(Number(contestId.value))
    rows.value = data.rows ?? []
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)

// ─── 构建页面 ──────────────────────────────────────────────────
const pages = computed<AwardSlide[]>(() => {
  const result: AwardSlide[] = []
  const groupSet = new Set<string>()
  for (const row of rows.value) {
    if (row.group) groupSet.add(row.group)
  }
  const groups = groupSet.size > 0 ? [...groupSet] : ['']

  for (const def of MEDAL_DEFS) {
    for (const group of groups) {
      const matched = rows.value.filter(
        (r) => r.medal === def.medal && (group === '' ? true : r.group === group),
      )
      if (matched.length === 0) continue

      if (perRound.value > 0) {
        const totalRounds = Math.ceil(matched.length / perRound.value)
        const reversed = [...matched].reverse()
        for (let i = 0; i < totalRounds; i++) {
          result.push({
            ...def,
            group,
            rows: reversed.slice(i * perRound.value, (i + 1) * perRound.value),
            round: i + 1,
            totalRounds,
          })
        }
      } else {
        result.push({ ...def, group, rows: matched, round: 1, totalRounds: 1 })
      }
    }
  }
  return result
})

const currentPage = ref(0)

watch(pages, () => {
  if (currentPage.value >= pages.value.length) currentPage.value = 0
})

const page = computed<AwardSlide | null>(() => pages.value[currentPage.value] ?? null)

function navigate(dir: 1 | -1) {
  if (pages.value.length === 0) return
  currentPage.value = Math.max(0, Math.min(pages.value.length - 1, currentPage.value + dir))
}

// ─── 键盘 / 自动播放 ───────────────────────────────────────────
const autoplay = ref(false)
let autoplayTimer: ReturnType<typeof setTimeout> | null = null

function stopAutoplay() {
  if (autoplayTimer) clearTimeout(autoplayTimer)
  autoplayTimer = null
}

function scheduleAutoplay() {
  stopAutoplay()
  if (!autoplay.value || pages.value.length <= 1) return
  autoplayTimer = setTimeout(() => {
    if (currentPage.value >= pages.value.length - 1) {
      autoplay.value = false
      return
    }
    navigate(1)
    scheduleAutoplay()
  }, 8000)
}

watch(autoplay, (on) => {
  if (on) scheduleAutoplay()
  else stopAutoplay()
})

watch([currentPage, pages], () => {
  if (autoplay.value) scheduleAutoplay()
})

function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'ArrowRight' || e.key === ' ' || e.key === 'Enter') {
    e.preventDefault()
    navigate(1)
  } else if (e.key === 'ArrowLeft') {
    e.preventDefault()
    navigate(-1)
  } else if (e.key === 'Escape') {
    void router.push(`/contests/${contestId.value}`)
  }
}

onMounted(() => window.addEventListener('keydown', handleKeydown))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
  stopAutoplay()
})

function goBack() {
  void router.push(`/contests/${contestId.value}`)
}

const medalTextClass: Record<string, string> = {
  gold: 'text-medal-gold',
  silver: 'text-medal-silver',
  bronze: 'text-medal-bronze',
}
</script>

<template>
  <div class="flex h-screen w-screen flex-col bg-background text-foreground">
    <!-- 顶栏：返回 + 自动播放 -->
    <div class="flex h-14 shrink-0 items-center justify-between border-b border-border/60 px-4">
      <Button variant="ghost" size="sm" class="gap-1.5 text-muted-foreground" @click="goBack">
        <ArrowLeft class="size-4" />
        返回比赛详情
      </Button>
      <div class="flex items-center gap-2 text-xs text-muted-foreground">
        <span>← → 翻页 · 空格/Enter 下一页 · Esc 退出</span>
        <Button
          variant="outline"
          size="sm"
          class="gap-1.5"
          :aria-label="autoplay ? '停止自动播放' : '自动播放（每页 8 秒）'"
          @click="autoplay = !autoplay"
        >
          <Square v-if="autoplay" class="size-3.5" />
          <Play v-else class="size-3.5" />
          {{ autoplay ? '停止自动播放' : '自动播放' }}
        </Button>
      </div>
    </div>

    <!-- 加载 -->
    <div v-if="loading" class="flex flex-1 flex-col items-center justify-center gap-3">
      <div class="size-10 animate-spin rounded-full border-2 border-primary border-t-transparent" />
      <p class="text-sm text-muted-foreground">加载榜单中...</p>
    </div>

    <!-- 错误 -->
    <div v-else-if="error" class="flex flex-1 flex-col items-center justify-center gap-3">
      <p class="text-lg text-destructive">{{ error }}</p>
      <Button variant="outline" size="sm" @click="goBack">返回比赛详情</Button>
    </div>

    <!-- 空态 -->
    <div v-else-if="pages.length === 0" class="flex flex-1 flex-col items-center justify-center gap-3">
      <p class="text-lg text-muted-foreground">暂无获奖数据，请先配置奖牌并拉取榜单</p>
      <Button variant="outline" size="sm" @click="goBack">返回比赛详情</Button>
    </div>

    <!-- 幻灯片 -->
    <div
      v-else-if="page"
      class="flex min-h-0 flex-1 cursor-pointer select-none flex-col items-center justify-center px-8"
      @click="navigate(1)"
    >
      <Transition name="award-fade" mode="out-in">
        <div :key="`${page.group}-${page.medal}-${page.round}`" class="flex w-full max-w-3xl flex-col items-center">
          <!-- 奖项标题 -->
          <div class="mb-8 text-center">
            <span class="text-6xl">{{ page.emoji }}</span>
            <h1 class="mt-4 text-5xl font-bold" :class="medalTextClass[page.medal]">
              <span v-if="page.group" class="mr-3 text-3xl opacity-70">{{ page.group }}</span>
              {{ page.label }}
            </h1>
            <p v-if="page.totalRounds > 1" class="mt-2 text-2xl opacity-70" :class="medalTextClass[page.medal]">
              第 {{ page.round }}/{{ page.totalRounds }} 轮
            </p>
            <p class="mt-2 text-sm text-muted-foreground">{{ page.rows.length }} 支队伍</p>
          </div>

          <!-- 获奖队伍列表 -->
          <div class="max-h-[60vh] w-full space-y-3 overflow-auto px-8">
            <div
              v-for="row in page.rows"
              :key="row.team_id"
              class="flex items-center gap-4 rounded-lg border border-border/60 bg-card/60 px-6 py-3 backdrop-blur-sm"
            >
              <span class="w-10 text-right font-mono text-2xl font-bold text-muted-foreground">
                {{ row.rank }}
              </span>
              <div class="min-w-0 flex-1">
                <p class="truncate text-xl font-semibold text-foreground">{{ row.team_name }}</p>
                <p v-if="row.organization" class="truncate text-sm text-muted-foreground">{{ row.organization }}</p>
              </div>
              <div class="shrink-0 text-right">
                <p class="font-mono text-lg text-success">{{ row.num_solved }} 题</p>
                <p class="text-xs text-muted-foreground">{{ row.total_time }} 罚时</p>
              </div>
            </div>
          </div>
        </div>
      </Transition>

      <!-- 页码圆点 -->
      <div class="mt-8 flex items-center gap-2">
        <button
          v-for="(_, i) in pages"
          :key="i"
          type="button"
          class="size-3 rounded-full transition-all"
          :class="cn(i === currentPage ? 'scale-125 bg-foreground' : 'bg-muted-foreground/30 hover:bg-muted-foreground/50')"
          :aria-label="`第 ${i + 1} 页`"
          @click.stop="currentPage = i"
        />
      </div>
      <p class="mt-4 text-xs text-muted-foreground">
        {{ currentPage + 1 }}/{{ pages.length }}
      </p>
    </div>
  </div>
</template>

<style scoped>
/* 200ms 淡入上滑（05 §11） */
.award-fade-enter-active,
.award-fade-leave-active {
  transition:
    opacity 0.2s ease,
    transform 0.2s ease;
}
.award-fade-enter-from {
  opacity: 0;
  transform: translateY(12px);
}
.award-fade-leave-to {
  opacity: 0;
  transform: translateY(-12px);
}
</style>
