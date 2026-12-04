<script setup lang="ts">
// 首页工作台 /：核心指标条 + 活跃比赛进度焦点 + 最近动态 + 紧凑快捷入口
import { computed, onMounted, ref } from 'vue'
import type { Component } from 'vue'
import {
  Activity,
  ArrowRight,
  Award,
  ClipboardList,
  Dices,
  ListOrdered,
  Monitor,
  Settings,
  Trophy,
  Users,
  Wrench,
} from 'lucide-vue-next'
import { useRouter } from 'vue-router'

import { getContest, getSeatAssignments, listContests } from '@/api/contests'
import { listForms } from '@/api/registration'
import { listRooms } from '@/api/rooms'
import { listTools } from '@/api/tools'
import { EmptyState, ErrorState, StatusBadge } from '@/components/common'
import StatCard from '@/components/home/StatCard.vue'
import PageHeader from '@/components/layout/PageHeader.vue'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import type { ContestListItem } from '@/types/contest'
import type { RegistrationForm } from '@/types/registration'
import type { Room } from '@/types/rooms'
import type { ToolManifest } from '@/types/tool'

const router = useRouter()

const loading = ref(true)
const error = ref('')
const contests = ref<ContestListItem[]>([])
const forms = ref<RegistrationForm[]>([])
const rooms = ref<Room[]>([])
const tools = ref<ToolManifest[]>([])

interface SpotlightContest extends ContestListItem {
  assigned_count?: number
  account_count?: number
  seat_total?: number
}

const spotlightContests = ref<SpotlightContest[]>([])

