<script setup lang="ts">
// 比赛详情 · 选手管理 Tab：一屏总览所有选手的报名信息 + 座位 + 账号 + 推送状态，支持一站式增量加人、受控信息修正、一键增量补齐与快捷调座
import { computed, onMounted, ref, watch } from 'vue'
import {
  Armchair,
  CheckCircle2,
  ExternalLink,
  Loader2,
  Pencil,
  Sparkles,
  Upload,
  UserPlus,
} from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  addContestParticipant,
  getContest,
  getSeatAssignments,
  incrementalSyncContest,
  listContestParticipants,
  manualAssignSeat,
  pushToOj,
  updateContestParticipant,
} from '@/api/contests'
import { EmptyState, SkeletonTable, StatusBadge } from '@/components/common'
import CopyButton from '@/components/common/CopyButton.vue'
import SearchInput from '@/components/registration/SearchInput.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { cn } from '@/lib/utils'
import type {
  AddContestParticipantResult,
  Contest,
  ContestParticipant,
  ContestParticipantsResponse,
  SeatAssignmentsResponse,
} from '@/types/contest'

import VisualSeatPicker from './VisualSeatPicker.vue'

const props = defineProps<{
  contestId: number
  contest: Contest
  active?: boolean
}>()

const emit = defineEmits<{
  updated: [contest?: Contest]
  'switch-tab': [tab: string]
}>()

const loading = ref(true)
const payload = ref<ContestParticipantsResponse | null>(null)
const seatSnapshot = ref<SeatAssignmentsResponse | null>(null)
const search = ref('')
const statusFilter = ref<'all' | 'unseated' | 'missing_account' | 'pending_push' | 'failed' | 'pushed'>('all')
const groupFilter = ref('__all__')

// 一键增量补齐
const syncing = ref(false)
const syncMode = ref('sequential')
const pushing = ref(false)

// 一站式新增选手弹窗
const addOpen = ref(false)
const adding = ref(false)
const addSourceMode = ref<'existing' | 'new'>('existing')
const addSource = ref('')
const addNewSource = ref('')
const addData = ref<Record<string, string>>({})
const addSeatMode = ref<'auto' | 'manual' | 'none'>('auto')
const addAutoMode = ref('sequential')
const addManualSeatId = ref<number | null>(null)
const addGenerateAccount = ref(true)
const addResult = ref<AddContestParticipantResult | null>(null)

// 原地编辑选手弹窗
const editOpen = ref(false)
const editing = ref(false)
const editTarget = ref<ContestParticipant | null>(null)
const editData = ref<Record<string, string>>({})

// 快捷调座弹窗
const seatOpen = ref(false)
const seatSaving = ref(false)
const seatTarget = ref<ContestParticipant | null>(null)
const targetSeatId = ref<number | null>(null)

const isEditable = computed(() => props.contest.status === 'preparing' || props.contest.status === 'running')
const summary = computed(() => payload.value?.summary ?? {
  total: 0,
  seated_count: 0,
  unseated_count: 0,
  account_count: 0,
  missing_account_count: 0,
  pending_push_count: 0,
  pushed_count: 0,
  failed_count: 0,
})
const needsIncrementalSync = computed(
  () => summary.value.unseated_count > 0 || summary.value.missing_account_count > 0,
)
const canQuickPush = computed(
  () => isEditable.value && !!props.contest.oj_config_id && (summary.value.pending_push_count > 0 || summary.value.failed_count > 0),
)

const groupOptions = computed(() => {
  const set = new Set<string>()
  for (const p of payload.value?.participants ?? []) {
    if (p.group) set.add(p.group)
  }
  return [
    { value: '__all__', label: '全部组别' },
    ...[...set].map((g) => ({ value: g, label: g })),
  ]
})

