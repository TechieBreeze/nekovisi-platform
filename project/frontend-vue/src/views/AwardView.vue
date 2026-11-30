<script setup lang="ts">
// 颁奖全屏 /award/:contestId — 方案 C「玉白鎏金 · 高校礼堂新中式典雅盛典」
// 保留核心逻辑：铜奖 → 银奖 → 金奖 · 分组依次推进 · 同奖牌按名次倒序分批上台
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ArrowLeft, Maximize2, Minimize2, Play, Square } from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'

import { getContest, getScoreboard, getScoreboardCache } from '@/api/contests'
import { resolveTeamLogo } from '@/components/rollcall/rollboardLogos'
import type { ScoreboardData, ScoreboardRow } from '@/types/contest'

type MedalKind = 'bronze' | 'silver' | 'gold'

interface AwardSlide {
  group: string
  medal: MedalKind
  label: string
  en: string
  rows: ScoreboardRow[]
  round: number
  totalRounds: number
  totalInMedalGroup: number
}

const MEDAL_DEFS: Array<{ medal: MedalKind; label: string; en: string }> = [
  { medal: 'bronze', label: '铜奖', en: 'BRONZE MEDAL' },
  { medal: 'silver', label: '银奖', en: 'SILVER MEDAL' },
  { medal: 'gold', label: '金奖', en: 'GOLD MEDAL' },
]

const BATCH_PRESETS = [
  { value: 1, label: '1队' },
  { value: 3, label: '3队' },
  { value: 4, label: '4队' },
  { value: 6, label: '6队' },
  { value: 0, label: '全部' },
]

const route = useRoute()
const router = useRouter()
const contestId = computed(() => String(route.params.contestId ?? ''))

function parseInitialPerRound(): number {
  const v = Number(route.query.perRound ?? 0)
  return Number.isFinite(v) && v > 0 ? Math.floor(v) : 0
}

const perRound = ref(parseInitialPerRound())
watch(
  () => route.query.perRound,
  () => {
    perRound.value = parseInitialPerRound()
  },
)

// ─── 数据加载（保留 live → cache 兜底） ─────────────────────────
const loading = ref(true)
const error = ref('')
const rows = ref<ScoreboardRow[]>([])
const contestTitle = ref('')
const contestSubtitle = ref('')
const brokenLogos = ref<Set<string>>(new Set())

async function loadCached(): Promise<ScoreboardData | null> {
  try {
    const status = await getScoreboardCache(Number(contestId.value))
    if (status.current_default !== 'none' && status.scoreboard) return status.scoreboard
    return null
  } catch {
    return null
  }
}

function rowSolved(r: ScoreboardRow): number {
  const raw = r as ScoreboardRow & { solved?: number }
  return r.num_solved ?? raw.solved ?? 0
}

function rowOrg(r: ScoreboardRow): string {
  const raw = r as ScoreboardRow & { affiliation?: string }
  const reg = r.registration_data ?? {}
  return (
    r.organization ||
    raw.affiliation ||
    reg['学校'] ||
    reg['school'] ||
    ''
  ).trim()
}

function rowMembers(r: ScoreboardRow): string {
  const reg = r.registration_data ?? {}
  return (reg['队员'] || reg['members'] || reg['成员'] || '').trim()
}

function rowDisplayName(r: ScoreboardRow): string {
  const org = rowOrg(r)
  const raw = (r.team_name || '').trim()
  if (org && raw.startsWith(org + '-')) {
    return raw.slice(org.length + 1).trim() || raw
  }
  return raw
}

function rowLogoUrl(r: ScoreboardRow): string | null {
  if (brokenLogos.value.has(r.team_id)) return null
  const org = rowOrg(r)
  return resolveTeamLogo({ org, name: r.team_name })
}

function rowMonogram(r: ScoreboardRow): string {
  const src = rowOrg(r) || rowDisplayName(r) || '队'
  return src.slice(0, 1)
}

function markLogoBroken(teamId: string) {
  const next = new Set(brokenLogos.value)
  next.add(teamId)
  brokenLogos.value = next
}

