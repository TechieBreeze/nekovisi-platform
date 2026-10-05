<script setup lang="ts">
/**
 * 滚榜设置页。
 *
 * 职责边界（用户明确要求）：
 *   · 所有设置都在**这里**做 —— 内置 HUD（Begin/Reverse/Advance/Splash/Award/
 *     Auto/What-if/Legend/Speed）不再出现在投屏画面上
 *   · 点「开始滚榜」**新开标签页**播放
 *   · 本页的改动通过 BroadcastChannel **立刻**同步到播放台
 *   · 键盘操作在这里同样有效（设置页窗口聚焦时），不用切到播放台
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'

import {
  isPlaybackLive, playback, rollcallChannelAvailable, sendRollcallCommand,
} from '@/composables/useRollcallChannel'
import type { ResolverCommandName } from '@/components/rollcall/ResolverBoard.vue'
import {
  listRollcallSlots, snapshotRollcall, type RollcallSlotMeta,
} from '@/api/rollcall'
import { listContests } from '@/api/contests'
import type { ContestListItem } from '@/types/contest'
import { Button } from '@/components/ui/button'
import { Select } from '@/components/ui/select'
import { Checkbox } from '@/components/ui/checkbox'

const router = useRouter()

/* ── 数据源 ── */
const slots = ref<RollcallSlotMeta[]>([])
const contests = ref<ContestListItem[]>([])
const dataSource = ref<'live' | '1' | '2' | '3' | '4'>('1')
const contestId = ref<number | null>(null)
const saving = ref(false)
const dataError = ref('')
const dataNotice = ref('')
/** 等待二次确认的槽位：非 null 时，下一次点「存入槽位 N」就是覆盖 */
const overwritePending = ref<number | null>(null)

async function loadSlots() {
  try {
    slots.value = await listRollcallSlots()
  } catch (e) {
    dataError.value = e instanceof Error ? e.message : String(e)
  }
}

/**
 * 比赛按「能否拉滚榜数据」分组。
 *
 * 分组依据是 ContestPushService.cleanupContestEntities 的注释：
 * 归档会按 user → team → group → organization → contest 的顺序**删掉
 * DOMjudge 上的全部实体**，oj_contest_id 也不再可用。所以：
 *
 *   preparing  OJ 上还没建赛        → 不可用
 *   running    进行中，未封榜        → 可拉，但通常没有可揭晓的提交（仅供预演）
 *   finished   oj_contest_id 还在    → **主用**（滚榜的正常来源）
 *   archiving  正在删除 OJ 实体      → 不可用（数据正在消失）
 *   archived   OJ 实体已删          → 不可用
 *
 * 前两项之外的一律不列出：让操作员选一个明知拉不到数据的比赛没有意义。
 */
const USABLE_STATUS = ['finished', 'running'] as const

const contestGroups = computed(() => {
  const usable = contests.value
    .filter(c => (USABLE_STATUS as readonly string[]).includes(c.status))
    .sort((a, b) => b.id - a.id)
  const finished = usable.filter(c => c.status === 'finished')
  const running = usable.filter(c => c.status === 'running')
  return [
    { label: '已结束（推荐）', items: finished },
    { label: '进行中（未封榜，仅供预演）', items: running },
  ].filter(g => g.items.length > 0)
})

/** 选中的比赛是否设了封榜时长 —— 没封榜期的比赛滚榜是空转 */
const selectedContest = computed(() =>
  contests.value.find(c => c.id === contestId.value) ?? null)
const selectedHasFreeze = computed(() => {
  const f = selectedContest.value?.freeze_duration
  return !!f && f.trim() !== '' && !/^0+(:0+)*$/.test(f.trim())
})

/* ── Select 组件的 modelValue 是 string，ref 里存的是 number/null ── */
const contestIdStr = computed({
  get: () => (contestId.value == null ? '' : String(contestId.value)),
  set: (v: string) => { contestId.value = v ? Number(v) : null },
})
const slotStr = computed({
  get: () => dataSource.value,
  set: (v: string) => { dataSource.value = v as typeof dataSource.value },
})