async function load() {
  loading.value = true
  error.value = ''
  try {
    const [contestList, formList, roomList, toolList] = await Promise.all([
      listContests(),
      listForms(),
      listRooms(),
      listTools(),
    ])
    contests.value = contestList
    forms.value = formList
    rooms.value = roomList
    tools.value = toolList

    // 优先展示进行中比赛；若无进行中比赛，则展示筹备中比赛作为办赛焦点
    const active = contestList.filter((c) => c.status === 'running' || c.status === 'preparing').slice(0, 3)
    spotlightContests.value = await Promise.all(
      active.map(async (c) => {
        try {
          const [detail, seats] = await Promise.all([getContest(c.id), getSeatAssignments(c.id)])
          return {
            ...c,
            assigned_count: detail.assigned_count,
            account_count: detail.contest_account_count ?? detail.account_count,
            seat_total: seats.rooms.reduce((sum, r) => sum + r.total_seats, 0),
          }
        } catch {
          return c
        }
      }),
    )
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)

const totalContests = computed(() => contests.value.length)
const runningCount = computed(() => contests.value.filter((c) => c.status === 'running').length)
const preparingCount = computed(() => contests.value.filter((c) => c.status === 'preparing').length)
const totalRegistrations = computed(() =>
  forms.value.reduce((sum, f) => sum + (f.record_count ?? 0), 0),
)
const totalSeats = computed(() => rooms.value.reduce((sum, r) => sum + (r.seat_count ?? 0), 0))
const hasAnyContest = computed(() => contests.value.length > 0)

const recentForms = computed(() =>
  [...forms.value].sort((a, b) => b.updated_at.localeCompare(a.updated_at)).slice(0, 5),
)
const recentContests = computed(() =>
  [...contests.value].sort((a, b) => b.created_at.localeCompare(a.created_at)).slice(0, 5),
)
const recentTools = computed(() => tools.value.slice(0, 5))

const quickLinks: Array<{ to: string; label: string; icon: Component }> = [
  { to: '/registration', label: '报名管理', icon: ClipboardList as Component },
  { to: '/rooms', label: '机房管理', icon: Monitor as Component },
  { to: '/rollcall', label: '滚榜设置', icon: ListOrdered as Component },
  { to: '/lottery', label: '抽奖', icon: Dices as Component },
  { to: '/award', label: '颁奖', icon: Award as Component },
  { to: '/settings/oj', label: 'OJ 配置', icon: Settings as Component },
]

function pct(done: number | undefined, total: number): number {
  if (!total || done === undefined) return 0
  return Math.min(100, Math.round((done / total) * 100))
}
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="工作台" desc="ContestHelper · ACM 校赛办赛助手 — 报名、机房、题目、账号与榜单一站式管理">
      <template #actions>
        <Button variant="outline" size="sm" @click="router.push('/rooms')">
          <Monitor class="size-4" aria-hidden="true" />
          机房管理
        </Button>
        <Button size="sm" @click="router.push('/contests')">
          <Trophy class="size-4" aria-hidden="true" />
          管理比赛
        </Button>
      </template>
    </PageHeader>

    <!-- 加载态 -->
    <div v-if="loading" class="space-y-6" role="status" aria-busy="true" aria-label="正在加载工作台数据">
      <div class="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
        <Skeleton v-for="i in 4" :key="i" class="h-[104px] rounded-lg" />
      </div>
      <Skeleton class="h-36 rounded-lg" />
    </div>

    <!-- 错误态 -->
    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <template v-else>
      <!-- 核心指标条（可点击下钻） -->
      <section aria-label="关键指标">
        <div class="grid grid-cols-2 gap-3 sm:gap-4 lg:grid-cols-4">
          <StatCard
            label="比赛总数"
            :value="totalContests"
            :hint="preparingCount > 0 ? `${preparingCount} 场筹备中` : '查看全部比赛'"
            :icon="Trophy"
            tone="primary"
            to="/contests"
          />
          <StatCard
            label="进行中比赛"
            :value="runningCount"
            :hint="runningCount > 0 ? '正赛运行中' : '当前无运行中比赛'"
            :icon="Activity"
            tone="success"
            to="/contests"
          />
          <StatCard
            label="报名总人数"
            :value="totalRegistrations"
            :hint="`共 ${forms.length} 张报名表`"
            :icon="Users"
            tone="info"
            to="/registration"
          />
          <StatCard
            label="座位总数"
            :value="totalSeats"
            :hint="`共 ${rooms.length} 个机房`"
            :icon="Monitor"
            tone="warning"
            to="/rooms"
          />
        </div>
      </section>

      <!-- 首次使用：引导四步 -->
      <EmptyState
        v-if="!hasAnyContest"
        title="创建你的第一场比赛"
        description="四步完成办赛准备：新建报名表收集选手 → 添加机房与座位 → 创建比赛并分配 → 同步 DOMjudge 榜单。"
        :icon="Trophy"
      >
        <template #action>
          <div class="mt-2 flex flex-wrap items-center justify-center gap-3">
            <Button size="sm" variant="outline" @click="router.push('/registration')">① 新建报名表</Button>
            <ArrowRight class="hidden size-4 text-muted-foreground/50 sm:block" aria-hidden="true" />
            <Button size="sm" variant="outline" @click="router.push('/rooms')">② 添加机房</Button>
            <ArrowRight class="hidden size-4 text-muted-foreground/50 sm:block" aria-hidden="true" />
            <Button size="sm" variant="outline" @click="router.push('/contests')">③ 创建比赛</Button>
            <ArrowRight class="hidden size-4 text-muted-foreground/50 sm:block" aria-hidden="true" />
            <Button size="sm" variant="outline" @click="router.push('/settings/oj')">④ 同步 DOMjudge</Button>
          </div>
        </template>
      </EmptyState>

      <!-- 活跃/筹备比赛焦点（含排座与账号进度） -->
      <section v-if="spotlightContests.length > 0" aria-labelledby="spotlight-heading" class="space-y-3">
        <div class="flex items-center justify-between">
          <h2 id="spotlight-heading" class="text-sm font-semibold text-foreground">
            {{ runningCount > 0 ? '活跃与筹备中比赛' : '筹备中比赛' }}
          </h2>
          <RouterLink
            to="/contests"
            class="inline-flex items-center gap-1 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"
          >
            查看全部
            <ArrowRight class="size-3" aria-hidden="true" />
          </RouterLink>
        </div>

        <ul role="list" class="space-y-3">
          <li
            v-for="contest in spotlightContests"
            :key="contest.id"
            class="flex flex-wrap items-center gap-4 rounded-xl border border-border/80 bg-card p-4 shadow-sm transition-[box-shadow,border-color] duration-200 hover:border-primary/30 hover:shadow-md"
          >
            <span
              class="h-11 w-1 shrink-0 rounded-full"
              :class="contest.status === 'running' ? 'bg-status-running' : 'bg-info'"
              aria-hidden="true"
            />
            <div class="min-w-0 flex-1 space-y-2.5">
              <div class="flex flex-wrap items-center gap-2">
                <RouterLink
                  :to="`/contests/${contest.id}`"
                  class="truncate text-[15px] font-medium text-foreground hover:text-primary hover:underline"
                >
                  {{ contest.name }}
                </RouterLink>
                <StatusBadge :status="contest.status" />
              </div>

              <div class="flex flex-wrap items-center gap-x-6 gap-y-1.5 text-xs text-muted-foreground">
                <span class="tabular-nums">报名 {{ contest.registration_count }} 人</span>

                <div v-if="contest.assigned_count !== undefined" class="flex items-center gap-2">
                  <span class="tabular-nums">
                    座位 {{ contest.assigned_count }}<template v-if="contest.seat_total !== undefined">/{{ contest.seat_total }}</template>
                  </span>
                  <div
                    role="progressbar"
                    :aria-valuenow="pct(contest.assigned_count, contest.seat_total || contest.registration_count)"
                    aria-valuemin="0"
                    aria-valuemax="100"
                    aria-label="座位分配进度"
                    class="h-1.5 w-24 overflow-hidden rounded-full bg-muted"
                  >
                    <div
                      class="h-full rounded-full bg-primary transition-all"
                      :style="{ width: `${pct(contest.assigned_count, contest.seat_total || contest.registration_count)}%` }"
                    />
                  </div>
                </div>

                <div v-if="contest.account_count !== undefined" class="flex items-center gap-2">
                  <span class="tabular-nums">账号 {{ contest.account_count }} 已生成</span>
                  <div
                    role="progressbar"
                    :aria-valuenow="pct(contest.account_count, contest.registration_count)"
                    aria-valuemin="0"
                    aria-valuemax="100"
                    aria-label="账号生成进度"
                    class="h-1.5 w-24 overflow-hidden rounded-full bg-muted"
                  >
                    <div
                      class="h-full rounded-full bg-success transition-all"
                      :style="{ width: `${pct(contest.account_count, contest.registration_count)}%` }"
                    />
                  </div>
                </div>
              </div>
            </div>
            <Button variant="outline" size="sm" @click="router.push(`/contests/${contest.id}`)">
              管理
            </Button>
          </li>
        </ul>
      </section>

      <!-- 最近动态 -->
      <div class="grid gap-4 lg:grid-cols-3">
        <!-- 最近比赛 -->
        <section aria-labelledby="recent-contests-heading" class="min-w-0 overflow-hidden rounded-xl border border-border/80 bg-card shadow-sm">
          <div class="flex items-center justify-between border-b border-border/70 bg-muted/30 px-4 py-3">
            <h2 id="recent-contests-heading" class="text-sm font-semibold text-foreground">最近比赛</h2>
            <RouterLink
              to="/contests"
              class="inline-flex items-center gap-1 text-xs text-muted-foreground transition-colors hover:text-foreground"
            >
              全部 <ArrowRight class="size-3" aria-hidden="true" />
            </RouterLink>
          </div>
          <p v-if="recentContests.length === 0" class="px-4 py-6 text-center text-[13px] text-muted-foreground">
            暂无比赛
          </p>
          <ul v-else role="list" class="divide-y">
            <li v-for="contest in recentContests" :key="contest.id">
              <RouterLink
                :to="`/contests/${contest.id}`"
                class="flex items-center gap-2.5 px-4 py-2.5 transition-colors hover:bg-accent/50"
              >
                <Trophy class="size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
                <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ contest.name }}</span>
                <StatusBadge :status="contest.status" class="shrink-0" />
              </RouterLink>
            </li>
          </ul>
        </section>

        <!-- 最近报名表 -->
        <section aria-labelledby="recent-forms-heading" class="min-w-0 overflow-hidden rounded-xl border border-border/80 bg-card shadow-sm">
          <div class="flex items-center justify-between border-b border-border/70 bg-muted/30 px-4 py-3">
            <h2 id="recent-forms-heading" class="text-sm font-semibold text-foreground">最近报名表</h2>
            <RouterLink
              to="/registration"
              class="inline-flex items-center gap-1 text-xs text-muted-foreground transition-colors hover:text-foreground"
            >
              全部 <ArrowRight class="size-3" aria-hidden="true" />
            </RouterLink>
          </div>
          <p v-if="recentForms.length === 0" class="px-4 py-6 text-center text-[13px] text-muted-foreground">
            暂无报名表
          </p>
          <ul v-else role="list" class="divide-y">
            <li v-for="form in recentForms" :key="form.id">
              <RouterLink
                :to="`/registration/${form.id}`"
                class="flex items-center gap-2.5 px-4 py-2.5 transition-colors hover:bg-accent/50"
              >
                <ClipboardList class="size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
                <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ form.name }}</span>
                <span class="shrink-0 font-mono text-xs tabular-nums text-muted-foreground">
                  {{ form.record_count }} 条
                </span>
              </RouterLink>
            </li>
          </ul>
        </section>

        <!-- 常用工具 -->
        <section aria-labelledby="recent-tools-heading" class="min-w-0 overflow-hidden rounded-xl border border-border/80 bg-card shadow-sm">
          <div class="flex items-center justify-between border-b border-border/70 bg-muted/30 px-4 py-3">
            <h2 id="recent-tools-heading" class="text-sm font-semibold text-foreground">工具中心</h2>
            <RouterLink
              to="/tools"
              class="inline-flex items-center gap-1 text-xs text-muted-foreground transition-colors hover:text-foreground"
            >
              全部 <ArrowRight class="size-3" aria-hidden="true" />
            </RouterLink>
          </div>
          <p v-if="recentTools.length === 0" class="px-4 py-6 text-center text-[13px] text-muted-foreground">
            暂无工具
          </p>
          <ul v-else role="list" class="divide-y">
            <li v-for="tool in recentTools" :key="tool.id">
              <RouterLink
                :to="`/tools/${tool.id}`"
                class="flex items-center gap-2.5 px-4 py-2.5 transition-colors hover:bg-accent/50"
              >
                <Wrench class="size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
                <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ tool.name }}</span>
                <span class="shrink-0 text-xs text-muted-foreground">{{ tool.category }}</span>
              </RouterLink>
            </li>
          </ul>
        </section>
      </div>

      <!-- 快捷入口（紧凑水平操作条，避免过度留白卡片网格） -->
      <section aria-labelledby="quick-links-heading" class="space-y-2.5">
        <h2 id="quick-links-heading" class="text-sm font-semibold text-foreground">快捷入口</h2>
        <div class="flex flex-wrap gap-2.5">
          <RouterLink
            v-for="link in quickLinks"
            :key="link.to"
            :to="link.to"
            class="group inline-flex items-center gap-2 rounded-xl border border-border/80 bg-card px-3.5 py-2.5 text-[13px] font-medium text-foreground shadow-xs transition-[color,background-color,border-color,box-shadow] hover:border-primary/40 hover:bg-primary-soft hover:text-primary hover:shadow-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            <component
              :is="link.icon"
              class="size-4 text-muted-foreground transition-colors group-hover:text-primary"
              aria-hidden="true"
            />
            {{ link.label }}
          </RouterLink>
        </div>
      </section>
    </template>
  </div>
</template>