function hasAwards(list: ScoreboardRow[]): boolean {
  return list.some((r) => rowSolved(r) > 0 || r.medal != null)
}

async function load() {
  loading.value = true
  error.value = ''
  const idNum = Number(contestId.value)

  // 静默读取比赛元信息（名称/日期），失败不影响颁奖主体
  getContest(idNum)
    .then((c) => {
      if (c?.name) contestTitle.value = c.name
      if (c?.start_time) {
        const d = new Date(c.start_time)
        if (!Number.isNaN(d.getTime())) {
          const y = d.getFullYear()
          const m = String(d.getMonth() + 1).padStart(2, '0')
          const day = String(d.getDate()).padStart(2, '0')
          contestSubtitle.value = `${y}.${m}.${day}`
        }
      }
    })
    .catch(() => {
      /* 忽略元信息拉取失败 */
    })

  try {
    const data = await getScoreboard(idNum)
    const live = data.rows ?? []
    const maybeName = (data as ScoreboardData & { contest_name?: string }).contest_name
    if (!contestTitle.value && maybeName) contestTitle.value = maybeName
    rows.value = live
    if (!hasAwards(live)) {
      const cached = await loadCached()
      if (cached?.rows?.length && hasAwards(cached.rows)) {
        rows.value = cached.rows
      }
    }
  } catch (err) {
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

// ─── 构建页面（严格保留：铜→银→金 · 按组推进 · perRound 倒序分批） ───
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
        (r) => !r.starred && r.medal === def.medal && (group === '' ? true : r.group === group),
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
            totalInMedalGroup: matched.length,
          })
        }
      } else {
        result.push({
          ...def,
          group,
          rows: matched,
          round: 1,
          totalRounds: 1,
          totalInMedalGroup: matched.length,
        })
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

function setBatchSize(n: number) {
  perRound.value = n
  currentPage.value = 0
}

function navigate(dir: 1 | -1) {
  if (pages.value.length === 0) return
  currentPage.value = Math.max(0, Math.min(pages.value.length - 1, currentPage.value + dir))
}

// ─── 键盘 / 全屏 / 自动播放 / 悬浮导播栏 ───────────────────────
const autoplay = ref(false)
const isFullscreen = ref(false)
const dockPinned = ref(true)
let autoplayTimer: ReturnType<typeof setTimeout> | null = null
let pinTimer: ReturnType<typeof setTimeout> | null = null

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

function toggleFullscreen() {
  if (typeof document === 'undefined') return
  if (!document.fullscreenElement) {
    void document.documentElement.requestFullscreen?.()
  } else {
    void document.exitFullscreen?.()
  }
}

function onFullscreenChange() {
  isFullscreen.value = !!document.fullscreenElement
}

function goBack() {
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
  } else if (e.key.toLowerCase() === 'f') {
    toggleFullscreen()
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown)
  document.addEventListener('fullscreenchange', onFullscreenChange)
  pinTimer = setTimeout(() => {
    dockPinned.value = false
  }, 3200)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown)
  document.removeEventListener('fullscreenchange', onFullscreenChange)
  stopAutoplay()
  if (pinTimer) clearTimeout(pinTimer)
})
</script>

