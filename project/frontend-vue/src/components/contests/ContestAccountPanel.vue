<script setup lang="ts">
// 比赛详情 · 账号 Tab（05 §8.4 ContestAccountPanel）[核心]
// 阶段化流程：生成 → 预览 → 推送（AsyncTaskBar 轮询）→ 核验；未达步骤禁用
import { computed, h, onBeforeUnmount, onMounted, ref } from 'vue'
import { CheckCircle2, Circle, KeyRound, Loader2, ShieldCheck, Upload } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  generateAccounts,
  getContestAccounts,
  getPushStatus,
  pushToOj,
  verifyPush,
  fixPush,
} from '@/api/contests'
import { AsyncTaskBar, DataTable, EmptyState, StatusBadge } from '@/components/common'
import type { DataColumn } from '@/components/common'
import CopyButton from '@/components/common/CopyButton.vue'
import SearchInput from '@/components/registration/SearchInput.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { cn } from '@/lib/utils'
import type {
  AccountType,
  Contest,
  ContestAccount,
  PushTaskStatus,
  VerifyPushResult,
} from '@/types/contest'

const props = defineProps<{
  contestId: number
  contest: Contest
}>()

const emit = defineEmits<{
  updated: []
}>()

// ── 阶段化流程 ──
type StepKey = 'generate' | 'preview' | 'push' | 'verify'
const STEPS: Array<{ key: StepKey; label: string }> = [
  { key: 'generate', label: '生成' },
  { key: 'preview', label: '预览' },
  { key: 'push', label: '推送' },
  { key: 'verify', label: '核验' },
]
const activeStep = ref<StepKey>('generate')
/** 已到达的最大步骤（1-4），未达步骤禁用 */
const maxStep = ref(1)
const stepIndex = (k: StepKey) => STEPS.findIndex((s) => s.key === k) + 1

// ── 数据 ──
const accounts = ref<ContestAccount[]>([])
const loading = ref(true)
const viewType = ref<AccountType>('contest')
const filter = ref('')
const generateOpen = ref(false)
const passwordLength = ref(String(props.contest.password_length || 10))
const generating = ref(false)
const pushing = ref(false)
const pushTask = ref<PushTaskStatus | null>(null)
const verifyResult = ref<VerifyPushResult | null>(null)
const verifyOpen = ref(false)
const verifying = ref(false)

let pushPollTimer: ReturnType<typeof setInterval> | undefined
let prevPushStatus: string | undefined

const isReadonly = computed(() => props.contest.status === 'finished' || props.contest.status === 'archived')
const canPush = computed(() => !!props.contest.oj_config_id && !isReadonly.value)
const isPushRunning = computed(() => pushTask.value?.status === 'running')
const pushProgress = computed(() =>
  pushTask.value && pushTask.value.status === 'running' && pushTask.value.total > 0
    ? Math.round(((pushTask.value.success + pushTask.value.failed) / pushTask.value.total) * 100)
    : 0,
)

const filteredAccounts = computed(() => {
  const byType = accounts.value.filter((a) => a.account_type === viewType.value)
  const q = filter.value.trim()
  const searched = q ? byType.filter((a) => a.display_name.includes(q) || a.username.includes(q)) : byType
  const PUSH_ORDER: Record<string, number> = { pending: 0, failed: 1, pushing: 2, pushed: 3 }
  return [...searched].sort((a, b) => (PUSH_ORDER[a.push_status] ?? 9) - (PUSH_ORDER[b.push_status] ?? 9))
})

const stats = computed(() => {
  const byType = accounts.value.filter((a) => a.account_type === viewType.value)
  return {
    total: byType.length,
    pending: byType.filter((a) => a.push_status === 'pending').length,
    pushed: byType.filter((a) => a.push_status === 'pushed').length,
    failed: byType.filter((a) => a.push_status === 'failed').length,
  }
})

