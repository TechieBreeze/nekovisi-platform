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
import { usePersistentSetup } from '@/composables/rollcallSetupPersist'
import type { ResolverCommandName } from '@/components/rollcall/ResolverBoard.vue'
import {
  listRollcallSlots, type RollcallSlotMeta,
} from '@/api/rollcall'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'

const router = useRouter()

/* ── 数据源 ── */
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

/**
 * 播的是**数据源**。选槽位 N 播的就是槽位 N 里存的那份数据，它的封榜与否
 * 由后端随槽位元数据一起给回（`freeze_enabled`）—— 后端一直在返回这个字段，
 * 前端之前从没读过，于是提示挂在了比赛下拉上：选一场没封榜期的比赛、播一个
 * 有封榜的槽位时会谎报「不会有揭晓步骤」。空槽不下结论。
 */
const sourceHasFreeze = computed<boolean | null>(() => {
  const s = slots.value[Number(dataSource.value) - 1]
  if (!s?.occupied) return null
  return s.freeze_enabled
})

/* ── 卡片化的数据源 ──
   下拉框在这个场景是纯负担：选项文案被截断（「槽位 1 · 滚榜验证·有封榜（40 队
   / 43 步）」在 320px 里只能看到前半段），而「这份数据能不能滚、有没有封榜、
   什么时候存的」正是要一眼看完的东西 —— 全都塞不进一个下拉行。
   改成卡片：点哪张播哪张，空槽显示为不可选（aria-disabled + 无 pointer），
   而不是选中后再弹「槽位是空的」错误。 */
interface SourceCard {
  key: string
  slot: number | null
  title: string
  subtitle: string
  meta: RollcallSlotMeta | null
  disabled: boolean
  badge: string | null
  /** 卡片主指标：播放时最该先看的那几个数 */
  stats: { label: string; value: string }[]
  note: string | null
}

const FREEZE_BADGE = '有封榜'

/** 存快照的时间 → 「2 天前」这种相对表述（列表里比绝对时间好扫） */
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

/** 有几个槽位已存过数据。空槽提示只在真的一个都没有时给。 */
const occupiedCount = computed(() => slots.value.filter(s => s.occupied).length)

const sourceCards = computed<SourceCard[]>(() => {
  // 只有槽位卡。此前还有一张「实时拉取」卡（连 OJ 现场取数），但它和
  // 「先把数据存进槽位」是两条互相冲突的路径：存快照的入口已经移到
  // 比赛详情 → 榜单（那才是拉数据的地方，比赛上下文在那里最完整），
  // 设置页就只负责「播哪一份」。5 张卡里 4 张是槽位、1 张是别的模式，
  // 反而让「点哪张播哪张」这件事不纯粹。
  const cards: SourceCard[] = []
  for (const s of slots.value) {
    const occupied = !!s.occupied
    cards.push({
      key: String(s.slot),
      slot: s.slot,
      title: `槽位 ${s.slot}`,
      subtitle: occupied ? (s.contest_name ?? '（无标题）') : '空槽位',
      meta: s,
      disabled: !occupied,
      badge: occupied && s.freeze_enabled ? FREEZE_BADGE : null,
      stats: occupied
        ? [
            { label: '队伍', value: String(s.team_count) },
            { label: '题目', value: String(s.problem_count) },
            { label: '待揭晓', value: String(s.pending_count) },
          ]
        : [],
      note: occupied
        ? (s.saved_at ? `存入于 ${relativeTime(s.saved_at)}` : null)
        : '在比赛详情 → 榜单 存入',
    })
  }
  return cards
})

/** 点卡片 = 选数据源。空槽不可点（disabled），live 卡在没选比赛时也不可点。 */
function pickSource(key: string) {
  const s = slots.value[Number(key) - 1]
  if (!s?.occupied) return
  dataSource.value = key as typeof dataSource.value
}

onMounted(() => { loadSlots() })

/* ── 设置项 + 本地持久化 ──
   上一版这四项全在内存 ref 里，刷新即丢。滚榜是现场操作：设置页会被刷新、
   关掉重开、甚至换一台机接投影 —— 每次开场前重设一遍「插入颁奖停顿」和
   「图例」是真实会发生的。持久化的读写与校验见 rollcallSetupPersist.ts
   （播放台读的是同一份，两个标签页必须共用一个实现）。 */
const settings = ref({
  showLegend: true,
  showInfo: true,
  giveAwards: true,
  speed: 1,
})

/* 恢复必须在 watch([dataSource, slots]) 注册**之前**：那个 watch 会在
   immediate 时把槽位的 contest_id 回填进 contestId，先恢复就会被覆盖
   （首次进页面 slots 还是空数组，回填不发生，于是永远是默认值）。 */