<template>
  <div class="gala-root" :data-medal="page?.medal ?? 'gold'">
    <!-- 礼制双框与四角纹饰 -->
    <div class="frame-outer" aria-hidden="true" />
    <div class="frame-inner" aria-hidden="true" />
    <span class="corner c-tl" aria-hidden="true" />
    <span class="corner c-tr" aria-hidden="true" />
    <span class="corner c-bl" aria-hidden="true" />
    <span class="corner c-br" aria-hidden="true" />

    <!-- 加载态 -->
    <div v-if="loading" class="state-screen">
      <span class="seal-mark seal-lg">奖</span>
      <p class="state-title">正在准备颁奖名录…</p>
    </div>

    <!-- 错误态 -->
    <div v-else-if="error" class="state-screen">
      <span class="seal-mark seal-lg">误</span>
      <p class="state-error">{{ error }}</p>
      <button type="button" class="state-btn" @click="goBack">
        <ArrowLeft class="size-4" />
        返回颁奖列表
      </button>
    </div>

    <!-- 空态 -->
    <div v-else-if="pages.length === 0" class="state-screen">
      <span class="seal-mark seal-lg">奖</span>
      <p class="state-title">暂无获奖数据，请先配置奖牌并拉取榜单</p>
      <button type="button" class="state-btn" @click="goBack">
        <ArrowLeft class="size-4" />
        返回颁奖列表
      </button>
    </div>

    <!-- 正式颁奖礼堂舞台 -->
    <div v-else-if="page" class="gala-stage" @click="navigate(1)">
      <Transition name="gala-slide" mode="out-in">
        <div :key="`${page.group}-${page.medal}-${page.round}-${perRound}`" class="gala-frame">
          <!-- 顶部居中礼制题匾 -->
          <header class="ceremony-head">
            <div class="head-top-line">
              <span class="seal-mark">奖</span>
              <span>{{ contestTitle ? `${contestTitle} · 颁奖典礼` : '程序设计竞赛 · 颁奖典礼' }}</span>
            </div>

            <div class="medal-heading-row">
              <span class="orn-line" />
              <h1 class="medal-title">{{ page.label }}</h1>
              <span class="orn-line right" />
            </div>

            <div class="sub-meta-bar">
              <span v-if="page.group">{{ page.group }}</span>
              <span v-if="page.group" class="meta-dot">·</span>
              <span class="batch-accent">
                {{ page.totalRounds > 1 ? `第 ${page.round} / ${page.totalRounds} 批` : '全部获奖名单' }}
              </span>
              <span class="meta-dot">·</span>
              <span>本批 {{ page.rows.length }} 队 / 共 {{ page.totalInMedalGroup }} 队</span>
            </div>
          </header>

          <!-- 中央荣誉名录区（按批次数自适应单队特写 / 单列舒展 / 双列矩阵） -->
          <main class="scroll-stage">
            <!-- 单队大特写（如 perRound=1 或某批仅 1 队，尤其适合冠军压轴） -->
            <div v-if="page.rows.length === 1" class="single-wrap">
              <article class="honor-card single">
                <div class="single-emblem">
                  <img
                    v-if="rowLogoUrl(page.rows[0]!)"
                    :src="rowLogoUrl(page.rows[0]!)!"
                    :alt="rowOrg(page.rows[0]!)"
                    @error="markLogoBroken(page.rows[0]!.team_id)"
                  />
                  <span v-else class="monogram monogram-lg">{{ rowMonogram(page.rows[0]!) }}</span>
                </div>
                <h2 class="single-team">{{ rowDisplayName(page.rows[0]!) }}</h2>
                <p v-if="rowOrg(page.rows[0]!)" class="single-org">{{ rowOrg(page.rows[0]!) }}</p>
                <p v-if="rowMembers(page.rows[0]!)" class="single-members">{{ rowMembers(page.rows[0]!) }}</p>
                <div class="single-meta">
                  <span>第 {{ page.rows[0]!.rank }} 名</span>
                  <span>解题 {{ rowSolved(page.rows[0]!) }} 题</span>
                  <span>罚时 {{ page.rows[0]!.total_time }} 分钟</span>
                </div>
              </article>
            </div>

            <!-- 多队荣誉名录 -->
            <div
              v-else
              class="scroll-grid"
              :class="page.rows.length >= 5 ? 'cols-2' : 'cols-1'"
            >
              <article
                v-for="(row, i) in page.rows"
                :key="row.team_id"
                class="honor-card"
                :class="{ compact: page.rows.length >= 6 }"
                :style="{ animationDelay: `${Math.min(i, 10) * 65}ms` }"
              >
                <div class="rank-seal">
                  <span class="r-no">{{ String(row.rank).padStart(2, '0') }}</span>
                  <span class="r-lbl">名次</span>
                </div>

                <div class="school-emblem">
                  <img
                    v-if="rowLogoUrl(row)"
                    :src="rowLogoUrl(row)!"
                    :alt="rowOrg(row)"
                    @error="markLogoBroken(row.team_id)"
                  />
                  <span v-else class="monogram">{{ rowMonogram(row) }}</span>
                </div>

                <div class="h-info">
                  <div class="h-team">{{ rowDisplayName(row) }}</div>
                  <div v-if="rowOrg(row)" class="h-org">{{ rowOrg(row) }}</div>
                  <div v-if="rowMembers(row)" class="h-members">{{ rowMembers(row) }}</div>
                </div>

                <div class="h-score">
                  <div class="h-solved">{{ rowSolved(row) }} 题</div>
                  <div class="h-time">罚时 {{ row.total_time }}</div>
                </div>
              </article>
            </div>
          </main>
        </div>
      </Transition>

      <!-- 底部页脚进度（极克制，供现场把控进度） -->
      <footer class="ceremony-foot" @click.stop>
        <span class="foot-left">
          {{ contestTitle || '颁奖典礼' }}<template v-if="contestSubtitle"> · {{ contestSubtitle }}</template>
        </span>

        <div class="dots-row">
          <button
            v-for="(_, i) in pages"
            :key="i"
            type="button"
            class="dot-btn"
            :class="{ active: i === currentPage }"
            :aria-label="`第 ${i + 1} 页`"
            @click.stop="currentPage = i"
          />
        </div>

        <span class="foot-right">{{ currentPage + 1 }} / {{ pages.length }}</span>
      </footer>
    </div>

    <!-- 底部悬浮导播条（平时自动淡出，鼠标移至底部即刻浮现，不破坏投影画面） -->
    <div v-if="!loading && !error && pages.length > 0" class="dock-zone">
      <div class="dock" :class="{ pinned: dockPinned }" @click.stop>
        <button type="button" class="dock-btn" @click="goBack">
          <ArrowLeft class="size-3.5" />
          返回颁奖列表
        </button>

        <span class="dock-sep" />
        <span class="dock-lbl">每批:</span>
        <button
          v-for="preset in BATCH_PRESETS"
          :key="preset.value"
          type="button"
          class="dock-btn"
          :class="{ active: perRound === preset.value }"
          @click="setBatchSize(preset.value)"
        >
          {{ preset.label }}
        </button>

        <span class="dock-sep" />
        <button type="button" class="dock-btn" aria-label="上一页" @click="navigate(-1)">←</button>
        <span class="dock-page">{{ currentPage + 1 }}/{{ pages.length }}</span>
        <button type="button" class="dock-btn" aria-label="下一页" @click="navigate(1)">→</button>

        <span class="dock-sep" />
        <button
          type="button"
          class="dock-btn"
          :class="{ active: autoplay }"
          :aria-label="autoplay ? '停止自动播放' : '自动播放（每页 8 秒）'"
          @click="autoplay = !autoplay"
        >
          <Square v-if="autoplay" class="size-3" />
          <Play v-else class="size-3" />
          {{ autoplay ? '停止' : '自动' }}
        </button>
        <button type="button" class="dock-btn" aria-label="切换全屏" @click="toggleFullscreen">
          <Minimize2 v-if="isFullscreen" class="size-3.5" />
          <Maximize2 v-else class="size-3.5" />
          {{ isFullscreen ? '退出全屏' : '全屏' }}
        </button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.gala-root {
  --paper: #f6f2e8;
  --card: #fdfbf5;
  --ink: #1a1f28;
  --sub: #5b626e;
  --seal: #b5342a;
  --accent: #ad7c14;
  --accent-soft: rgba(173, 124, 20, 0.12);
  --border: rgba(26, 31, 40, 0.14);
  --serif: "Noto Serif SC", "Songti SC", "STSong", "SimSun", Georgia, serif;
  --sans: -apple-system, BlinkMacSystemFont, "PingFang SC", "Noto Sans SC", "Microsoft YaHei", sans-serif;
  --mono: "JetBrains Mono", "SFMono-Regular", Consolas, monospace;

  position: relative;
  width: 100vw;
  height: 100vh;
  overflow: hidden;
  color: var(--ink);
  font-family: var(--sans);
  background:
    radial-gradient(ellipse 75% 45% at 50% 0%, var(--accent-soft), transparent 65%),
    radial-gradient(ellipse 60% 40% at 50% 100%, rgba(181, 52, 42, 0.05), transparent 65%),
    var(--paper);
  transition: background 0.5s ease;
}

