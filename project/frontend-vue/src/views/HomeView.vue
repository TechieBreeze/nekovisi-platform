<script setup lang="ts">
// 首页仪表盘 /（05 §1）：统计条 + 进行中比赛卡 + 最近动态 + 快捷入口
// 首次使用（无任何比赛）→ 引导四步空态。
import { computed, onMounted, ref } from 'vue'
import {
  ArrowRight,
  Award,
  ClipboardList,
  Dices,
  Monitor,
  Settings,
  Trophy,
  Users,
  Wrench,
} from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import type { Component } from 'vue'

import { getContest, getSeatAssignments, listContests } from '@/api/contests'
import { listForms } from '@/api/registration'
import { listRooms } from '@/api/rooms'
import { listTools } from '@/api/tools'
import StatCard from '@/components/home/StatCard.vue'
import { EmptyState, ErrorState, StatusBadge } from '@/components/common'
import { Skeleton } from '@/components/ui/skeleton'
import { Button } from '@/components/ui/button'
import type { ContestListItem } from '@/types/contest'
import type { RegistrationForm } from '@/types/registration'
import type { Room } from '@/types/rooms'
import type { ToolManifest } from '@/types/tool'

const router = useRouter()

// ─── 数据加载（并行） ──────────────────────────────────────────
const loading = ref(true)
const error = ref('')
const contests = ref<ContestListItem[]>([])
const forms = ref<RegistrationForm[]>([])
const rooms = ref<Room[]>([])
const tools = ref<ToolManifest[]>([])

interface RunningContest extends ContestListItem {
  assigned_count?: number
  account_count?: number
  seat_total?: number
}