const filteredParticipants = computed(() => {
  const list = payload.value?.participants ?? []
  const q = search.value.trim().toLowerCase()
  return list.filter((p) => {
    if (groupFilter.value !== '__all__' && p.group !== groupFilter.value) return false
    if (statusFilter.value === 'unseated' && p.seat_id !== null) return false
    if (statusFilter.value === 'missing_account' && p.contest_account_id !== null) return false
    if (statusFilter.value === 'pending_push' && p.push_status !== 'pending' && p.push_status !== 'pushing') return false
    if (statusFilter.value === 'failed' && p.push_status !== 'failed') return false
    if (statusFilter.value === 'pushed' && p.push_status !== 'pushed') return false
    if (!q) return true
    const hay = [
      p.display_name,
      p.source,
      p.group,
      p.room_name ?? '',
      p.seat_label ?? '',
      p.username ?? '',
      ...Object.values(p.data ?? {}),
    ]
    return hay.some((v) => v && String(v).toLowerCase().includes(q))
  })
})

const assignableRooms = computed(() =>
  (seatSnapshot.value?.rooms ?? []).filter((r) => r.assignable !== false),
)

async function load(silent = false) {
  if (!silent) loading.value = true
  try {
    const [p, s] = await Promise.all([
      listContestParticipants(props.contestId),
      getSeatAssignments(props.contestId).catch(() => null),
    ])
    payload.value = p
    if (s) seatSnapshot.value = s
  } catch (err) {
    toast.error(`加载选手列表失败：${(err as Error).message}`)
  } finally {
    loading.value = false
  }
}

async function syncParentContest() {
  try {
    const fresh = await getContest(props.contestId)
    emit('updated', fresh)
  } catch {
    /* ignore */
  }
}

onMounted(() => void load())
watch(() => props.active, (isActive) => {
  if (isActive) void load(true)
})

async function handleIncrementalSync() {
  syncing.value = true
  try {
    const res = await incrementalSyncContest(props.contestId, syncMode.value)
    const parts: string[] = []
    if (res.assigned_seats > 0) parts.push(`新排座 ${res.assigned_seats} 人`)
    if (res.generated_accounts > 0) parts.push(`新生成账号 ${res.generated_accounts} 个`)
    if (parts.length > 0) toast.success(`增量补齐完成：${parts.join('，')}`)
    else toast.info('所有选手的座位与账号均已齐备')
    res.warnings?.forEach((w) => toast.warning(w))
    await load(true)
    await syncParentContest()
  } catch (err) {
    toast.error(`增量补齐失败：${(err as Error).message}`)
  } finally {
    syncing.value = false
  }
}

async function handleQuickPush() {
  pushing.value = true
  try {
    await pushToOj(props.contestId, 'all', false)
    toast.success('已启动增量推送任务，正在同步新增/变更账号到 OJ')
    emit('switch-tab', 'accounts')
  } catch (err) {
    toast.error(`启动推送失败：${(err as Error).message}`)
  } finally {
    pushing.value = false
  }
}

function openAddDialog() {
  const sources = payload.value?.sources ?? []
  addSourceMode.value = sources.length > 0 ? 'existing' : 'new'
  addSource.value = sources[0] ?? ''
  addNewSource.value = ''
  addData.value = {}
  addSeatMode.value = assignableRooms.value.length > 0 ? 'auto' : 'none'
  addAutoMode.value = 'sequential'
  addManualSeatId.value = null
  addGenerateAccount.value = true
  addResult.value = null
  addOpen.value = true
  // 打开弹窗时顺手刷新一次最新座位快照，确保可视化选座图实时准确
  void getSeatAssignments(props.contestId).then((s) => { seatSnapshot.value = s }).catch(() => {})
}

async function submitAddParticipant() {
  const src = addSourceMode.value === 'new' ? addNewSource.value.trim() : addSource.value
  if (!src) {
    toast.error('请选择或输入来源名称')
    return
  }
  if (addSeatMode.value === 'manual' && addManualSeatId.value == null) {
    toast.error('请在机房平面图中点击选择一个空座')
    return
  }
  adding.value = true
  try {
    const data: Record<string, unknown> = {}
    for (const f of payload.value?.fields ?? []) {
      data[f.key] = addData.value[f.key] ?? ''
    }
    const res = await addContestParticipant(props.contestId, {
      source: src,
      data,
      seat_mode: addSeatMode.value,
      seat_id: addSeatMode.value === 'manual' ? addManualSeatId.value : null,
      auto_mode: addAutoMode.value,
      generate_account: addGenerateAccount.value,
    })
    addResult.value = res
    res.warnings?.forEach((w) => toast.warning(w))
    toast.success(`已添加选手「${res.display_name}」`)
    await load(true)
    await syncParentContest()
  } catch (err) {
    toast.error(`添加失败：${(err as Error).message}`)
  } finally {
    adding.value = false
  }
}