/** 比赛下拉的选项：按状态分组，归档/建赛前的不列（OJ 上已删或还没建） */
const contestOptions = computed(() =>
  contestGroups.value.flatMap(g =>
    g.items.map(c => ({
      value: String(c.id),
      label: c.freeze_duration ? c.name : `${c.name}（无封榜期）`,
      group: g.label,
    }))))

/** 槽位下拉的选项：空槽禁用，避免选了才知道没数据 */
const slotOptions = computed(() => [
  { value: 'live', label: '实时拉取（每次播放都连 OJ）' },
  ...slots.value.map(s => ({
    value: String(s.slot),
    label: s.occupied
      ? `槽位 ${s.slot} · ${s.contest_name}（${s.team_count} 队 / ${s.pending_count} 步）`
      : `槽位 ${s.slot} · 空`,
    disabled: !s.occupied,
  })),
])

async function loadContests() {
  try {
    contests.value = await listContests()
  } catch (e) {
    dataError.value = e instanceof Error ? e.message : String(e)
  }
}

/** 把当前比赛的实时数据存进指定槽位（快照） */
async function saveSnapshot(slot: number) {
  if (!contestId.value) {
    dataError.value = '请先选择比赛'
    return
  }
  // 二次点击 = 显式覆盖
  const overwrite = overwritePending.value === slot
  overwritePending.value = null
  saving.value = true
  dataError.value = ''
  dataNotice.value = ''
  try {
    const r = await snapshotRollcall(contestId.value, slot, overwrite)
    dataNotice.value = `已存入槽位 ${slot}：${r.slot.team_count} 队 / ${r.slot.problem_count} 题，`
      + `${r.pending_count} 条待揭晓`
    if (r.warnings.length) dataNotice.value += `（告警：${r.warnings.join('；')}）`
    await loadSlots()
    // 存完直接切到该槽位：用户接着就能点「开始滚榜」滚这一份
    dataSource.value = String(slot) as typeof dataSource.value
    overwritePending.value = null
  } catch (e) {
    const msg = e instanceof Error ? e.message : String(e)
    // 409 = 槽位已占用。转成「再点一次即覆盖」，而不是弹原生 confirm
    // （部分内嵌浏览器禁用了 window.confirm，会静默返回 false）。
    if (msg.includes('占用')) {
      overwritePending.value = slot
      dataError.value = `槽位 ${slot} 已被「${slots.value[slot - 1]?.contest_name ?? '其他比赛'}」占用。`
        + '再点一次「存入槽位」即覆盖（原快照会丢失）。'
    } else {
      dataError.value = msg
    }
  } finally {
    saving.value = false
  }
}

onMounted(() => { loadSlots(); loadContests() })

/* ── 设置项：全部走同一条下发通道 ── */
const settings = ref({
  showLegend: true,
  showInfo: true,
  giveAwards: true,
  speed: 1,
})

/** 乐观值：命令发出后立刻更新，播放台回传 state 只会覆盖 speed/view/step */
const view = ref<'board' | 'splash' | 'award'>('board')
const step = ref(0)
const total = ref(0)
const auto = ref(false)

function send(name: ResolverCommandName, payload?: string) {
  sendRollcallCommand(name, payload)
}

function toggle(name: ResolverCommandName, current: boolean) {
  // 内核的 toggle 是"翻转"，这里先翻转乐观值再发命令
  send(name)
  void current
}

/* ── 节奏预估 ──
   内核的停顿常量（STEP_HOLD_MS / AWARD_HOLD_MS）与 stepAnimate 估算是
   内核的行为；这里只做展示用的同口径估算，不参与播放。 */
const STEP_HOLD_MS = 1400
const AWARD_HOLD_MS = 5200
/** 动画到位耗时：行 1 行走 Movement(5,9) 约 0.63s，镜头同量级，取 300ms 是
   「够看清、不拖沓」的下界（真实值随 step 到来的位移变化）。 */