.gala-root[data-medal='bronze'] {
  --accent: #9a5328;
  --accent-soft: rgba(154, 83, 40, 0.11);
}
.gala-root[data-medal='silver'] {
  --accent: #3d5670;
  --accent-soft: rgba(61, 86, 112, 0.11);
}
.gala-root[data-medal='gold'] {
  --accent: #ad7c14;
  --accent-soft: rgba(173, 124, 20, 0.13);
}

/* 礼制双框与四角装饰 */
.frame-outer {
  position: absolute;
  inset: 18px;
  border: 1.5px solid var(--accent);
  opacity: 0.45;
  pointer-events: none;
}
.frame-inner {
  position: absolute;
  inset: 24px;
  border: 1px solid var(--border);
  pointer-events: none;
}
.corner {
  position: absolute;
  width: 18px;
  height: 18px;
  border-color: var(--accent);
  border-style: solid;
  pointer-events: none;
}
.c-tl { top: 18px; left: 18px; border-width: 3px 0 0 3px; }
.c-tr { top: 18px; right: 18px; border-width: 3px 3px 0 0; }
.c-bl { bottom: 18px; left: 18px; border-width: 0 0 3px 3px; }
.c-br { bottom: 18px; right: 18px; border-width: 0 3px 3px 0; }

/* 状态页（加载/错误/空态） */
.state-screen {
  position: relative;
  z-index: 2;
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 18px;
  padding: 40px;
  text-align: center;
}
.state-title {
  font-family: var(--serif);
  font-size: 22px;
  color: var(--ink);
  letter-spacing: 0.08em;
}
.state-error {
  font-size: 18px;
  color: var(--seal);
  max-width: 560px;
}
.state-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 9px 20px;
  border-radius: 999px;
  border: 1px solid var(--accent);
  background: var(--card);
  color: var(--ink);
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition: background 0.18s, color 0.18s;
}
.state-btn:hover {
  background: var(--accent);
  color: #fdfbf5;
}