function openEditDialog(p: ContestParticipant) {
  editTarget.value = p
  const copy: Record<string, string> = {}
  for (const f of payload.value?.fields ?? []) {
    copy[f.key] = p.data?.[f.key] == null ? '' : String(p.data[f.key])
  }
  editData.value = copy
  editOpen.value = true
}

async function submitEditParticipant() {
  if (!editTarget.value) return
  editing.value = true
  try {
    const res = await updateContestParticipant(props.contestId, editTarget.value.registration_id, editData.value)
    const hint = res.accounts_marked_pending > 0
      ? `（已将 ${res.accounts_marked_pending} 个账号标为待同步 OJ）`
      : ''
    toast.success(`选手信息已更新${hint}`)
    editOpen.value = false
    await load(true)
    await syncParentContest()
  } catch (err) {
    toast.error(`更新失败：${(err as Error).message}`)
  } finally {
    editing.value = false
  }
}

function openQuickSeatDialog(p: ContestParticipant) {
  seatTarget.value = p
  targetSeatId.value = null
  seatOpen.value = true
  void getSeatAssignments(props.contestId).then((s) => { seatSnapshot.value = s }).catch(() => {})
}

async function submitQuickSeat() {
  if (!seatTarget.value || targetSeatId.value == null) return
  seatSaving.value = true
  try {
    const res = await manualAssignSeat(props.contestId, {
      registration_id: seatTarget.value.registration_id,
      seat_id: targetSeatId.value,
      swap_if_occupied: seatTarget.value.seat_id != null,
    })
    const hint = res.accounts_marked_pending > 0
      ? `（${res.accounts_marked_pending} 个已推送账号已标为待同步 OJ）`
      : ''
    toast.success(`${res.action === 'swapped' ? '互换座位' : res.action === 'moved' ? '移座' : '落座'}成功${hint}`)
    seatOpen.value = false
    await load(true)
    await syncParentContest()
  } catch (err) {
    toast.error(`调座失败：${(err as Error).message}`)
  } finally {
    seatSaving.value = false
  }
}
</script>