// ── 加载 / 轮询 ──
async function loadAccounts() {
  try {
    accounts.value = await getContestAccounts(props.contestId)
    if (accounts.value.length > 0) maxStep.value = Math.max(maxStep.value, 2)
  } catch (err) {
    toast.error(`加载账号失败：${(err as Error).message}`)
  } finally {
    loading.value = false
  }
}

async function pollPushStatus() {
  try {
    const task = await getPushStatus(props.contestId, 'all')
    const prev = prevPushStatus
    pushTask.value = task
    prevPushStatus = task.status

    if (task.status === 'completed') {
      maxStep.value = Math.max(maxStep.value, 4)
      if (prev === 'running') {
        if (task.success > 0) toast.success(`推送完成：成功 ${task.success} 条`)
        if (task.failed > 0) toast.error(`推送失败 ${task.failed} 条`)
        if (task.success === 0 && task.failed === 0) toast.info('没有需要推送的账号')
        stopPushPoll()
        await loadAccounts()
        emit('updated')
      }
      // mount 时即已完成（prev 为空）：不 emit，避免父级刷新→重挂载→再次轮询的循环
    } else if (task.status === 'failed') {
      if (prev === 'running') {
        toast.error(`推送异常：${task.errors?.[0] ?? '未知错误'}`)
        stopPushPoll()
        await loadAccounts()
        emit('updated')
      }
    }
  } catch {
    /* 轮询失败静默，下轮重试 */
  }
}

function startPushPoll() {
  stopPushPoll()
  prevPushStatus = pushTask.value?.status
  pushPollTimer = setInterval(() => {
    void pollPushStatus()
    // 推送进行中同步刷新账号推送状态
    if (isPushRunning.value) void loadAccounts()
  }, 2000)
}

function stopPushPoll() {
  if (pushPollTimer) {
    clearInterval(pushPollTimer)
    pushPollTimer = undefined
  }
}

onMounted(async () => {
  await Promise.all([loadAccounts(), pollPushStatus()])
  if (pushTask.value?.status === 'running') startPushPoll()
})

onBeforeUnmount(stopPushPoll)

// ── 操作 ──
async function handleGenerate() {
  generating.value = true
  try {
    const result = await generateAccounts(props.contestId, parseInt(passwordLength.value) || 10)
    generateOpen.value = false
    if (result.generated_count > 0) {
      toast.success(`成功生成 ${result.generated_count} 组账号（正赛+热身赛）`)
    } else {
      toast.info('没有需要生成账号的选手（所有已分配座位的选手都已有账号）')
    }
    result.errors.forEach((err) => toast.error(err))
    maxStep.value = Math.max(maxStep.value, 2)
    await loadAccounts()
    emit('updated')
  } catch (err) {
    toast.error(`生成失败：${(err as Error).message}`)
  } finally {
    generating.value = false
  }
}

async function handlePush() {
  pushing.value = true
  try {
    const res = await pushToOj(props.contestId, 'all', false)
    toast.info(res.message || '推送任务已启动')
    pushTask.value = { status: 'running', total: 0, success: 0, failed: 0, errors: [], started_at: null, finished_at: null }
    maxStep.value = Math.max(maxStep.value, 3)
    startPushPoll()
  } catch (err) {
    toast.error(`启动推送失败：${(err as Error).message}`)
  } finally {
    pushing.value = false
  }
}

async function retryFailed() {
  await handlePush()
}

async function handleVerify() {
  verifying.value = true
  try {
    const result = await verifyPush(props.contestId, 'all')
    verifyResult.value = result
    if (result.issues.length > 0 || (result.orphans?.length ?? 0) > 0) {
      try {
        const fix = await fixPush(props.contestId, 'all')
        const msgs: string[] = []
        if (fix.fixed > 0) msgs.push(`重置 ${fix.fixed} 条不一致账号`)
        if (fix.deleted_orphans > 0) msgs.push(`清理 ${fix.deleted_orphans} 条孤儿数据`)
        if (msgs.length > 0) toast.success(`${msgs.join('，')}，可重新推送`)
        await loadAccounts()
      } catch {
        /* 修复失败不影响结果展示 */
      }
    }
    verifyOpen.value = true
  } catch (err) {
    toast.error(`校验失败：${(err as Error).message}`)
  } finally {
    verifying.value = false
  }
}

