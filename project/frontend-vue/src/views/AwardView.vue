<script setup lang="ts">
// 颁奖全屏 /award/:contestId（05 §11）：组 × 奖牌 × 轮次 幻灯片
// 点击/空格/Enter/→ 下一页、← 上一页；左上角返回 + Esc 退出；可选自动播放（每页 8s）
//
// 视觉：**刻意还原 Python 原版**，不消费 TIDE 设计令牌。
// 金/银/铜各有深色渐变底（from-yellow-950 / slate-800 / orange-950 → slate-900），
// 队名纯白、题目数字绿-400、队伍行白 5% 透明 —— 这套值是为**投影大屏**硬编码的：
// 亮色令牌（bg-background=oklch(0.977…)）在颁奖现场就是一块白板，奖牌区分度归零。
// 本页作为「展示屏」豁免令牌体系，色值照抄原版（见 docs/审查/2026-10-05-颁奖页-*.html 对比）。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowLeft, Play, Square } from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'

import { getScoreboard, getScoreboardCache } from '@/api/contests'
import { Button } from '@/components/ui/button'
import type { ScoreboardData, ScoreboardRow } from '@/types/contest'

interface AwardSlide {
  group: string
  medal: 'gold' | 'silver' | 'bronze'
  label: string
  emoji: string
  /** 原版的渐变底 class，逐字照抄 */
  bgClass: string
  /** 原版的奖名色 class，逐字照抄 */
  colorClass: string
  rows: ScoreboardRow[]
  round: number
  totalRounds: number
}

const MEDAL_DEFS: Array<{
  medal: 'gold' | 'silver' | 'bronze'
  label: string
  emoji: string
  colorClass: string
  bgClass: string
}> = [
  { medal: 'bronze', label: '铜奖', emoji: '🥉', colorClass: 'text-orange-300', bgClass: 'from-orange-950 to-slate-900' },
  { medal: 'silver', label: '银奖', emoji: '🥈', colorClass: 'text-gray-300', bgClass: 'from-slate-800 to-slate-900' },
  { medal: 'gold', label: '金奖', emoji: '🥇', colorClass: 'text-yellow-300', bgClass: 'from-yellow-950 to-slate-900' },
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

/**
 * 读缓存快照（last_good / draft 快照）。
 *
 * 颁奖是**赛后**动作，那时 OJ 往往已关闭、凭据也常被回收，但快照还在磁盘上
 * （<data>/<contestId>/resolver/）。没有这层兜底，OJ 一断颁奖页就整个空白。
 */
async function loadCached(): Promise<ScoreboardData | null> {
  try {
    const status = await getScoreboardCache(Number(contestId.value))
    if (status.current_default !== 'none' && status.scoreboard) return status.scoreboard
    return null
  } catch {
    return null
  }
}

/** 榜单里是否存在能拿到奖牌的队伍（有解题数，或后端已算好的 medal） */
function hasAwards(list: ScoreboardRow[]): boolean {
  return list.some((r) => (r.num_solved ?? 0) > 0 || r.medal != null)
}

async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await getScoreboard(Number(contestId.value))
    const live = data.rows ?? []
    rows.value = live
    // 「请求成功但一队没解题」也拿不到任何奖项（奖牌只发给 num_solved>0 的队伍），
    // 此时颁奖页会退化成"暂无获奖数据"——对刚比完、OJ 上却没有提交的情况就是死路。
    // 与其让操作者对着空页猜，不如在有快照时用快照颁奖。
    if (!hasAwards(live)) {
      const cached = await loadCached()
      if (cached?.rows?.length && hasAwards(cached.rows)) {
        rows.value = cached.rows
      }
    }
  } catch (err) {
    // 实时拉取失败（OJ 不可达 / 未关联 OJ 比赛 / 比赛未结束）→ 退到缓存快照，
    // 并把实时错误降级成一行提示，而不是让整页只剩一句红字。
    const cached = await loadCached()
    if (cached?.rows?.length) {
      rows.value = cached.rows
    } else {
      error.value = (err as Error).message
    }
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

function goBack() {
  // 回「颁奖」列表（/award），不是比赛详情。
  // 颁奖页的正常入口是 /award 选比赛，跳去一个操作者从没去过的比赛详情页
  // 等于凭空多一次导航。Esc 同理。
  void router.push('/award')
}

function handleKeydown(e: KeyboardEvent) {
  if (e.key === 'ArrowRight' || e.key === ' ' || e.key === 'Enter') {
    e.preventDefault()
    navigate(1)
  } else if (e.key === 'ArrowLeft') {
    e.preventDefault()
    navigate(-1)
  } else if (e.key === 'Escape') {
    goBack()
  }
}

onMounted(() => window.addEventListener('keydown', handleKeydown))
onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
  stopAutoplay()
})
</script>