<template>
  <div class="flex h-full flex-col gap-4">
    <!-- 状态总览胶囊（可点击作为快捷筛选） -->
    <div class="flex shrink-0 flex-wrap items-center gap-2">
      <button
        type="button"
        :class="cn('rounded-full border px-3 py-1 text-xs font-medium transition-colors', statusFilter === 'all' ? 'border-primary bg-primary text-primary-foreground' : 'bg-card text-muted-foreground hover:text-foreground')"
        @click="statusFilter = 'all'"
      >
        全部 {{ summary.total }}
      </button>
      <button
        type="button"
        :class="cn('rounded-full border px-3 py-1 text-xs font-medium transition-colors', statusFilter === 'unseated' ? 'border-amber-500 bg-amber-500 text-white' : summary.unseated_count > 0 ? 'border-amber-500/40 bg-amber-500/10 text-amber-700 dark:text-amber-300' : 'bg-card text-muted-foreground')"
        @click="statusFilter = statusFilter === 'unseated' ? 'all' : 'unseated'"
      >
        未排座 {{ summary.unseated_count }}
      </button>
      <button
        type="button"
        :class="cn('rounded-full border px-3 py-1 text-xs font-medium transition-colors', statusFilter === 'missing_account' ? 'border-sky-500 bg-sky-500 text-white' : summary.missing_account_count > 0 ? 'border-sky-500/40 bg-sky-500/10 text-sky-700 dark:text-sky-300' : 'bg-card text-muted-foreground')"
        @click="statusFilter = statusFilter === 'missing_account' ? 'all' : 'missing_account'"
      >
        未生账号 {{ summary.missing_account_count }}
      </button>
      <button
        type="button"
        :class="cn('rounded-full border px-3 py-1 text-xs font-medium transition-colors', statusFilter === 'pending_push' ? 'border-primary bg-primary text-primary-foreground' : summary.pending_push_count > 0 ? 'border-primary/40 bg-primary/10 text-primary' : 'bg-card text-muted-foreground')"
        @click="statusFilter = statusFilter === 'pending_push' ? 'all' : 'pending_push'"
      >
        待推送 OJ {{ summary.pending_push_count }}
      </button>
      <button
        v-if="summary.failed_count > 0"
        type="button"
        :class="cn('rounded-full border px-3 py-1 text-xs font-medium transition-colors', statusFilter === 'failed' ? 'border-destructive bg-destructive text-destructive-foreground' : 'border-destructive/40 bg-destructive/10 text-destructive')"
        @click="statusFilter = statusFilter === 'failed' ? 'all' : 'failed'"
      >
        推送失败 {{ summary.failed_count }}
      </button>
      <button
        type="button"
        :class="cn('rounded-full border px-3 py-1 text-xs font-medium transition-colors', statusFilter === 'pushed' ? 'border-emerald-600 bg-emerald-600 text-white' : 'bg-card text-muted-foreground hover:text-foreground')"
        @click="statusFilter = statusFilter === 'pushed' ? 'all' : 'pushed'"
      >
        已推送 {{ summary.pushed_count }}
      </button>

      <RouterLink
        v-if="payload"
        :to="`/registration/${payload.form_id}`"
        class="ml-auto inline-flex items-center gap-1 text-xs text-muted-foreground hover:text-foreground hover:underline"
      >
        报名表「{{ payload.form_name }}」
        <ExternalLink class="size-3" />
      </RouterLink>
    </div>

    <!-- 工具栏 -->
    <div class="flex shrink-0 flex-wrap items-center gap-2.5">
      <Button v-if="isEditable" @click="openAddDialog">
        <UserPlus class="size-4" />
        新增选手
      </Button>

      <template v-if="isEditable && needsIncrementalSync">
        <Select
          v-model="syncMode"
          :options="[
            { value: 'sequential', label: '补座：顺序' },
            { value: 'random', label: '补座：随机' },
            { value: 'row_spaced', label: '补座：同排间隔' },
            { value: 'grid_spaced', label: '补座：棋盘间隔' },
          ]"
          trigger-class="w-36"
        />
        <Button variant="secondary" :disabled="syncing" @click="handleIncrementalSync">
          <Loader2 v-if="syncing" class="size-4 animate-spin" />
          <Sparkles v-else class="size-4" />
          {{ syncing ? '补齐中...' : '一键增量补齐' }}
        </Button>
      </template>

      <Button
        v-if="canQuickPush"
        variant="outline"
        :disabled="pushing"
        @click="handleQuickPush"
      >
        <Loader2 v-if="pushing" class="size-4 animate-spin" />
        <Upload v-else class="size-4" />
        增量推送到 OJ（{{ summary.pending_push_count + summary.failed_count }}）
      </Button>

      <div class="ml-auto flex flex-wrap items-center gap-2">
        <Select
          v-if="groupOptions.length > 1"
          v-model="groupFilter"
          :options="groupOptions"
          trigger-class="w-32"
        />
        <SearchInput v-model="search" placeholder="搜索姓名/学校/账号/座位..." class="w-56" />
      </div>
    </div>

    <!-- 统一选手表 -->
    <SkeletonTable v-if="loading" :rows="6" />
    <EmptyState
      v-else-if="filteredParticipants.length === 0"
      title="暂无匹配的选手"
      :description="summary.total === 0 ? '点击「新增选手」或前往关联报名表批量导入选手。' : '尝试调整筛选条件或清空搜索关键词。'"
    />
    <div v-else class="min-h-0 flex-1 overflow-auto rounded-lg border bg-card">
      <table class="w-full text-[13px]">
        <thead class="sticky top-0 z-10 bg-muted/85 backdrop-blur-xs">
          <tr class="border-b">
            <th scope="col" class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">选手</th>
            <th scope="col" class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">组别 / 来源</th>
            <th scope="col" class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">机房 / 座位</th>
            <th scope="col" class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">正赛账号</th>
            <th scope="col" class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">OJ 状态</th>
            <th scope="col" v-if="isEditable" class="w-36 px-3 py-2.5 text-right text-xs font-medium text-muted-foreground">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="p in filteredParticipants"
            :key="p.registration_id"
            class="border-b transition-colors last:border-0 hover:bg-muted/35"
          >
            <td class="px-3 py-2">
              <div class="font-medium">{{ p.display_name || `选手 #${p.registration_id}` }}</div>
              <div v-if="p.data?.['学号'] || p.data?.['student_id']" class="font-mono text-[11px] text-muted-foreground">
                {{ p.data?.['学号'] || p.data?.['student_id'] }}
              </div>
            </td>
            <td class="px-3 py-2">
              <div class="flex flex-wrap items-center gap-1">
                <span v-if="p.group" class="rounded bg-muted px-1.5 py-0.5 text-xs">{{ p.group }}</span>
                <Badge v-if="p.starred" variant="warning" class="px-1.5 py-0 text-[10px]">打星</Badge>
              </div>
              <div v-if="p.source" class="mt-0.5 text-[11px] text-muted-foreground">{{ p.source }}</div>
            </td>
            <td class="px-3 py-2">
              <div v-if="p.seat_label" class="flex items-center gap-1.5">
                <span class="text-xs text-muted-foreground">{{ p.room_name }}</span>
                <span class="rounded bg-muted px-1.5 py-0.5 font-mono text-xs font-semibold">#{{ p.seat_label }}</span>
              </div>
              <span v-else class="text-xs text-amber-600 dark:text-amber-400">未排座</span>
            </td>
            <td class="px-3 py-2">
              <div v-if="p.username" class="space-y-0.5">
                <div class="inline-flex items-center gap-1 font-mono text-xs">
                  <span>{{ p.username }}</span>
                  <CopyButton :value="p.username" label="账号" />
                </div>
                <div v-if="p.password" class="flex items-center gap-1 font-mono text-[11px] text-muted-foreground">
                  <span>{{ p.password }}</span>
                  <CopyButton :value="p.password" label="密码" />
                </div>
              </div>
              <span v-else class="text-xs text-muted-foreground">未生成</span>
            </td>
            <td class="px-3 py-2">
              <div v-if="p.push_status" class="space-y-0.5">
                <StatusBadge :status="p.push_status" />
                <p v-if="p.push_status === 'pending' && p.pushed_at" class="text-[11px] text-muted-foreground">
                  变更待同步
                </p>
                <p
                  v-if="p.push_status === 'failed' && p.push_error"
                  class="max-w-44 truncate text-[11px] text-destructive"
                  :title="p.push_error"
                >
                  {{ p.push_error }}
                </p>
              </div>
              <span v-else class="text-xs text-muted-foreground">—</span>
            </td>
            <td v-if="isEditable" class="px-3 py-1.5 text-right">
              <div class="inline-flex items-center gap-1">
                <Button variant="ghost" size="sm" class="h-7 px-2 text-xs" @click="openEditDialog(p)">
                  <Pencil class="size-3.5" />
                  编辑
                </Button>
                <Button
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs"
                  :disabled="assignableRooms.length === 0"
                  @click="openQuickSeatDialog(p)"
                >
                  <Armchair class="size-3.5" />
                  {{ p.seat_label ? '调座' : '选座' }}
                </Button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- ── 一站式新增选手弹窗 ── -->
    <Dialog v-model:open="addOpen">
      <DialogContent :class="cn('max-h-[90vh] overflow-y-auto transition-[max-width]', addSeatMode === 'manual' && !addResult ? 'max-w-2xl' : 'max-w-lg')">
        <DialogHeader>
          <DialogTitle>新增比赛选手</DialogTitle>
          <DialogDescription>
            支持赛前与赛中现场临时增补，一步完成录入报名、排座与增量生成账号。
          </DialogDescription>
        </DialogHeader>

        <!-- 创建成功回执卡（可直接把账号密码与座位给迟到选手） -->
        <div v-if="addResult" class="space-y-4 py-2">
          <div class="rounded-lg border border-emerald-500/40 bg-emerald-500/10 p-4 text-sm">
            <div class="flex items-center gap-2 font-semibold text-emerald-700 dark:text-emerald-300">
              <CheckCircle2 class="size-4" />
              选手「{{ addResult.display_name }}」已加入本场比赛
            </div>
            <dl class="mt-3 grid grid-cols-2 gap-y-2 text-xs">
              <dt class="text-muted-foreground">机房 / 座位</dt>
              <dd class="font-mono font-medium">
                {{ addResult.seat_label ? `${addResult.room_name} #${addResult.seat_label}` : '未分配' }}
              </dd>
              <dt class="text-muted-foreground">正赛账号</dt>
              <dd class="inline-flex items-center gap-1 font-mono font-medium">
                <span>{{ addResult.username || '未生成' }}</span>
                <CopyButton v-if="addResult.username" :value="addResult.username" label="账号" />
              </dd>
              <dt class="text-muted-foreground">正赛密码</dt>
              <dd class="inline-flex items-center gap-1 font-mono font-medium">
                <span>{{ addResult.password || '—' }}</span>
                <CopyButton v-if="addResult.password" :value="addResult.password" label="密码" />
              </dd>
            </dl>
            <p v-if="addResult.username" class="mt-3 text-[11px] text-muted-foreground">
              新账号已标记为待推送，点击上方「增量推送到 OJ」即可生效。
            </p>
          </div>
          <DialogFooter>
            <Button variant="outline" @click="openAddDialog">继续添加下一位</Button>
            <Button @click="addOpen = false">完成</Button>
          </DialogFooter>
        </div>

        <div v-else class="space-y-4 py-2">
          <!-- 来源选择 -->
          <div class="space-y-1.5">
            <Label>数据来源 *</Label>
            <div class="flex gap-2 text-xs">
              <button
                type="button"
                class="rounded px-2.5 py-1 transition-colors"
                :class="addSourceMode === 'existing' ? 'bg-muted font-medium text-foreground' : 'text-muted-foreground hover:text-foreground'"
                @click="addSourceMode = 'existing'"
              >
                选择已有来源
              </button>
              <button
                type="button"
                class="rounded px-2.5 py-1 transition-colors"
                :class="addSourceMode === 'new' ? 'bg-muted font-medium text-foreground' : 'text-muted-foreground hover:text-foreground'"
                @click="addSourceMode = 'new'"
              >
                新建来源
              </button>
            </div>
            <Select
              v-if="addSourceMode === 'existing'"
              v-model="addSource"
              :options="(payload?.sources ?? []).map((s) => ({
                value: s,
                label: payload?.source_groups?.[s] ? `${s}（${payload.source_groups[s]}）` : s,
              }))"
              placeholder="选择已有来源"
            />
            <Input v-else v-model="addNewSource" placeholder="输入来源名称（如：现场补录）" />
          </div>

          <!-- 报名字段 -->
          <div class="grid gap-3 sm:grid-cols-2">
            <div v-for="field in payload?.fields ?? []" :key="field.key" class="space-y-1">
              <Label>
                {{ field.label }}
                <span v-if="field.required" class="ml-0.5 text-destructive">*</span>
              </Label>
              <Input v-model="addData[field.key]" :placeholder="field.label" />
            </div>
          </div>

          <!-- 落座方式 -->
          <div class="space-y-2 rounded-md border bg-muted/25 p-3">
            <Label class="text-xs font-semibold">座位处理</Label>
            <div class="flex flex-wrap gap-3 text-xs">
              <label class="inline-flex cursor-pointer items-center gap-1.5">
                <input v-model="addSeatMode" type="radio" value="auto" class="accent-primary" />
                <span>自动增量排座</span>
              </label>
              <label class="inline-flex cursor-pointer items-center gap-1.5">
                <input v-model="addSeatMode" type="radio" value="manual" class="accent-primary" :disabled="assignableRooms.length === 0" />
                <span>手动指定空座</span>
              </label>
              <label class="inline-flex cursor-pointer items-center gap-1.5">
                <input v-model="addSeatMode" type="radio" value="none" class="accent-primary" />
                <span>暂不排座</span>
              </label>
            </div>
            <Select
              v-if="addSeatMode === 'auto'"
              v-model="addAutoMode"
              :options="[
                { value: 'sequential', label: '顺序分配' },
                { value: 'random', label: '随机分配' },
                { value: 'row_spaced', label: '同排间隔（左右不相邻）' },
                { value: 'grid_spaced', label: '棋盘间隔（前后左右不相邻）' },
              ]"
            />
            <VisualSeatPicker
              v-if="addSeatMode === 'manual'"
              v-model="addManualSeatId"
              :rooms="seatSnapshot?.rooms ?? []"
              :allow-swap="false"
            />
            <label class="flex cursor-pointer items-center gap-2 pt-1 text-xs">
              <Checkbox
                :model-value="addGenerateAccount"
                @update:model-value="(v: boolean | 'indeterminate') => (addGenerateAccount = v === true)"
              />
              <span>立即生成增量账号（顺延编号，老选手账号不变）</span>
            </label>
          </div>

          <DialogFooter>
            <Button variant="outline" @click="addOpen = false">取消</Button>
            <Button :disabled="adding" @click="submitAddParticipant">
              <Loader2 v-if="adding" class="size-4 animate-spin" />
              {{ adding ? '提交中...' : '确认添加' }}
            </Button>
          </DialogFooter>
        </div>
      </DialogContent>
    </Dialog>

    <!-- ── 原地编辑选手信息弹窗 ── -->
    <Dialog v-model:open="editOpen">
      <DialogContent class="max-w-md">
        <DialogHeader>
          <DialogTitle>编辑选手信息</DialogTitle>
          <DialogDescription>
            修改姓名或学校后，已生成的账号将自动更新显示名并标记为待同步 OJ。
          </DialogDescription>
        </DialogHeader>
        <div class="space-y-3 py-2">
          <div v-for="field in payload?.fields ?? []" :key="field.key" class="space-y-1">
            <Label>
              {{ field.label }}
              <span v-if="field.required" class="ml-0.5 text-destructive">*</span>
            </Label>
            <Input v-model="editData[field.key]" :placeholder="field.label" />
          </div>
        </div>
        <DialogFooter>
          <Button variant="outline" @click="editOpen = false">取消</Button>
          <Button :disabled="editing" @click="submitEditParticipant">
            {{ editing ? '保存中...' : '保存修改' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- ── 快捷指定/调整座位弹窗（可视化 2D 选座） ── -->
    <Dialog v-model:open="seatOpen">
      <DialogContent class="max-h-[90vh] max-w-2xl overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ seatTarget?.seat_label ? '调整座位' : '手动指定空座' }}</DialogTitle>
          <DialogDescription>
            选手：{{ seatTarget?.display_name }}
            <span v-if="seatTarget?.seat_label">（当前：{{ seatTarget.room_name }} #{{ seatTarget.seat_label }}）</span>
          </DialogDescription>
        </DialogHeader>
        <div class="space-y-3 py-2">
          <VisualSeatPicker
            v-model="targetSeatId"
            :rooms="seatSnapshot?.rooms ?? []"
            :initial-room-id="seatTarget?.room_id ?? null"
            :allow-swap="seatTarget?.seat_id != null"
            :current-registration-id="seatTarget?.registration_id ?? null"
            :disabled="seatSaving"
          />
          <button
            type="button"
            class="text-xs text-primary hover:underline"
            @click="seatOpen = false; emit('switch-tab', 'seats')"
          >
            切换到「座位分配」全屏平面图 →
          </button>
        </div>
        <DialogFooter>
          <Button variant="outline" @click="seatOpen = false">取消</Button>
          <Button :disabled="targetSeatId == null || seatSaving" @click="submitQuickSeat">
            {{ seatSaving ? '保存中...' : '确认' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>