/* 舞台主体 */
.gala-stage {
  position: relative;
  z-index: 2;
  width: 100%;
  height: 100%;
  display: flex;
  flex-direction: column;
  padding: 40px 64px 36px;
  cursor: pointer;
  user-select: none;
}
.gala-frame {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

/* 居中礼制题匾 */
.ceremony-head {
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  padding-bottom: 18px;
  flex-shrink: 0;
}
.head-top-line {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  letter-spacing: 0.22em;
  color: var(--sub);
}
.seal-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: 4px;
  background: var(--seal);
  color: #fdfbf5;
  font-family: var(--serif);
  font-size: 13px;
  font-weight: 700;
  box-shadow: 0 2px 6px rgba(181, 52, 42, 0.28);
}
.seal-mark.seal-lg {
  width: 44px;
  height: 44px;
  font-size: 22px;
  border-radius: 8px;
}

.medal-heading-row {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 22px;
}
.orn-line {
  width: 72px;
  height: 1px;
  background: linear-gradient(90deg, transparent, var(--accent));
}
.orn-line.right {
  background: linear-gradient(90deg, var(--accent), transparent);
}
.medal-title {
  font-family: var(--serif);
  font-size: clamp(40px, 4.4vw, 62px);
  font-weight: 700;
  letter-spacing: 0.22em;
  padding-left: 0.22em;
  line-height: 1.1;
  color: var(--accent);
}
.sub-meta-bar {
  margin-top: 10px;
  display: inline-flex;
  align-items: center;
  gap: 14px;
  padding: 5px 22px;
  border-top: 1px solid var(--border);
  border-bottom: 1px solid var(--border);
  font-size: 15px;
  letter-spacing: 0.14em;
  color: var(--ink);
}
.sub-meta-bar .batch-accent {
  color: var(--accent);
  font-weight: 700;
  font-family: var(--serif);
}
.meta-dot {
  color: var(--sub);
}