// ── 账号表列 ──
const accountColumns: DataColumn<ContestAccount>[] = [
  { key: 'display_name', header: '选手', cell: (a) => h('span', { class: 'font-medium' }, a.display_name) },
  { key: 'room_name', header: '机房', cell: (a) => a.room_name || '—' },
  { key: 'seat_label', header: '座位号', cell: (a) => h('span', { class: 'font-mono' }, a.seat_label || '—') },
  {
    key: 'username',
    header: '账号',
    className: 'whitespace-nowrap',
    cell: (a) =>
      h('span', { class: 'inline-flex items-center gap-1 font-mono text-[13px]' }, [
        a.username,
        h(CopyButton, { value: a.username, label: '账号' }),
      ]),
  },
  {
    key: 'password',
    header: '密码',
    className: 'whitespace-nowrap',
    cell: (a) =>
      h('span', { class: 'inline-flex items-center gap-1 font-mono text-[13px]' }, [
        a.password,
        h(CopyButton, { value: a.password, label: '密码' }),
      ]),
  },
  {
    key: 'push_status',
    header: '推送',
    className: 'whitespace-nowrap',
    cell: (a) =>
      h('div', { class: 'space-y-0.5' }, [
        h(StatusBadge, { status: a.push_status }),
        a.push_status === 'failed' && a.push_error
          ? h('p', { class: 'max-w-48 truncate text-xs text-destructive', title: a.push_error }, a.push_error)
          : null,
      ]),
  },
]
</script>

