<script setup lang="ts">
// 比赛详情 · 榜单 Tab（05 §8.6）：ScoreboardToolbar + 现场操控台 + 奖牌配置 + ScoreboardTable
// 数据来自 DOMjudge 成绩板（scoreboard/fetch 拉取 + EventFeed 渲染 + 草稿缓存）
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

import {
  exportScoreboard,
  fetchScoreboard,
  getResolverStatus,
  getScoreboard,
  getScoreboardCache,
  mockGenerate,
  restoreLastGood,
  startResolver,
  stopResolver,
  updateMedalConfig,
} from '@/api/contests'
import { getForm } from '@/api/registration'
import { EmptyState } from '@/components/common'
import type { Contest, MedalConfig, ScoreboardCacheResponse, ScoreboardData, ScoreboardSource } from '@/types/contest'

import MedalConfigPanel from './MedalConfigPanel.vue'
import LiveControlPanel from './LiveControlPanel.vue'
import RollcallSnapshotPanel from './RollcallSnapshotPanel.vue'
import ScoreboardTable from './ScoreboardTable.vue'
import ScoreboardToolbar from './ScoreboardToolbar.vue'

const props = defineProps<{
  contestId: number
  contest: Contest
}>()

const scoreboard = ref<ScoreboardData | null>(null)
const scoreboardSource = ref<ScoreboardSource>('none')
const cacheStatus = ref<ScoreboardCacheResponse | null>(null)
const isFetching = ref(false)
const pendingFetchError = ref('')
const isExporting = ref(false)
const isRestoring = ref(false)
const mockMode = ref(false)
const medalConfig = ref<MedalConfig>(
  props.contest.medal_config ?? { mode: 'percent', gold: 10, silver: 20, bronze: 30 },
)
const savingMedal = ref(false)

const resolverRunning = ref(false)
const resolverStarting = ref(false)
const resolverPhase = ref('')

let resolverPollTimer: ReturnType<typeof setInterval> | undefined

const isArchived = computed(() => props.contest.status === 'archived')
const formSourceGroups = ref<string[]>([])
const formStarredGroups = ref<string[]>([])

const medalStats = computed(() =>
  scoreboard.value
    ? {
        gold: (scoreboard.value.rows ?? []).filter((r) => r.medal === 'gold').length,
        silver: (scoreboard.value.rows ?? []).filter((r) => r.medal === 'silver').length,
        bronze: (scoreboard.value.rows ?? []).filter((r) => r.medal === 'bronze').length,
      }
    : null,
)

const contestGroups = computed(() => {
  const set = new Set<string>()
  for (const g of props.contest.group_mappings ?? []) {
    if (g.group_name) set.add(g.group_name)
  }
  for (const g of formSourceGroups.value) {
    if (g) set.add(g)
  }
  return [...set]
})

async function refreshCacheStatus() {
  try {
    cacheStatus.value = await getScoreboardCache(props.contestId)
  } catch {
    cacheStatus.value = null
  }
}

onMounted(async () => {
  void getForm(props.contest.form_id)
    .then((form) => {
      const vals = Object.values(form.source_groups ?? {}).filter(Boolean)
      formSourceGroups.value = [...new Set(vals)]
      formStarredGroups.value = form.starred_groups ?? []
    })
    .catch(() => {})

  if (isArchived.value) {
    isFetching.value = true
    try {
      const archivedSb = await getScoreboard(props.contestId)
      scoreboard.value = archivedSb
      scoreboardSource.value = 'archived'
      if (archivedSb.medal_config) {
        medalConfig.value = archivedSb.medal_config
      }
    } catch {
      /* 归档无终榜数据时保持空态 */
    } finally {
      isFetching.value = false
    }
    return
  }

  void getResolverStatus(props.contestId)
    .then((s) => (resolverRunning.value = s.running))
    .catch(() => {})
  try {
    const status = await getScoreboardCache(props.contestId)
    cacheStatus.value = status
    if (status.current_default !== 'none' && status.scoreboard) {
      scoreboard.value = status.scoreboard
      scoreboardSource.value = status.current_default
    }
  } catch {
    /* 无缓存或读取失败保持空态 */
  }
})

onBeforeUnmount(() => {
  if (resolverPollTimer) clearInterval(resolverPollTimer)
})

async function handleFetch(allowPending = false) {
  isFetching.value = true
  try {
    if (mockMode.value) {
      const data = await mockGenerate(props.contestId)
      scoreboard.value = data
      scoreboardSource.value = 'mock'
      pendingFetchError.value = ''
      toast.success(`Mock 数据已生成，共 ${data.rows.length} 支队伍`)
    } else {
      const data = await fetchScoreboard(props.contestId, allowPending)
      scoreboard.value = data.scoreboard
      scoreboardSource.value = 'draft'
      pendingFetchError.value = ''
      await refreshCacheStatus()
      data.warnings?.forEach((w) => toast.warning(w))
      toast.success(`已拉取榜单，共 ${data.scoreboard.rows.length} 支队伍`)
    }
  } catch (err) {
    const msg = (err as Error).message
    if (!allowPending && (msg.includes('尚未判题') || msg.includes('未判题'))) {
      pendingFetchError.value = msg
    }
    toast.error(`拉取失败：${msg}`)
  } finally {
    isFetching.value = false
  }
}

async function handleSaveMedal() {
  savingMedal.value = true
  try {
    await updateMedalConfig(props.contestId, medalConfig.value)
    toast.success('奖牌配置已保存')
    if (scoreboard.value) await handleFetch()
  } catch (err) {
    toast.error(`保存失败：${(err as Error).message}`)
  } finally {
    savingMedal.value = false
  }
}