<template>
  <!--
    根容器：原版是 h-screen w-screen bg-gradient-to-b ${bgColor}（渐变随奖牌变）。
    这里把渐变挂在根节点，加载/错误/空态都覆盖在深底上，不会闪白。
  -->
  <div
    class="h-screen w-screen bg-gradient-to-b"
    :class="page?.bgClass ?? 'from-slate-900 to-slate-900'"
  >
    <!-- 顶栏：返回 + 自动播放（原版无退出路径，设计文档 §11 补的；配色随深底改白） -->
    <div class="flex h-14 shrink-0 items-center justify-between border-b border-white/10 px-4">
      <Button
        variant="ghost"
        size="sm"
        class="gap-1.5 text-slate-400 hover:text-white hover:bg-white/10"
        @click="goBack"
      >
        <ArrowLeft class="size-4" />
        返回颁奖列表
      </Button>
      <div class="flex items-center gap-2 text-xs text-slate-400">
        <span>← → 翻页 · 空格/Enter 下一页 · Esc 退出</span>
        <Button
          variant="outline"
          size="sm"
          class="gap-1.5 border-white/20 bg-transparent text-slate-200 hover:bg-white/10 hover:text-white"
          :aria-label="autoplay ? '停止自动播放' : '自动播放（每页 8 秒）'"
          @click="autoplay = !autoplay"
        >
          <Square v-if="autoplay" class="size-3.5" />
          <Play v-else class="size-3.5" />
          {{ autoplay ? '停止自动播放' : '自动播放' }}
        </Button>
      </div>
    </div>

    <!-- 加载（原版：bg-slate-900 + 白字 20px） -->
    <div v-if="loading" class="flex flex-1 flex-col items-center justify-center">
      <p class="text-xl text-white">加载中...</p>
    </div>

    <!-- 错误（原版：bg-slate-900 + red-400 20px） -->
    <div v-else-if="error" class="flex flex-1 flex-col items-center justify-center gap-4">
      <p class="text-xl text-red-400">{{ error }}</p>
      <Button
        variant="outline"
        size="sm"
        class="border-white/20 bg-transparent text-slate-200 hover:bg-white/10 hover:text-white"
        @click="goBack"
      >
        返回颁奖列表
      </Button>
    </div>

    <!-- 空态（原版：bg-slate-900 + slate-400 20px） -->
    <div v-else-if="pages.length === 0" class="flex flex-1 flex-col items-center justify-center gap-4">
      <p class="text-xl text-slate-400">暂无获奖数据，请先配置奖牌并拉取榜单</p>
      <Button
        variant="outline"
        size="sm"
        class="border-white/20 bg-transparent text-slate-200 hover:bg-white/10 hover:text-white"
        @click="goBack"
      >
        返回颁奖列表
      </Button>
    </div>

    <!-- 幻灯片 -->
    <div
      v-else-if="page"
      class="flex min-h-0 flex-1 cursor-pointer select-none flex-col items-center justify-center"
      @click="navigate(1)"
    >
      <Transition name="award-fade" mode="out-in">
        <div :key="`${page.group}-${page.medal}-${page.round}`" class="flex w-full flex-col items-center">
          <!-- 奖项标题 -->
          <div class="mb-8 text-center">
            <span class="text-6xl">{{ page.emoji }}</span>
            <h1 class="mt-4 text-5xl font-bold" :class="page.colorClass">
              <span v-if="page.group" class="mr-3 text-3xl opacity-70">{{ page.group }}</span>
              {{ page.label }}
            </h1>
            <p v-if="page.totalRounds > 1" class="mt-2 text-2xl opacity-70" :class="page.colorClass">
              第 {{ page.round }}/{{ page.totalRounds }} 轮
            </p>
            <p class="mt-2 text-sm text-slate-500">{{ page.rows.length }} 支队伍</p>
          </div>

          <!-- 获奖队伍列表 -->
          <div class="w-full max-w-3xl space-y-3 px-8 md:px-8 max-h-[60vh] overflow-auto">
            <div
              v-for="row in page.rows"
              :key="row.team_id"
              class="flex items-center gap-4 rounded-lg border border-white/10 bg-white/5 px-6 py-3 backdrop-blur-sm"
            >
              <span class="w-10 text-right text-2xl font-bold text-slate-500">
                {{ row.rank }}
              </span>
              <div class="min-w-0 flex-1">
                <p class="truncate text-xl font-semibold text-white">{{ row.team_name }}</p>
                <p v-if="row.organization" class="truncate text-sm text-slate-400">{{ row.organization }}</p>
              </div>
              <div class="shrink-0 text-right">
                <p class="font-mono text-lg text-green-400">{{ row.num_solved }} 题</p>
                <p class="text-xs text-slate-500">{{ row.total_time }} 罚时</p>
              </div>
            </div>
          </div>
        </div>
      </Transition>

      <!-- 页码圆点（原版：激活 bg-white scale-125，其余 bg-slate-600） -->
      <div class="mt-8 flex items-center gap-2">
        <button
          v-for="(_, i) in pages"
          :key="i"
          type="button"
          class="size-3 rounded-full transition-all"
          :class="i === currentPage ? 'scale-125 bg-white' : 'bg-slate-600'"
          :aria-label="`第 ${i + 1} 页`"
          @click.stop="currentPage = i"
        />
      </div>
      <p class="mt-4 text-xs text-slate-600">
        ← → 翻页 | 点击下一页 | {{ currentPage + 1 }}/{{ pages.length }}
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