<template>
  <div class="flex h-full flex-col gap-4">
    <!-- 阶段化流程条 -->
    <div class="flex shrink-0 flex-wrap items-center gap-1" aria-label="账号流程">
      <template v-for="(step, i) in STEPS" :key="step.key">
        <button
          type="button"
          :disabled="stepIndex(step.key) > maxStep"
          :class="
            cn(
              'inline-flex items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-medium transition-colors',
              activeStep === step.key
                ? 'border-primary bg-primary-muted text-primary'
                : stepIndex(step.key) <= maxStep
                  ? 'border-border bg-card text-muted-foreground hover:bg-muted'
                  : 'cursor-not-allowed border-border bg-muted/50 text-muted-foreground/50',
            )
          "
          @click="activeStep = step.key"
        >
          <CheckCircle2 v-if="stepIndex(step.key) < maxStep" class="size-3.5 text-success" />
          <Circle v-else class="size-3.5" />
          {{ step.label }}
        </button>
        <span v-if="i < STEPS.length - 1" class="h-px w-4 bg-border" aria-hidden="true" />
      </template>
    </div>

    <!-- ── 生成 ── -->
    <div v-if="activeStep === 'generate'" class="space-y-4 rounded-lg border bg-card p-5">
      <div class="space-y-1">
        <h3 class="text-sm font-semibold">生成账号</h3>
        <p class="text-[13px] text-muted-foreground">
          将同时生成正赛账号（随机密码）和热身赛账号（密码=用户名）两套，覆盖所有已分配座位但尚无账号的选手。
        </p>
      </div>
      <div class="flex flex-wrap items-end gap-3">
        <div class="space-y-1">
          <Label for="pwd-len">密码长度</Label>
          <Input id="pwd-len" v-model="passwordLength" type="number" min="6" max="20" class="w-24" />
        </div>
        <Button :disabled="isReadonly || generating" @click="generateOpen = true">
          <KeyRound class="size-4" />
          {{ generating ? '生成中...' : '生成账号' }}
        </Button>
      </div>
      <p v-if="isReadonly" class="text-xs text-muted-foreground">比赛已结束/归档，无法生成账号。</p>
    </div>

    <!-- ── 预览 ── -->
    <div v-else-if="activeStep === 'preview'" class="flex min-h-0 flex-1 flex-col gap-3">
      <div class="flex shrink-0 flex-wrap items-center gap-3">
        <Select
          v-model="viewType"
          :options="[
            { value: 'contest', label: '正赛' },
            { value: 'warmup', label: '热身赛' },
          ]"
          class="w-28"
        />
        <span class="text-sm text-muted-foreground">共 {{ stats.total }} 个</span>
        <Badge v-if="stats.pending > 0" variant="neutral">{{ stats.pending }} 待推送</Badge>
        <Badge v-if="stats.pushed > 0" variant="success">{{ stats.pushed }} 已推送</Badge>
        <Badge v-if="stats.failed > 0" variant="destructive">{{ stats.failed }} 失败</Badge>
        <SearchInput v-model="filter" placeholder="搜索姓名/账号..." class="ml-auto w-48" />
      </div>

      <DataTable
        :columns="accountColumns"
        :data="filteredAccounts"
        :loading="loading"
        :pagination="filteredAccounts.length > 20"
        :row-class-name="(a: ContestAccount) => (a.push_status === 'failed' ? 'bg-destructive-muted hover:bg-destructive-muted' : '')"
        class="min-h-0 flex-1"
      >
        <template #empty>
          <EmptyState
            title="暂无账号"
            description="请先分配座位，然后在「生成」步骤生成账号。"
          />
        </template>
      </DataTable>
    </div>

    <!-- ── 推送 ── -->
    <div v-else-if="activeStep === 'push'" class="flex min-h-0 flex-1 flex-col gap-3">
      <div class="flex shrink-0 flex-wrap items-center gap-3">
        <Button :disabled="!canPush || isPushRunning || pushing || stats.total === 0" @click="handlePush">
          <Loader2 v-if="isPushRunning || pushing" class="size-4 animate-spin" />
          <Upload v-else class="size-4" />
          {{ isPushRunning ? '推送中...' : '推送到 OJ' }}
        </Button>
        <span class="text-sm text-muted-foreground">
          推送任务将处理所有 待推送/失败 的账号（账号需先同步 DOMjudge 比赛 ID）。
        </span>
      </div>

      <AsyncTaskBar
        v-if="pushTask"
        title="账号推送"
        :status="pushTask.status"
        :total="pushTask.total"
        :success="pushTask.success"
        :failed="pushTask.failed"
        :errors="pushTask.errors"
      >
        <template #actions>
          <Button
            v-if="pushTask.status === 'completed' && pushTask.failed > 0"
            variant="outline"
            size="sm"
            class="h-7 text-xs"
            @click="retryFailed"
          >
            重试失败项
          </Button>
          <Button v-if="pushTask.status === 'failed'" variant="outline" size="sm" class="h-7 text-xs" @click="retryFailed">
            重新推送
          </Button>
        </template>
      </AsyncTaskBar>
      <div v-else class="rounded-lg border border-dashed p-8 text-center text-sm text-muted-foreground">
        尚未启动推送任务。点击「推送到 OJ」开始。
      </div>
    </div>

    <!-- ── 核验 ── -->
    <div v-else class="space-y-4">
      <div class="space-y-4 rounded-lg border bg-card p-5">
        <div class="space-y-1">
          <h3 class="text-sm font-semibold">推送核验</h3>
          <p class="text-[13px] text-muted-foreground">
            与 DOMjudge 实际账号数据比对：一致数 / 不一致问题列表 / 孤儿账号（DOMjudge 有而本地无）。不一致与孤儿数据将自动修复（重置为待推送 / 删除）。
          </p>
        </div>
        <Button variant="outline" :disabled="!canPush || isPushRunning || verifying || stats.pushed === 0" @click="handleVerify">
          <Loader2 v-if="verifying" class="size-4 animate-spin" />
          <ShieldCheck v-else class="size-4" />
          {{ verifying ? '校验中...' : '校验推送' }}
        </Button>
        <p v-if="stats.pushed === 0" class="text-xs text-muted-foreground">当前没有已推送的账号可校验。</p>
      </div>
    </div>

    <!-- ── 生成对话框 ── -->
    <Dialog v-model:open="generateOpen">
      <DialogContent class="max-w-sm">
        <DialogHeader>
          <DialogTitle>生成账号</DialogTitle>
        </DialogHeader>
        <div class="space-y-4 py-2">
          <div class="space-y-2">
            <Label for="pwd-len-dialog">正赛密码长度</Label>
            <Input id="pwd-len-dialog" v-model="passwordLength" type="number" min="6" max="20" />
          </div>
          <p class="text-xs text-muted-foreground">
            将同时生成正赛账号（随机密码）和热身赛账号（密码=用户名）两套。
          </p>
        </div>
        <DialogFooter>
          <Button variant="outline" @click="generateOpen = false">取消</Button>
          <Button :disabled="generating" @click="handleGenerate">
            {{ generating ? '生成中...' : '确认生成' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- ── 核验结果对话框 ── -->
    <Dialog v-model:open="verifyOpen">
      <DialogContent class="max-w-lg max-h-[80vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>推送校验结果</DialogTitle>
        </DialogHeader>
        <div v-if="verifyResult" class="space-y-4 py-2">
          <div class="flex flex-wrap items-center gap-4 text-sm">
            <span>已检查：{{ verifyResult.total_checked }} 条</span>
            <span class="text-success">一致：{{ verifyResult.consistent }} 条</span>
            <span v-if="verifyResult.issues.length > 0" class="text-destructive">异常：{{ verifyResult.issues.length }} 条</span>
          </div>

          <p v-if="verifyResult.issues.length === 0 && verifyResult.total_checked > 0" class="text-sm font-medium text-success">
            所有已推送账号校验通过，与 DOMjudge 状态一致。
          </p>
          <p v-if="verifyResult.total_checked === 0" class="text-sm text-muted-foreground">
            没有已推送的账号需要校验。
          </p>

          <div v-if="verifyResult.issues.length > 0" class="space-y-2">
            <p class="text-sm font-medium">不一致的账号（{{ verifyResult.issues.length }} 条）：</p>
            <div class="max-h-40 divide-y overflow-y-auto rounded-md border">
              <div v-for="(item, idx) in verifyResult.issues" :key="idx" class="px-3 py-2 text-sm">
                <div class="font-medium">
                  {{ item.display_name || item.username }}
                  <span v-if="item.username" class="ml-2 font-normal text-muted-foreground">({{ item.username }})</span>
                </div>
                <div class="mt-0.5 text-xs text-destructive">{{ item.issue }}</div>
              </div>
            </div>
          </div>

          <div v-if="verifyResult.orphans && verifyResult.orphans.length > 0" class="space-y-2">
            <p class="text-sm font-medium text-warning">孤儿数据（{{ verifyResult.orphans.length }} 条）：</p>
            <p class="text-xs text-muted-foreground">DOMjudge 上存在但本地无记录，修复时将直接删除。</p>
            <div class="max-h-32 divide-y overflow-y-auto rounded-md border border-warning/30 bg-warning-muted/50">
              <div v-for="(item, idx) in verifyResult.orphans" :key="idx" class="px-3 py-1.5 text-sm text-warning">
                {{ item.username }} — {{ item.display_name }}
              </div>
            </div>
          </div>

          <p class="text-xs text-muted-foreground">
            不一致的账号已重置为待推送，孤儿数据已清理。重新推送即可修复。
          </p>
        </div>
        <DialogFooter>
          <Button variant="outline" @click="verifyOpen = false">关闭</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>