async function handleExport() {
  isExporting.value = true
  try {
    await exportScoreboard(props.contestId, props.contest.name, medalConfig.value)
    toast.success('榜单导出成功')
  } catch (err) {
    toast.error(`导出失败：${(err as Error).message}`)
  } finally {
    isExporting.value = false
  }
}

async function handleRestoreLastGood() {
  isRestoring.value = true
  try {
    const restored = await restoreLastGood(props.contestId)
    scoreboard.value = restored.scoreboard
    scoreboardSource.value = 'last_good'
    await refreshCacheStatus()
    toast.success(`已恢复上次成功榜单，共 ${restored.scoreboard.rows.length} 支队伍`)
  } catch (err) {
    toast.error(`恢复失败：${(err as Error).message}`)
  } finally {
    isRestoring.value = false
  }
}

async function handleStartResolver() {
  resolverStarting.value = true
  resolverPhase.value = '正在生成数据...'
  try {
    if (mockMode.value && !scoreboard.value) {
      resolverPhase.value = '正在生成 Mock 数据...'
      const data = await mockGenerate(props.contestId)
      scoreboard.value = data
      scoreboardSource.value = 'mock'
    }
    const resolverSource: Exclude<ScoreboardSource, 'none'> | 'live' =
      mockMode.value || scoreboardSource.value === 'mock'
        ? 'mock'
        : scoreboardSource.value === 'none' && cacheStatus.value?.has_last_good
          ? 'last_good'
          : scoreboardSource.value === 'none'
            ? 'live'
            : scoreboardSource.value

    resolverPhase.value = '正在启动窗口...'
    const result = await startResolver(props.contestId, {
      single_step: true,
      test: false,
      skip_feed: mockMode.value || resolverSource === 'mock',
      source: resolverSource,
    })
    resolverRunning.value = true
    result.warnings?.forEach((w) => toast.warning(w))
    toast.success('ICPC Resolver 已启动')

    resolverPollTimer = setInterval(async () => {
      try {
        const s = await getResolverStatus(props.contestId)
        if (!s.running) {
          resolverRunning.value = false
          resolverPhase.value = ''
          if (resolverPollTimer) clearInterval(resolverPollTimer)
          return
        }
        if (s.ready) {
          resolverPhase.value = ''
          if (resolverPollTimer) clearInterval(resolverPollTimer)
        }
      } catch {
        if (resolverPollTimer) clearInterval(resolverPollTimer)
      }
    }, 1000)
  } catch (err) {
    resolverPhase.value = ''
    toast.error(`启动失败：${(err as Error).message}`)
  } finally {
    resolverStarting.value = false
  }
}

async function handleStopResolver() {
  try {
    await stopResolver(props.contestId)
    resolverRunning.value = false
    resolverPhase.value = ''
    toast.success('Resolver 已停止')
  } catch (err) {
    toast.error(`停止失败：${(err as Error).message}`)
  }
}
</script>

<template>
  <div v-if="!isArchived && (!contest.oj_config_id || !contest.oj_contest_id)" class="rounded-lg border border-dashed p-8 text-center text-sm text-muted-foreground">
    此比赛未关联 OJ，无法拉取榜单。请先在概览中配置 OJ 信息并同步 DOMjudge 比赛 ID。
  </div>

  <div v-else class="space-y-4 pb-4">
    <ScoreboardToolbar
      :is-fetching="isFetching"
      :is-exporting="isExporting"
      :has-scoreboard="!!scoreboard"
      :mock-mode="mockMode"
      :scoreboard-source="scoreboardSource"
      :has-last-good="cacheStatus?.has_last_good ?? false"
      :is-restoring="isRestoring"
      :archived="isArchived"
      @fetch="() => handleFetch(false)"
      @export="handleExport"
      @toggle-mock="(v: boolean) => (mockMode = v)"
      @restore-last-good="handleRestoreLastGood"
    />
    <div
      v-if="pendingFetchError && !isArchived && !mockMode"
      class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-amber-500/50 bg-amber-500/10 px-4 py-2.5 text-xs text-amber-700 dark:text-amber-300"
    >
      <span>{{ pendingFetchError }}</span>
      <button
        type="button"
        class="shrink-0 rounded-md border border-amber-500/60 bg-background px-2.5 py-1 text-xs font-medium text-foreground transition-colors hover:bg-muted disabled:opacity-50"
        :disabled="isFetching"
        @click="handleFetch(true)"
      >
        忽略未判提交应急拉取
      </button>
    </div>
    <LiveControlPanel
      :contest-id="contestId"
      :resolver-running="resolverRunning"
      :resolver-starting="resolverStarting"
      :resolver-phase="resolverPhase"
      :archived="isArchived"
      @start-resolver="handleStartResolver"
      @stop-resolver="handleStopResolver"
    />
    <RollcallSnapshotPanel :contest="contest" />
    <MedalConfigPanel
      :medal-config="medalConfig"
      :is-saving="savingMedal"
      :medal-stats="medalStats"
      :contest-groups="contestGroups.length > 0 ? contestGroups : undefined"
      :starred-groups="formStarredGroups"
      :readonly="isArchived"
      @change="(c: MedalConfig) => (medalConfig = c)"
      @save="handleSaveMedal"
    />
    <ScoreboardTable v-if="scoreboard" :scoreboard="scoreboard" />
    <EmptyState
      v-else-if="!isFetching"
      :title="isArchived ? '该归档比赛无终榜数据' : mockMode ? '尚未生成 Mock 数据' : '尚未拉取榜单'"
      :description="isArchived ? '归档时未包含 OJ 赛果终榜' : mockMode ? '点击「生成 Mock 数据」随机生成模拟提交数据' : '点击「拉取榜单」从已关联 OJ 获取最新排名数据'"
    />
  </div>
</template>