const runningContests = ref<RunningContest[]>([])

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

    // 进行中比赛：并行补充座位/账号进度（失败降级）
    const running = contestList.filter((c) => c.status === 'running')
    runningContests.value = await Promise.all(
      running.map(async (c) => {
        try {
          const [detail, seats] = await Promise.all([getContest(c.id), getSeatAssignments(c.id)])
          return {
            ...c,
            assigned_count: detail.assigned_count,
            account_count: detail.account_count,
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

// ─── 统计 ──────────────────────────────────────────────────────
const totalContests = computed(() => contests.value.length)
const runningCount = computed(() => contests.value.filter((c) => c.status === 'running').length)
const totalRegistrations = computed(() =>
  forms.value.reduce((sum, f) => sum + (f.record_count ?? 0), 0),
)
const totalSeats = computed(() => rooms.value.reduce((sum, r) => sum + (r.seat_count ?? 0), 0))

const hasAnyContest = computed(() => contests.value.length > 0)

// ─── 最近动态 ──────────────────────────────────────────────────
const recentForms = computed(() =>
  [...forms.value].sort((a, b) => b.updated_at.localeCompare(a.updated_at)).slice(0, 5),
)
const recentContests = computed(() =>
  [...contests.value].sort((a, b) => b.created_at.localeCompare(a.created_at)).slice(0, 5),
)
/** 工具无「最近使用」数据源，取列表前 5（有意差异，见功能对照） */
const recentTools = computed(() => tools.value.slice(0, 5))

// ─── 快捷入口 ──────────────────────────────────────────────────
const quickLinks: Array<{ to: string; label: string; icon: Component }> = [
  { to: '/registration', label: '报名管理', icon: ClipboardList as Component },
  { to: '/rooms', label: '机房管理', icon: Monitor as Component },
  { to: '/tools', label: '工具中心', icon: Wrench as Component },
  { to: '/lottery', label: '抽奖', icon: Dices as Component },
  { to: '/award', label: '颁奖', icon: Award as Component },
  { to: '/settings/oj', label: 'OJ 配置', icon: Settings as Component },
]
</script>

<template>
  <div class="space-y-6">
    <!-- 品牌区 -->
    <div>
      <h1 class="text-3xl font-semibold tracking-tight text-foreground">ContestHelper</h1>
      <p class="mt-1 text-sm text-muted-foreground">ACM 校赛办赛助手 — 报名、机房、比赛、榜单一站式管理</p>
    </div>

    <!-- 加载态 -->
    <div v-if="loading" class="space-y-6">
      <div class="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Skeleton v-for="i in 4" :key="i" class="h-[104px] rounded-lg" />
      </div>
      <Skeleton class="h-40 rounded-lg" />
    </div>

    <!-- 错误态 -->
    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <template v-else>
      <!-- 统计条 -->
      <div class="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <StatCard label="比赛总数" :value="totalContests" :icon="Trophy" />
        <StatCard label="进行中" :value="runningCount" :icon="Trophy" />
        <StatCard label="报名总人数" :value="totalRegistrations" :icon="Users" />
        <StatCard label="座位总数" :value="totalSeats" :icon="Monitor" />
      </div>

      <!-- 首次使用：引导四步 -->
      <EmptyState
        v-if="!hasAnyContest"
        title="创建你的第一场比赛"
        description="四步完成办赛准备：新建报名表收集选手 → 添加机房与座位 → 创建比赛并分配 → 同步 DOMjudge 榜单。"
        :icon="Trophy"
      >
        <template #action>
          <div class="mt-2 flex flex-wrap items-center justify-center gap-3">
            <div class="flex flex-col items-center gap-1.5">
              <Button size="sm" variant="outline" @click="router.push('/registration')">① 新建报名表</Button>
              <span class="text-[11px] text-muted-foreground">收集选手信息</span>
            </div>
            <ArrowRight class="size-4 text-muted-foreground/50" />
            <div class="flex flex-col items-center gap-1.5">
              <Button size="sm" variant="outline" @click="router.push('/rooms')">② 添加机房</Button>
              <span class="text-[11px] text-muted-foreground">批量生成座位</span>
            </div>
            <ArrowRight class="size-4 text-muted-foreground/50" />
            <div class="flex flex-col items-center gap-1.5">
              <Button size="sm" variant="outline" @click="router.push('/contests')">③ 创建比赛</Button>
              <span class="text-[11px] text-muted-foreground">关联报名表与机房</span>
            </div>
            <ArrowRight class="size-4 text-muted-foreground/50" />
            <div class="flex flex-col items-center gap-1.5">
              <Button size="sm" variant="outline" @click="router.push('/settings/oj')">④ 同步 DOMjudge</Button>
              <span class="text-[11px] text-muted-foreground">配置 OJ 实例</span>
            </div>
          </div>
        </template>
      </EmptyState>

      <!-- 进行中比赛卡（首页主视觉焦点） -->
      <div v-if="runningContests.length > 0" class="space-y-3">
        <h2 class="text-sm font-semibold text-foreground">进行中比赛</h2>
        <div
          v-for="contest in runningContests"
          :key="contest.id"
          class="flex flex-wrap items-center gap-4 rounded-lg border bg-card p-5 transition-colors hover:border-primary/40"
        >
          <!-- 左侧绿色竖条（语义色强调） -->
          <span class="h-12 w-1 shrink-0 rounded-full bg-status-running" />
          <div class="min-w-0 flex-1">
            <div class="flex items-center gap-2">
              <span class="truncate font-medium text-foreground">{{ contest.name }}</span>
              <StatusBadge status="running" />
            </div>
            <div class="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-[13px] text-muted-foreground">
              <span>{{ contest.registration_count }} 人报名</span>
              <span v-if="contest.assigned_count !== undefined">
                座位 {{ contest.assigned_count }}<template v-if="contest.seat_total !== undefined">/{{ contest.seat_total }}</template>
              </span>
              <span v-if="contest.account_count !== undefined">账号 {{ contest.account_count }} 已生成</span>
            </div>
          </div>
          <Button variant="outline" size="sm" @click="router.push(`/contests/${contest.id}`)">管理</Button>
        </div>
      </div>

      <!-- 最近动态 -->
      <div class="grid gap-6 lg:grid-cols-3">
        <!-- 最近报名表 -->
        <section class="rounded-lg border bg-card">
          <div class="flex items-center justify-between border-b px-4 py-2.5">
            <span class="text-sm font-medium">最近报名表</span>
            <Button variant="ghost" size="sm" class="h-6 text-xs text-muted-foreground" @click="router.push('/registration')">
              全部 <ArrowRight class="size-3" />
            </Button>
          </div>
          <div v-if="recentForms.length === 0" class="px-4 py-6 text-center text-[13px] text-muted-foreground">
            暂无报名表
          </div>
          <div v-else class="divide-y">
            <button
              v-for="form in recentForms"
              :key="form.id"
              type="button"
              class="flex w-full items-center gap-2 px-4 py-2.5 text-left transition-colors hover:bg-muted/40"
              @click="router.push(`/registration/${form.id}`)"
            >
              <ClipboardList class="size-4 shrink-0 text-muted-foreground" />
              <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ form.name }}</span>
              <span class="shrink-0 text-xs text-muted-foreground">{{ form.record_count }} 条</span>
            </button>
          </div>
        </section>

        <!-- 最近比赛 -->
        <section class="rounded-lg border bg-card">
          <div class="flex items-center justify-between border-b px-4 py-2.5">
            <span class="text-sm font-medium">最近比赛</span>
            <Button variant="ghost" size="sm" class="h-6 text-xs text-muted-foreground" @click="router.push('/contests')">
              全部 <ArrowRight class="size-3" />
            </Button>
          </div>
          <div v-if="recentContests.length === 0" class="px-4 py-6 text-center text-[13px] text-muted-foreground">
            暂无比赛
          </div>
          <div v-else class="divide-y">
            <button
              v-for="contest in recentContests"
              :key="contest.id"
              type="button"
              class="flex w-full items-center gap-2 px-4 py-2.5 text-left transition-colors hover:bg-muted/40"
              @click="router.push(`/contests/${contest.id}`)"
            >
              <Trophy class="size-4 shrink-0 text-muted-foreground" />
              <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ contest.name }}</span>
              <StatusBadge :status="contest.status" class="shrink-0" />
            </button>
          </div>
        </section>

        <!-- 工具（最近工具：无使用记录数据源，展示列表前 5，有意差异） -->
        <section class="rounded-lg border bg-card">
          <div class="flex items-center justify-between border-b px-4 py-2.5">
            <span class="text-sm font-medium">工具</span>
            <Button variant="ghost" size="sm" class="h-6 text-xs text-muted-foreground" @click="router.push('/tools')">
              全部 <ArrowRight class="size-3" />
            </Button>
          </div>
          <div v-if="recentTools.length === 0" class="px-4 py-6 text-center text-[13px] text-muted-foreground">
            暂无工具
          </div>
          <div v-else class="divide-y">
            <button
              v-for="tool in recentTools"
              :key="tool.id"
              type="button"
              class="flex w-full items-center gap-2 px-4 py-2.5 text-left transition-colors hover:bg-muted/40"
              @click="router.push(`/tools/${tool.id}`)"
            >
              <Wrench class="size-4 shrink-0 text-muted-foreground" />
              <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ tool.name }}</span>
              <span class="shrink-0 text-xs text-muted-foreground">{{ tool.category }}</span>
            </button>
          </div>
        </section>
      </div>

      <!-- 快捷入口 -->
      <section>
        <h2 class="mb-3 text-sm font-semibold text-foreground">快捷入口</h2>
        <div class="grid gap-3 sm:grid-cols-3 lg:grid-cols-6">
          <button
            v-for="link in quickLinks"
            :key="link.to"
            type="button"
            class="flex flex-col items-center gap-2 rounded-lg border bg-card px-3 py-4 text-[13px] font-medium text-foreground transition-colors hover:border-primary/40 hover:bg-accent/40"
            @click="router.push(link.to)"
          >
            <component :is="link.icon" class="size-5 text-muted-foreground" />
            {{ link.label }}
          </button>
        </div>
      </section>
    </template>
  </div>
</template>