/* 名录舞台 */
.scroll-stage {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow-y: auto;
  padding: 10px 4px;
}

.single-wrap {
  width: 100%;
  display: flex;
  justify-content: center;
}

.scroll-grid {
  width: 100%;
  max-width: 1180px;
  display: grid;
  gap: 15px;
  margin: auto 0;
}
.scroll-grid.cols-1 {
  max-width: 920px;
  grid-template-columns: 1fr;
}
.scroll-grid.cols-2 {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}

.honor-card {
  display: grid;
  grid-template-columns: 64px 56px minmax(0, 1fr) auto;
  align-items: center;
  gap: 20px;
  padding: 18px 26px;
  background: var(--card);
  border: 1px solid var(--border);
  border-left: 4px solid var(--accent);
  border-radius: 6px;
  box-shadow: 0 8px 24px rgba(26, 31, 40, 0.05);
  animation: inkReveal 0.5s cubic-bezier(0.22, 1, 0.36, 1) both;
}
.honor-card.compact {
  grid-template-columns: 50px 44px minmax(0, 1fr) auto;
  gap: 14px;
  padding: 13px 18px;
}
.honor-card.single {
  grid-template-columns: 1fr;
  text-align: center;
  padding: 42px 54px;
  border-left: 1px solid var(--border);
  border-top: 4px solid var(--accent);
  border-bottom: 4px solid var(--accent);
  width: 100%;
  max-width: 820px;
  gap: 16px;
}

.rank-seal {
  width: 52px;
  height: 52px;
  border-radius: 6px;
  border: 1.5px solid var(--accent);
  background: var(--accent-soft);
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  color: var(--accent);
  margin: 0 auto;
}
.honor-card.compact .rank-seal {
  width: 44px;
  height: 44px;
}
.rank-seal .r-no {
  font-size: 20px;
  font-weight: 700;
  line-height: 1;
  font-family: var(--mono);
}
.honor-card.compact .rank-seal .r-no {
  font-size: 16px;
}
.rank-seal .r-lbl {
  font-family: var(--serif);
  font-size: 9px;
  letter-spacing: 0.12em;
  margin-top: 2px;
}

.school-emblem {
  width: 54px;
  height: 54px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #ffffff;
  border-radius: 50%;
  border: 1px solid var(--border);
  padding: 6px;
  overflow: hidden;
}
.honor-card.compact .school-emblem {
  width: 42px;
  height: 42px;
  padding: 5px;
}
.school-emblem img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.monogram {
  font-family: var(--serif);
  font-size: 20px;
  font-weight: 700;
  color: var(--accent);
}
.monogram-lg {
  font-size: 40px;
}

