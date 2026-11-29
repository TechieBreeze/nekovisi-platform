<script setup lang="ts">
/**
 * RollBoard 滚榜控制台（/rollcall）。
 *
 * - 选择 4 个离线快照槽位之一，点「开始滚榜」在新标签页打开 RollBoard 大屏（/rc-play）
 * - 通过 BroadcastChannel 实时遥控播放台（步进、自动播放、速度档位、跳到揭晓/荣誉/终榜、纯净模式、揭晓粒度、荣誉播报）
 * - 支持在控制台窗口聚焦时直接按键操作播放台
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

import {
  isPlaybackLive, playback, rollcallChannelAvailable, sendRollcallCommand,
} from '@/composables/useRollcallChannel'
import { usePersistentSetup, VALID_SPEED_MS } from '@/composables/rollcallSetupPersist'
import type { RollboardCommandName, RollboardFocusStyle, RollboardStepMode } from '@/types/rollcall'
import { listRollcallSlots, type RollcallSlotMeta } from '@/api/rollcall'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'

const slots = ref<RollcallSlotMeta[]>([])
const dataSource = ref<'1' | '2' | '3' | '4'>('1')
const contestId = ref<number | null>(null)
const dataError = ref('')

async function loadSlots() {
  try {
    slots.value = await listRollcallSlots()
  } catch (e) {
    dataError.value = e instanceof Error ? e.message : String(e)
  }
}

const sourceHasFreeze = computed<boolean | null>(() => {
  const s = slots.value[Number(dataSource.value) - 1]
  if (!s?.occupied) return null
  return s.freeze_enabled
})

interface SourceCard {
  key: string
  slot: number
  title: string
  subtitle: string
  meta: RollcallSlotMeta
  disabled: boolean
  badge: string | null
  stats: { label: string; value: string }[]
  note: string | null
}

function relativeTime(iso: string | null): string {
  if (!iso) return ''
  const then = new Date(iso).getTime()
  if (Number.isNaN(then)) return ''
  const mins = Math.floor((Date.now() - then) / 60000)
  if (mins < 1) return '刚刚'
  if (mins < 60) return `${mins} 分钟前`
  const hours = Math.floor(mins / 60)
  if (hours < 24) return `${hours} 小时前`
  const days = Math.floor(hours / 24)
  return days < 30 ? `${days} 天前` : new Date(iso).toLocaleDateString('zh-CN')
}

const occupiedCount = computed(() => slots.value.filter((s) => s.occupied).length)

const sourceCards = computed<SourceCard[]>(() =>
  slots.value.map((s) => {
    const occupied = !!s.occupied
    return {
      key: String(s.slot),
      slot: s.slot,
      title: `槽位 ${s.slot}`,
      subtitle: occupied ? (s.contest_name ?? '（无标题）') : '空槽位',
      meta: s,
      disabled: !occupied,
      badge: occupied && s.freeze_enabled ? '有封榜' : null,
      stats: occupied
        ? [
            { label: '队伍', value: String(s.team_count) },
            { label: '题目', value: String(s.problem_count) },
            { label: '待揭晓提交', value: String(s.pending_count) },
          ]
        : [],
      note: occupied
        ? (s.saved_at ? `存入于 ${relativeTime(s.saved_at)}` : null)
        : '在比赛详情 → 榜单 存入',
    }
  }),
)

function pickSource(key: string) {
  const s = slots.value[Number(key) - 1]
  if (!s?.occupied) return
  dataSource.value = key as typeof dataSource.value
}

onMounted(() => { void loadSlots() })

const settings = ref({
  giveAwards: true,
  stepMode: 'problem' as RollboardStepMode,
  includeStarred: false,
  pure: true,
  speedMs: 1000,
  animation: true,
  sound: true,
  focusStyle: 'invert' as RollboardFocusStyle,
})

usePersistentSetup(
  () => ({
    dataSource: dataSource.value,
    contestId: contestId.value,
    ...settings.value,
  }),
  (s) => {
    dataSource.value = s.dataSource as typeof dataSource.value
    contestId.value = s.contestId
    settings.value.giveAwards = s.giveAwards
    settings.value.stepMode = s.stepMode
    settings.value.includeStarred = s.includeStarred
    settings.value.pure = s.pure
    settings.value.speedMs = s.speedMs
    settings.value.animation = s.animation
    settings.value.sound = s.sound
    settings.value.focusStyle = s.focusStyle
  },
)

const SPEED_OPTIONS = [
  { ms: 2000, label: '0.5×' },
  { ms: 1000, label: '1×' },
  { ms: 500, label: '2×' },
  { ms: 250, label: '4×' },
  { ms: 120, label: '8×' },
  { ms: 60, label: '极速' },
]

const speedLabel = computed(() => SPEED_OPTIONS.find((o) => o.ms === settings.value.speedMs)?.label ?? '1×')

const step = ref(0)
const total = ref(0)
const auto = ref(false)

function send(name: RollboardCommandName, payload?: string) {
  sendRollcallCommand(name, payload)
}

const live = computed(() => isPlaybackLive())
const pb = computed(() => playback.value)

const canStart = computed(() => {
  const s = slots.value[Number(dataSource.value) - 1]
  return !!s?.occupied
})

watch([dataSource, slots], ([ds, list]) => {
  const s = list[Number(ds) - 1]
  if (s?.occupied && s.contest_id != null) {
    contestId.value = s.contest_id
  }
}, { immediate: true })

function openPlayer() {
  if (!canStart.value) {
    dataError.value = `槽位 ${dataSource.value} 是空的，请换一个槽位`
    return
  }
  dataError.value = ''
  const effContest = contestId.value ?? slots.value[Number(dataSource.value) - 1]?.contest_id ?? null
  const q = new URLSearchParams({
    contest: effContest != null ? String(effContest) : '',
    slot: dataSource.value,
    awards: String(settings.value.giveAwards),
    pure: settings.value.pure ? '1' : '0',
    stepMode: settings.value.stepMode,
    starred: String(settings.value.includeStarred),
    speedMs: String(settings.value.speedMs),
  })
  window.open(`/rc-play?${q}`, 'nekovisi-rollcall', 'noopener,width=1920,height=1080')
}

function setSpeedMs(ms: number) {
  if (!(VALID_SPEED_MS as readonly number[]).includes(ms)) return
  settings.value.speedMs = ms
  send('setSpeed', String(ms))
}

function stepSpeed(dir: 1 | -1) {
  const idx = VALID_SPEED_MS.indexOf(settings.value.speedMs as (typeof VALID_SPEED_MS)[number])
  const nextIdx = Math.min(VALID_SPEED_MS.length - 1, Math.max(0, (idx < 0 ? 1 : idx) + dir))
  setSpeedMs(VALID_SPEED_MS[nextIdx])
}

function onKey(e: KeyboardEvent) {
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT')) return
  const k = e.key
  if (k === ' ') { e.preventDefault(); auto.value = !auto.value; send('toggleAuto') }
  else if (k === 'ArrowRight' || k === 'PageDown') { e.preventDefault(); send('advance') }
  else if (k === 'ArrowLeft' || k === 'PageUp' || k === 'b' || k === 'B') { e.preventDefault(); send('reverse') }
  else if (k === 'r' || k === 'R' || k === '0') send('begin')
  else if (k === 'e' || k === 'E') send('jumpEnd')
  else if (k === 'p' || k === 'P') { settings.value.pure = !settings.value.pure; send('setPure', String(settings.value.pure)) }
  else if (k === '+' || k === '=' || k === '.') stepSpeed(1)
  else if (k === '-' || k === '_' || k === ',') stepSpeed(-1)
  else if (k === ']') send('jumpRevealNext')
  else if (k === '[') send('jumpRevealPrev')
  else if (k === 'c' || k === 'C') send('jumpCeremonyNext')
}

onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))

watch(pb, (s) => {
  if (!s) return
  step.value = s.step
  total.value = s.total
  auto.value = s.auto
  if ((VALID_SPEED_MS as readonly number[]).includes(s.speedMs)) {
    settings.value.speedMs = s.speedMs
  }
  settings.value.pure = s.pure
  settings.value.giveAwards = s.giveAwards
  settings.value.stepMode = s.stepMode
  settings.value.includeStarred = s.includeStarred
})
</script>

<template>
  <div class="space-y-5 p-1">
    <header class="flex items-start justify-between gap-4">
      <div>
        <h1 class="text-lg font-semibold">滚榜控制台（RollBoard）</h1>
        <p class="mt-1 text-sm text-muted-foreground">
          选择比赛快照后点「开始滚榜」在新标签页打开大屏。本页遥控与设置改动会即时同步至播放台。
        </p>
      </div>
      <div class="flex shrink-0 items-center gap-2">
        <span
          class="inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-medium"
          :class="live ? 'bg-emerald-500/15 text-emerald-600 dark:text-emerald-400'
                        : 'bg-muted text-muted-foreground'"
        >
          <span class="size-1.5 rounded-full" :class="live ? 'bg-emerald-500' : 'bg-muted-foreground/50'" />
          {{ live ? '播放台已连接' : '播放台未打开' }}
        </span>
        <Button
          :disabled="!canStart"
          :title="canStart ? '' : '所选槽位是空的，请先在比赛详情的榜单页存入快照'"
          @click="openPlayer"
        >
          开始滚榜
        </Button>
      </div>
    </header>

    <p
      v-if="!rollcallChannelAvailable"
      class="rounded-md border border-amber-500/40 bg-amber-500/10 px-3 py-2 text-xs"
    >
      当前浏览器不支持 BroadcastChannel，设置改动无法自动同步到播放台，请直接在播放台操作。
    </p>

    <!-- 滚榜数据源 -->
    <section class="rounded-lg border p-4">
      <h2 class="mb-1 text-sm font-semibold">播放哪份数据</h2>
      <p class="mb-3 text-xs text-muted-foreground">
        点卡片选中快照槽位。拉取与存入快照在
        <RouterLink to="/contests" class="underline underline-offset-2 hover:text-foreground">
          比赛管理
        </RouterLink>
        → 比赛详情 → 榜单（支持已归档比赛离线回放）。
      </p>

      <div
        role="radiogroup"
        aria-label="滚榜数据源"
        class="grid auto-rows-fr grid-cols-2 gap-2.5 lg:grid-cols-4"
      >
        <button
          v-for="c in sourceCards"
          :key="c.key"
          type="button"
          role="radio"
          :aria-checked="dataSource === c.key"
          :aria-disabled="c.disabled || undefined"
          :disabled="c.disabled"
          class="flex flex-col items-start gap-1.5 rounded-lg border p-3 text-left transition-[transform,box-shadow,border-color] duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          :class="[
            c.disabled
              ? 'cursor-not-allowed border-dashed opacity-55'
              : 'cursor-pointer hover:-translate-y-px hover:shadow-md',
            dataSource === c.key
              ? 'border-primary bg-primary-muted shadow-sm'
              : 'border-border bg-card hover:border-primary/50',
          ]"
          @click="pickSource(c.key)"
        >
          <span class="flex w-full items-center gap-1.5">
            <span
              v-if="dataSource === c.key"
              class="inline-flex items-center gap-1 text-[10px] font-medium text-primary"
            >
              <span aria-hidden="true">●</span>使用中
            </span>
            <span class="text-sm font-semibold">{{ c.title }}</span>
            <span
              v-if="c.badge"
              class="ml-auto rounded-full bg-success-muted px-1.5 py-0.5 text-[10px] font-medium text-success"
            >
              {{ c.badge }}
            </span>
          </span>

          <span
            class="line-clamp-2 w-full text-xs text-foreground/80"
            :class="{ 'italic text-muted-foreground': c.disabled }"
          >{{ c.subtitle }}</span>

          <span v-if="c.stats.length" class="mt-auto flex flex-wrap gap-x-3 gap-y-1 pt-1">
            <span
              v-for="s in c.stats"
              :key="s.label"
              class="flex items-baseline gap-1 text-xs"
            >
              <b class="font-mono text-sm text-foreground">{{ s.value }}</b>
              <span class="text-muted-foreground">{{ s.label }}</span>
            </span>
          </span>
          <span v-else class="mt-auto" />

          <span v-if="c.note" class="text-[11px] leading-tight text-muted-foreground">{{ c.note }}</span>
          <span v-else class="text-[11px] leading-tight" aria-hidden="true">&nbsp;</span>
        </button>
      </div>

      <p
        v-if="sourceHasFreeze === false"
        class="mt-2.5 text-xs text-amber-600 dark:text-amber-400"
      >
        选中的这份数据没设封榜时长，滚榜只能扫榜、不会有揭晓步骤。
      </p>
      <p v-if="dataError" class="mt-2 text-xs text-amber-600 dark:text-amber-400">
        {{ dataError }}
      </p>
      <p v-if="occupiedCount === 0" class="mt-2 text-xs text-muted-foreground">
        四个槽位都是空的。请先在比赛详情 → 榜单页存入一份快照。
      </p>
    </section>

    <!-- 实时遥控 & RollBoard 播放设置 -->
    <section class="rounded-lg border p-4 space-y-4">
      <div class="flex items-center justify-between">
        <h2 class="text-sm font-semibold">远程播放控制</h2>
        <span class="font-mono text-xs text-muted-foreground">
          第 {{ step }} / {{ total }} 步
          <span v-if="pb?.counts?.reveals"> · {{ pb.counts.reveals }} 揭晓 / {{ pb.counts.ceremonies }} 荣誉</span>
        </span>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <Button variant="outline" size="sm" @click="send('begin')">↺ 回到封榜</Button>
        <Button variant="outline" size="sm" @click="send('reverse')">◀ 上一步</Button>
        <Button variant="outline" size="sm" @click="send('advance')">下一步 ▶</Button>
        <Button
          :variant="auto ? 'default' : 'outline'"
          size="sm"
          @click="auto = !auto; send('toggleAuto')"
        >
          {{ auto ? '❚❚ 暂停自动' : '▶ 自动滚榜' }}
        </Button>
        <Button variant="outline" size="sm" @click="send('jumpRevealNext')">⏭ 下一个揭晓</Button>
        <Button variant="outline" size="sm" @click="send('jumpCeremonyNext')">★ 下一个荣誉</Button>
        <Button variant="outline" size="sm" @click="send('jumpEnd')">⏭ 终榜</Button>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <span class="text-xs text-muted-foreground">播放速度：</span>
        <Button
          v-for="opt in SPEED_OPTIONS"
          :key="opt.ms"
          :variant="settings.speedMs === opt.ms ? 'default' : 'outline'"
          size="sm"
          class="h-7 px-2.5 text-xs"
          @click="setSpeedMs(opt.ms)"
        >
          {{ opt.label }}
        </Button>
        <span class="ml-2 font-mono text-xs text-muted-foreground">当前 {{ speedLabel }}</span>
      </div>

      <div class="grid gap-3 pt-1 sm:grid-cols-2 lg:grid-cols-3">
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.pure"
            @update:model-value="(v: any) => { settings.pure = !!v; send('setPure', String(settings.pure)) }"
          />
          纯净大屏模式（仅榜单）
        </label>
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.giveAwards"
            @update:model-value="(v: any) => { settings.giveAwards = !!v; send('setGiveAwards', String(settings.giveAwards)) }"
          />
          插入一血与获奖播报
        </label>
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.includeStarred"
            @update:model-value="(v: any) => { settings.includeStarred = !!v; send('setIncludeStarred', String(settings.includeStarred)) }"
          />
          打星队计入正式排名
        </label>
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.animation"
            @update:model-value="(v: any) => { settings.animation = !!v; send('setAnimation', String(settings.animation)) }"
          />
          平滑上移与焦点滑行动效
        </label>
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.sound"
            @update:model-value="(v: any) => { settings.sound = !!v; send('setSound', String(settings.sound)) }"
          />
          揭晓与颁奖音效
        </label>
        <label class="flex items-center gap-2 text-sm">
          <span class="text-muted-foreground">揭晓粒度</span>
          <select
            :value="settings.stepMode"
            class="h-8 rounded-md border bg-background px-2 text-xs"
            @change="(e) => {
              const v = (e.target as HTMLSelectElement).value as RollboardStepMode
              settings.stepMode = v
              send('setStepMode', v)
            }"
          >
            <option value="problem">一队一题（ICPC 标准）</option>
            <option value="submission">逐条提交</option>
          </select>
        </label>
      </div>

      <div class="flex flex-wrap items-center gap-2 pt-1">
        <Button variant="ghost" size="sm" @click="send('closeSplash', 'true')">关闭序幕并开始巡礼</Button>
        <Button variant="ghost" size="sm" @click="send('skipPan', 'true')">跳过开场巡礼</Button>
        <Button variant="ghost" size="sm" @click="send('toggleTheme')">切换深色 / 浅色主题</Button>
      </div>
    </section>

    <!-- 快捷键 -->
    <section class="rounded-lg border p-4">
      <h2 class="mb-2 text-sm font-semibold">快捷键（控制台与播放台均可用）</h2>
      <dl class="grid grid-cols-2 gap-x-6 gap-y-1.5 text-sm sm:grid-cols-4">
        <div class="flex justify-between gap-2"><dt><kbd>空格</kbd></dt><dd class="text-muted-foreground">播放 / 暂停</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>→</kbd> / <kbd>←</kbd></dt><dd class="text-muted-foreground">单步前进 / 回退</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>R</kbd> / <kbd>0</kbd></dt><dd class="text-muted-foreground">回到封榜</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>E</kbd></dt><dd class="text-muted-foreground">跳到终榜</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>.</kbd> / <kbd>,</kbd></dt><dd class="text-muted-foreground">加速 / 减速</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>]</kbd> / <kbd>[</kbd></dt><dd class="text-muted-foreground">下 / 上一揭晓</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>C</kbd></dt><dd class="text-muted-foreground">下一荣誉时刻</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>P</kbd></dt><dd class="text-muted-foreground">纯净模式</dd></div>
      </dl>
    </section>
  </div>
</template>