usePersistentSetup(
  () => ({
    dataSource: dataSource.value,
    contestId: contestId.value,
    ...settings.value,
  }),
  (s) => {
    dataSource.value = s.dataSource as typeof dataSource.value
    contestId.value = s.contestId
    settings.value.showLegend = s.showLegend
    settings.value.showInfo = s.showInfo
    settings.value.giveAwards = s.giveAwards
    settings.value.speed = s.speed
  },
)

/** 乐观值：命令发出后立刻更新，播放台回传 state 只会覆盖 speed/step */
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
  const counts = playback.value?.counts
  if (!counts) return '—'
  const boardSteps = counts.rows + counts.reveals
  const secs = boardSteps * (ANIMATE_MS / settings.value.speed + stepHoldMs.value) / 1000
    + counts.awards * (awardHoldMs.value + stepHoldMs.value) / 1000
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
  const s = slots.value[Number(dataSource.value) - 1]
  return !!s?.occupied
})

/**
 * 选槽位时自动把它记录的比赛补上（只在未选比赛时补，不覆盖用户的选择）。
 * 同时盯住 `slots`：槽位是异步 loadSlots() 回来的，只 watch dataSource 的话，
 * 首次进入页面时 slots 还是空数组，回填永远不会发生，`contestId` 就一直是
 * null。
 */
watch([dataSource, slots], ([ds, list]) => {
  const s = list[Number(ds) - 1]
  if (s?.occupied && s.contest_id != null && !contestId.value) {
    contestId.value = s.contest_id
  }
}, { immediate: true })

function openPlayer() {
  if (!canStart.value) {
    dataError.value = `槽位 ${dataSource.value} 是空的，请换一个槽位`
    return
  }
  dataError.value = ''
  // 兜底：watch 应该已经回填过了，但 contestId 为空时 URL 里的 contest=''
  // 会让播放台拿不到 key（跨标签页要按比赛隔离）。
  const effContest = contestId.value
    ?? slots.value[Number(dataSource.value) - 1]?.contest_id ?? null
  const q = new URLSearchParams({
    contest: effContest != null ? String(effContest) : '',
    // '1'..'4' —— 播放台据此决定读哪个槽位
    slot: dataSource.value,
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
}

onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))

/* 播放台回传状态 → 覆盖乐观值 */
watch(pb, (s) => {
  if (!s) return
  step.value = s.step
  total.value = s.total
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
      当前浏览器不支持 BroadcastChannel，设置改动无法自动同步到播放台，请手动刷新播放页。
    </p>

    <!-- 滚榜数据 -->
    <section class="rounded-lg border p-4">
      <h2 class="mb-1 text-sm font-semibold">播放哪份数据</h2>
      <p class="mb-3 text-xs text-muted-foreground">
        点卡片选中要播的那份。这里只管「播哪一份」；拉数据、存快照在
        <RouterLink to="/contests" class="underline underline-offset-2 hover:text-foreground">
          比赛管理
        </RouterLink>
        → 比赛详情 → 榜单。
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
            <!-- 选中标记放在标题左侧而不是替换掉右侧徽标：
                 「有封榜」是数据属性，「使用中」是当前操作状态，
                 两者要同时可见，不能二选一。形状标记让选中态不只靠颜色。 -->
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

          <!-- mt-auto：统计行与提示行各自贴住卡片底部，
               配合 auto-rows-fr 让同一行的卡片底部信息对齐。 -->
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

          <span
            v-if="c.note"
            class="text-[11px] leading-tight text-muted-foreground"
          >{{ c.note }}</span>
          <span v-else class="text-[11px] leading-tight" aria-hidden="true">&nbsp;</span>
        </button>
      </div>

      <p
        v-if="sourceHasFreeze === false"
        class="mt-2.5 text-xs text-amber-600 dark:text-amber-400"
      >
        选中的这份数据没设封榜时长，滚榜只能扫榜、不会有揭晓步骤
      </p>

      <p v-if="dataError" class="mt-2 text-xs text-amber-600 dark:text-amber-400">
        {{ dataError }}
      </p>
      <!-- 仅在真的一个都没存过时提示。有数据的槽位已经在卡片上写清楚了，
           无条件显示这句会和卡片矛盾（槽位 1 有数据时仍说「全部是空的」）。 -->
      <p v-if="occupiedCount === 0" class="mt-2 text-xs text-muted-foreground">
        四个槽位都是空的。选一场比赛，在它的「榜单」页里存一份快照就能播了。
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
        <div class="flex justify-between gap-2"><dt><kbd>H</kbd></dt><dd class="text-muted-foreground">隐藏控制条</dd></div>
      </dl>
    </section>
  </div>
</template>