.h-info {
  min-width: 0;
}
.h-team {
  font-family: var(--serif);
  font-size: 26px;
  font-weight: 700;
  color: var(--ink);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.honor-card.compact .h-team {
  font-size: 19px;
}
.h-org {
  margin-top: 3px;
  font-size: 15px;
  font-weight: 600;
  color: var(--accent);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.honor-card.compact .h-org {
  font-size: 13px;
}
.h-members {
  margin-top: 3px;
  font-size: 13px;
  color: var(--sub);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.h-score {
  text-align: right;
  font-family: var(--mono);
  padding-left: 16px;
  border-left: 1px solid var(--border);
  white-space: nowrap;
}
.h-solved {
  font-size: 21px;
  font-weight: 700;
  color: var(--ink);
}
.honor-card.compact .h-solved {
  font-size: 16px;
}
.h-time {
  font-size: 12px;
  color: var(--sub);
  margin-top: 2px;
}

/* 单队特写 */
.single-emblem {
  width: 104px;
  height: 104px;
  margin: 0 auto;
  background: #ffffff;
  border-radius: 50%;
  border: 2px solid var(--accent);
  padding: 14px;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 12px 28px rgba(26, 31, 40, 0.08);
}
.single-emblem img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}
.single-team {
  font-family: var(--serif);
  font-size: clamp(38px, 4.2vw, 58px);
  font-weight: 700;
  color: var(--ink);
  line-height: 1.15;
}
.single-org {
  font-size: 22px;
  font-weight: 600;
  color: var(--accent);
  letter-spacing: 0.1em;
}
.single-members {
  font-size: 18px;
  color: var(--sub);
  letter-spacing: 0.12em;
}
.single-meta {
  display: inline-flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 24px;
  margin: 6px auto 0;
  padding: 10px 28px;
  border-radius: 999px;
  background: var(--accent-soft);
  border: 1px solid rgba(173, 124, 20, 0.24);
  font-family: var(--mono);
  font-size: 16px;
  font-weight: 700;
  color: var(--ink);
}

/* 页脚进度 */
.ceremony-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding-top: 14px;
  border-top: 1px solid var(--border);
  font-size: 12.5px;
  color: var(--sub);
  letter-spacing: 0.08em;
  flex-shrink: 0;
}
.foot-left {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.foot-right {
  font-family: var(--mono);
  white-space: nowrap;
}
.dots-row {
  display: flex;
  align-items: center;
  gap: 7px;
  flex-wrap: wrap;
  justify-content: center;
}
.dot-btn {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  border: none;
  padding: 0;
  cursor: pointer;
  background: rgba(26, 31, 40, 0.18);
  transition: all 0.25s ease;
}
.dot-btn:hover {
  background: rgba(26, 31, 40, 0.45);
}
.dot-btn.active {
  width: 24px;
  background: var(--accent);
}

/* 底部悬浮导播栏 */
.dock-zone {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  height: 76px;
  z-index: 30;
  display: flex;
  align-items: flex-end;
  justify-content: center;
  padding-bottom: 14px;
  pointer-events: none;
}
.dock {
  pointer-events: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 14px;
  border-radius: 999px;
  background: rgba(26, 31, 40, 0.9);
  border: 1px solid rgba(255, 255, 255, 0.14);
  backdrop-filter: blur(12px);
  box-shadow: 0 12px 32px rgba(0, 0, 0, 0.25);
  opacity: 0;
  transform: translateY(10px);
  transition: opacity 0.25s ease, transform 0.25s ease;
  font-size: 12px;
  color: #e2e8f0;
}
.dock-zone:hover .dock,
.dock:focus-within,
.dock.pinned {
  opacity: 1;
  transform: translateY(0);
}
.dock-lbl {
  color: #94a3b8;
}
.dock-page {
  font-family: var(--mono);
  min-width: 40px;
  text-align: center;
}
.dock-sep {
  width: 1px;
  height: 15px;
  background: rgba(255, 255, 255, 0.2);
}
.dock-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  background: transparent;
  border: 1px solid rgba(255, 255, 255, 0.18);
  color: #f8fafc;
  padding: 4px 10px;
  border-radius: 999px;
  font-size: 12px;
  cursor: pointer;
  transition: background 0.15s, color 0.15s, border-color 0.15s;
}
.dock-btn:hover {
  background: rgba(255, 255, 255, 0.14);
}
.dock-btn.active {
  background: #f6f2e8;
  color: #1a1f28;
  border-color: #f6f2e8;
  font-weight: 700;
}

/* 动画 */
@keyframes inkReveal {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

.gala-slide-enter-active,
.gala-slide-leave-active {
  transition: opacity 0.24s ease, transform 0.24s ease;
}
.gala-slide-enter-from {
  opacity: 0;
  transform: translateY(10px);
}
.gala-slide-leave-to {
  opacity: 0;
  transform: translateY(-10px);
}

@media (max-width: 900px) {
  .gala-stage {
    padding: 32px 24px 28px;
  }
  .scroll-grid.cols-2 {
    grid-template-columns: 1fr;
  }
  .honor-card {
    grid-template-columns: 48px 42px minmax(0, 1fr) auto;
    gap: 12px;
    padding: 12px 14px;
  }
}
</style>
