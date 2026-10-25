<script setup lang="ts">
/**
 * 滚榜播放台（全屏独立页）。
 *
 * 由设置页的「开始滚榜」新标签页打开。投屏画面上**没有**任何控制条 ——
 * 所有设置和操作都在设置页做，这里只负责渲染和执行来自设置页的命令。
 *
 * 数据来源（URL query 的 slot 参数）：
 *   slot=1..4  → 读该槽位的快照（不连 OJ，现场断网也能滚）
 *   slot=live  → 调 preview 实时拉一次
 *   都没有      → 回落到内置演示数据（开发用）
 *
 * 加载失败必须**一眼看出来**：投屏现场白屏会让人以为滚榜卡住了。
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'

import ResolverBoard from '@/components/rollcall/ResolverBoard.vue'
import type { ResolverCommand } from '@/components/rollcall/ResolverBoard.vue'
import {
  attachRollcallListener, detachRollcallListener, reportRollcallState,
} from '@/composables/useRollcallChannel'
import type { RollcallState } from '@/composables/useRollcallChannel'
import { previewRollcall, readRollcallSlot } from '@/api/rollcall'
import { loadSetup } from '@/composables/rollcallSetupPersist'
import { DEMO_ROLLCALL_DATA } from '@/data/demoRollcallData'
import type { ResolverContestData } from '@/types/rollcall'
import { buildRollcallPlan } from '@/components/rollcall/rollcallPlanner'

const route = useRoute()
const q = route.query

const data = ref<ResolverContestData>(DEMO_ROLLCALL_DATA)
const loadError = ref('')
const loading = ref(true)
const sourceLabel = ref('演示数据')

/** 命令计数器：每次 +1，ResolverBoard 用它判断「是新命令」 */
const seq = ref(0)
const command = ref<ResolverCommand | undefined>()

const giveAwards = ref(q.awards !== 'false')

/* 播放台是**另一个标签页**：直接刷新它（F5 / 投影重连）时，URL 里只有
   awards，没有图例/what-if/速度。所以这里从设置页持久化的那份里恢复。
   用 applySettings 显式下发而不是 toggle —— toggle 是翻转语义，刷新一次
   翻一次，刷新两次就翻回去了（而用户并没有动那个开关）。 */
const persisted = loadSetup()
const wantShowInfo = persisted.showInfo ?? true
const wantShowLegend = persisted.showLegend ?? true
const wantSpeed = persisted.speed ?? 1

/* 播放台永远以榜单开场。封面视图只能从内核内部进入（`?view=splash` 曾是
   外部入口，而它指向的精简 splash body 缺 spHost/spTech，会让内核中途抛错
   变死屏）。要插封面就绪到比赛之间用 Space 一步步揭晓，或用 Award 按钮。 */
const initialView = 'board' as const

const board = ref<InstanceType<typeof ResolverBoard> | null>(null)

/**
 * 内核挂载后把恢复出来的设置一次性套上去。
 *
 * 不能只依赖设置页下发：播放台可能是**先开着、设置页后关掉**（或反过来），
 * 中途没有任何设置页推送时，内核就一直停在 showLegend=true、speed=1 的
 * 初始值上，与设置页显示的不一致。
 */
let appliedOnce = false
function applyPersisted() {
  if (appliedOnce || !board.value) return
  appliedOnce = true
  board.value.applySettings?.({
    showInfo: wantShowInfo,
    showLegend: wantShowLegend,
    speed: wantSpeed,
  })
}

// board 是 template ref：数据加载完才挂载，所以要 watch 而不是直接调
watch(board, applyPersisted)

function push(name: ResolverCommand['name'], payload?: string) {
  seq.value += 1
  command.value = { name, seq: seq.value, payload } as ResolverCommand
}

function readState(): RollcallState {
  return board.value?.getState() ?? { step: 0, total: 0, view: 'board', auto: false, speed: 1 }
}

/** 设置页发来的开关类命令要同步本地 ref，否则重挂时会被旧值覆盖 */
function onCommand(name: ResolverCommand['name'], payload?: string) {
  if (name === 'setGiveAwards') giveAwards.value = payload !== 'false'
  push(name, payload)
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const rawSlot = typeof q.slot === 'string' ? q.slot : ''
    const contestId = Number(q.contest) || 0

    if (rawSlot && /^[1-4]$/.test(rawSlot)) {
      const r = await readRollcallSlot(Number(rawSlot))
      data.value = r.data
      sourceLabel.value = `槽位 ${rawSlot}${r.slot.contest_name ? ` · ${r.slot.contest_name}` : ''}`
    } else if (rawSlot === 'live' && contestId) {
      const r = await previewRollcall(contestId)
      data.value = r.data
      sourceLabel.value = `实时 · ${r.contest_name}`
      if (r.warnings.length) console.warn('[rollcall] 后端告警:', r.warnings)
    } else {
      sourceLabel.value = '演示数据（未指定 slot）'
    }
    // Validate before mounting so malformed/old snapshots show an actionable load error.
    const checked = buildRollcallPlan(data.value)
    if (checked.model.warnings.length) console.warn('[rollcall]', checked.model.warnings)
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : String(e)
  } finally {
    loading.value = false
  }
}

let hb: ReturnType<typeof setInterval> | null = null

onMounted(async () => {
  await load()
  // 调试/验证入口：控制台可查名次表与动画状态
  const w = window as unknown as Record<string, unknown>
  w.__dbg = () => board.value?.getDebug()
  w.__plan = () => board.value?.getPlan()

  attachRollcallListener({ onCommand, getState: readState })
  // 自动播放时 step 会自己走，需要持续回报给设置页
  hb = setInterval(() => reportRollcallState(readState()), 1000)
})

onBeforeUnmount(() => {
  detachRollcallListener()
  if (hb) clearInterval(hb)
})
</script>

<template>
  <div class="fixed inset-0 bg-black">
    <ResolverBoard
      v-if="!loading && !loadError"
      ref="board"
      :data="data"
      :show-hud="false"
      :initial-view="initialView"
      :give-awards="giveAwards"
      :source-label="sourceLabel"
      :command="command"
      :on-state="reportRollcallState"
    />

    <div
      v-else
      class="flex h-full flex-col items-center justify-center gap-3 px-8 text-white/70"
    >
      <p v-if="loading" class="text-lg">正在加载滚榜数据…</p>
      <template v-else>
        <p class="text-lg text-amber-400">滚榜数据加载失败</p>
        <p class="max-w-2xl text-center text-sm text-white/50">{{ loadError }}</p>
        <p class="text-center text-xs text-white/30">
          请回到设置页检查比赛与数据源，或改用一个已存入的缓存槽位。
        </p>
      </template>
    </div>
  </div>
</template>