const ANIMATE_MS = 300

const stepHoldMs = computed(() => Math.round(STEP_HOLD_MS / settings.value.speed))
const awardHoldMs = computed(() => Math.round(AWARD_HOLD_MS / settings.value.speed))
const estimatedTotal = computed(() => {
  if (total.value <= 0) return '—'
  const perStep = (ANIMATE_MS + stepHoldMs.value) / 1000
  // 颁奖步数：总步数里 award 类型的比例（内核在插入颁奖时才有）
  const awardSteps = Math.max(1, Math.round(total.value * 0.08))
  const secs = total.value * perStep + awardSteps * (awardHoldMs.value / 1000)
  if (secs < 90) return `${secs.toFixed(0)} 秒`
  const m = Math.floor(secs / 60)
  return `${m} 分 ${Math.round(secs % 60)} 秒`
})

const live = computed(() => isPlaybackLive())
const pb = computed(() => playback.value)

/* ── 开播放台 ── */
/**
 * 播放台要读的数据是否已就绪 —— 决定「开始滚榜」能不能点。
 *
 * 选了槽位就不必再选比赛：槽位元数据里带着 contest_id / contest_name，
 * 反过来据此补上 contestId（播放台要拿它当 key，跨标签页也要按比赛隔离）。
 */
const canStart = computed(() => {
  if (dataSource.value === 'live') return !!contestId.value
  const s = slots.value[Number(dataSource.value) - 1]
  return !!s?.occupied
})

/** 选槽位时自动把它记录的比赛补上（只在未选比赛时补，不覆盖用户的选择） */
watch(dataSource, (ds) => {
  if (ds === 'live') return
  const s = slots.value[Number(ds) - 1]
  if (s?.occupied && s.contest_id != null && !contestId.value) {
    contestId.value = s.contest_id
  }
}, { immediate: true })

function openPlayer() {
  if (!canStart.value) {
    dataError.value = dataSource.value === 'live'
      ? '请先选择比赛'
      : `槽位 ${dataSource.value} 是空的，请先「存入槽位 ${dataSource.value}」或换一个槽位`
    return
  }
  dataError.value = ''
  const q = new URLSearchParams({
    contest: contestId.value != null ? String(contestId.value) : '',
    // 'live' 或 '1'..'4' —— 播放台据此决定读槽位还是实时拉
    slot: dataSource.value,
    view: view.value,
    awards: String(settings.value.giveAwards),
  })
  // noopener：播放台不需要反向操作设置页窗口
  window.open(`/rc-play?${q}`, 'nekovisi-rollcall',
    'noopener,width=1920,height=1080')
}

/* ── 键盘：设置页聚焦时也能操控播放台 ── */
function onKey(e: KeyboardEvent) {
  const t = e.target as HTMLElement | null
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT')) return
  const k = e.key
  if (k === ' ' || k === 'f' || k === 'F' || k === 'PageDown') { e.preventDefault(); send('advance') }
  else if (k === 'r' || k === 'R' || k === 'b' || k === 'B' || k === 'PageUp') send('reverse')
  else if (k === '0') send('begin')
  else if (k === 'p' || k === 'P') { auto.value = !auto.value; send('toggleAuto') }
  else if (k === 'i' || k === 'I') { settings.value.showInfo = !settings.value.showInfo; send('toggleInfo') }
  else if (k === 'l' || k === 'L') { settings.value.showLegend = !settings.value.showLegend; send('toggleLegend') }
  else if (k === '+' || k === '=') { settings.value.speed = Math.min(8, settings.value.speed * 1.5); send('speedUp') }
  else if (k === '-' || k === '_') { settings.value.speed = Math.max(0.25, settings.value.speed / 1.5); send('speedDown') }
  else if (k === 's' || k === 'S') { view.value = view.value === 'splash' ? 'board' : 'splash'; send('view', view.value) }
  else if (k === 'a' || k === 'A') { view.value = view.value === 'award' ? 'board' : 'award'; send('view', view.value) }
}

onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))

/* 播放台回传状态 → 覆盖乐观值 */
watch(pb, (s) => {
  if (!s) return
  step.value = s.step
  total.value = s.total
  view.value = s.view as typeof view.value
  auto.value = s.auto
  settings.value.speed = s.speed
})
</script>

<template>
  <div class="space-y-5 p-1">
    <header class="flex items-start justify-between gap-4">
      <div>
        <h1 class="text-lg font-semibold">滚榜设置</h1>
        <p class="mt-1 text-sm text-muted-foreground">
          在这里配置，点「开始滚榜」新开标签页播放。本页的改动会立刻同步过去。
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
          :title="canStart ? '' : '请先选择比赛并把数据存入槽位'"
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
      当前浏览器不支持 BroadcastChannel，设置改动无法自动同步到播放台，请手动刷新播放页。
    </p>

    <!-- 数据源 -->
    <section class="rounded-lg border p-4">
      <h2 class="mb-3 text-sm font-semibold">数据源</h2>
      <div class="grid gap-3 sm:grid-cols-2">
        <div class="flex flex-col gap-1.5">
          <span class="text-sm text-muted-foreground">比赛</span>
          <Select
            v-model="contestIdStr"
            :options="contestOptions"
            :placeholder="contestGroups.length ? '选择比赛…' : '没有可用的比赛'"
          />
          <span
            v-if="contestId && !selectedHasFreeze"
            class="text-xs text-amber-600 dark:text-amber-400"
          >
            这场比赛没设封榜时长，滚榜只能扫榜、不会有揭晓步骤
          </span>
        </div>
        <div class="flex flex-col gap-1.5">
          <span class="text-sm text-muted-foreground">滚榜数据</span>
          <Select v-model="slotStr" :options="slotOptions" placeholder="选择数据源…" />
        </div>
      </div>

      <!-- 存快照：现场断网 / OJ 关掉时靠它兜底 -->
      <div class="mt-4">
        <span class="mb-2 block text-sm text-muted-foreground">
          把当前比赛的实时数据存入槽位
        </span>
        <div class="flex flex-wrap gap-2">
          <Button
            v-for="n in 4" :key="n"
            variant="outline"
            size="sm"
            :disabled="saving || !contestId"
            @click="saveSnapshot(n)"
          >
            存入槽位 {{ n }}
            <span
              v-if="slots[n-1]?.occupied"
              class="ml-1 text-xs text-muted-foreground"
            >（将覆盖：{{ slots[n-1].contest_name }}）</span>
          </Button>
        </div>
      </div>

      <p v-if="dataNotice" class="mt-2 text-xs text-emerald-600 dark:text-emerald-400">
        {{ dataNotice }}
      </p>
      <p v-if="dataError" class="mt-2 text-xs text-amber-600 dark:text-amber-400">
        {{ dataError }}
      </p>
      <p class="mt-2 text-xs text-muted-foreground">
        实时拉取适合赛前调试；正式滚榜建议先存入槽位 —— 现场网络出问题也能照常进行。
      </p>
    </section>

    <!-- 播放控制（迁移自播放台底部 HUD） -->
    <section class="rounded-lg border p-4">
      <div class="mb-3 flex items-center justify-between">
        <h2 class="text-sm font-semibold">播放控制</h2>
        <span class="font-mono text-xs text-muted-foreground">
          第 {{ step }} / {{ total }} 步
        </span>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <Button variant="outline" size="sm" @click="send('begin')">⏮ 回到开头</Button>
        <Button variant="outline" size="sm" @click="send('reverse')">◀ 回退</Button>
        <Button variant="outline" size="sm" @click="send('advance')">揭晓一步 ▶</Button>
        <Button
          :variant="auto ? 'default' : 'outline'"
          size="sm"
          @click="auto = !auto; send('toggleAuto')"
        >
          {{ auto ? '⏸ 暂停自动' : '▶ 自动播放' }}
        </Button>
        <Button variant="outline" size="sm" @click="send('speedDown')">− 减速</Button>
        <Button variant="outline" size="sm" @click="send('speedUp')">+ 加速</Button>
        <span class="self-center font-mono text-xs text-muted-foreground">
          速度 {{ settings.speed.toFixed(2) }}×
        </span>
      </div>

      <!-- 节奏预估：教练最关心"整场要念多久"，直接给数字 -->
      <div
        v-if="auto"
        class="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1 rounded-md bg-muted/40 px-3 py-2 text-xs text-muted-foreground"
      >
        <span>
          每步停顿 <b class="font-mono text-foreground">{{ stepHoldMs }}ms</b>
          <span v-if="settings.giveAwards">（颁奖 {{ awardHoldMs }}ms）</span>
        </span>
        <span>
          动画到位约 <b class="font-mono text-foreground">{{ ANIMATE_MS }}ms</b>
        </span>
        <span v-if="total > 0">
          整场约
          <b class="font-mono text-foreground">{{ estimatedTotal }}</b>
          （{{ total }} 步 + 颁奖停顿）
        </span>
      </div>

      <div class="mt-4 grid gap-3 sm:grid-cols-2">
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.showLegend"
            @update:model-value="(v: any) => { settings.showLegend = !!v; send('toggleLegend') }"
          />
          显示图例 <kbd class="text-xs opacity-60">L</kbd>
        </label>
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.showInfo"
            @update:model-value="(v: any) => { settings.showInfo = !!v; send('toggleInfo') }"
          />
          显示 what-if 悬浮框 <kbd class="text-xs opacity-60">I</kbd>
        </label>
        <label class="flex items-center gap-2 text-sm">
          <Checkbox
            :model-value="settings.giveAwards"
            @update:model-value="(v: any) => { settings.giveAwards = !!v;
                    send('setGiveAwards', String(settings.giveAwards)) }"
          />
          插入颁奖停顿
          <span class="text-xs text-muted-foreground">（会改变总步数）</span>
        </label>
      </div>
    </section>

    <!-- 视图切换 -->
    <section class="rounded-lg border p-4">
      <h2 class="mb-3 text-sm font-semibold">视图</h2>
      <div class="flex gap-2">
        <Button
          v-for="v in (['board', 'splash', 'award'] as const)" :key="v"
          :variant="view === v ? 'default' : 'outline'"
          size="sm"
          class="capitalize"
          @click="view = v; send('view', v)"
        >
          {{ { board: '榜单', splash: '封面', award: '颁奖' }[v] }}
        </Button>
      </div>
    </section>

    <!-- 快捷键 -->
    <section class="rounded-lg border p-4">
      <h2 class="mb-3 text-sm font-semibold">快捷键</h2>
      <p class="mb-2 text-xs text-muted-foreground">
        设置页和播放台都生效 —— 设置页窗口聚焦时按这些键即可操控播放台。
      </p>
      <dl class="grid grid-cols-2 gap-x-6 gap-y-1.5 text-sm sm:grid-cols-4">
        <div class="flex justify-between gap-2"><dt><kbd>空格</kbd></dt><dd class="text-muted-foreground">揭晓一步</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>R</kbd></dt><dd class="text-muted-foreground">回退</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>0</kbd></dt><dd class="text-muted-foreground">回到开头</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>P</kbd></dt><dd class="text-muted-foreground">自动播放</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>+</kbd> / <kbd>−</kbd></dt><dd class="text-muted-foreground">调速</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>I</kbd></dt><dd class="text-muted-foreground">what-if 框</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>L</kbd></dt><dd class="text-muted-foreground">图例</dd></div>
        <div class="flex justify-between gap-2"><dt><kbd>S</kbd> / <kbd>A</kbd></dt><dd class="text-muted-foreground">封面 / 颁奖</dd></div>
      </dl>
    </section>
  </div>
</template>
