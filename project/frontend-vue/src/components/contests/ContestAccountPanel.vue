<script setup lang="ts">
// 比赛详情 · 账号 Tab（05 §8.4 ContestAccountPanel）
// 操作区常驻：生成 / 推送到 OJ / 校验推送 按钮始终可见（按真实状态禁用），表格为主内容。
// 历史：曾用「生成→预览→推送→核验」四步线性流程条，推送按钮被锁在步骤面板内不可发现，已废弃。
import { computed, h, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { KeyRound, Loader2, ShieldCheck, Upload } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  generateAccounts,
  getContestAccounts,
  getPushStatus,
  pushToOj,
  verifyPush,
  fixPush,
  getContest,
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
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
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
  active?: boolean
}>()

const emit = defineEmits<{
  /** 保存/推送/清理后通知父级刷新 — payload 为最新 contest（避免父级 fetch 期间 UI 显示旧值） */
  updated: [contest: Contest]
}>()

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

const isReadonly = computed(
  () => props.contest.status === 'finished' || props.contest.status === 'archiving' || props.contest.status === 'archived',
)
const canPush = computed(() => !!props.contest.oj_config_id && !isReadonly.value)
const hasAnyAccounts = computed(() => accounts.value.length > 0)
const hasAnyPushedAccounts = computed(() => accounts.value.some((a) => a.push_status === 'pushed'))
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
      if (prev === 'running') {
        if (task.success > 0) toast.success(`推送完成：成功 ${task.success} 条`)
        if (task.failed > 0) toast.error(`推送失败 ${task.failed} 条`)
        if (task.success === 0 && task.failed === 0) toast.info('没有需要推送的账号')
        stopPushPoll()
        await loadAccounts()
        await emitUpdated()
      }
      // mount 时即已完成（prev 为空）：不 emit，避免父级刷新→重挂载→再次轮询的循环
    } else if (task.status === 'failed') {
      if (prev === 'running') {
        toast.error(`推送异常：${task.errors?.[0] ?? '未知错误'}`)
        stopPushPoll()
        await loadAccounts()
        await emitUpdated()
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
watch(() => props.active, (isActive) => {
  if (isActive) void loadAccounts()
})

onBeforeUnmount(stopPushPoll)

/** 拉取最新 contest 后 emit — 让父级 refresh(payload) 直接接管，避免父级 fetch 期间 UI 显示旧值 */
async function emitUpdated() {
  try {
    const fresh = await getContest(props.contestId)
    emit('updated', fresh)
  } catch {
    emit('updated', props.contest) // fallback：拉取失败时仍 emit（父级走 fetch）
  }
}

// ── 操作 ──
async function handleGenerate() {
  generating.value = true
  try {
    const result = await generateAccounts(props.contestId, parseInt(passwordLength.value) || 10)
    generateOpen.value = false
    if (result.generated_count > 0) {
      toast.success(`成功生成 ${result.generated_count} 个账号`)
    } else {
      toast.info('没有需要生成账号的选手（现有报名记录均已生成账号）')
    }
    result.errors.forEach((err) => toast.error(err))
    await loadAccounts()
    await emitUpdated()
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
    verifyOpen.value = true
  } catch (err) {
    toast.error(`校验失败：${(err as Error).message}`)
  } finally {
    verifying.value = false
  }
}

async function handleRepair() {
  if (isPushRunning.value) return
  try {
    const result = await fixPush(props.contestId, 'all')
    toast.success(`已标记 ${result.fixed} 个账号待同步，保留原账号与提交记录`)
    verifyOpen.value = false
    await loadAccounts()
    await handlePush()
  } catch (err) { toast.error(`修复失败：${(err as Error).message}`) }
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
        a.push_status === 'pending' && a.pushed_at
          ? h('p', { class: 'text-xs text-muted-foreground' }, '信息待更新') : null,
        a.push_status === 'failed' && a.push_error
          ? h('p', { class: 'max-w-48 truncate text-xs text-destructive', title: a.push_error }, a.push_error)
          : null,
      ]),
  },
]
</script>

<template>
  <div class="flex h-full flex-col gap-4">
    <!-- 工具栏：筛选 + 统计 + 操作（生成/推送/校验常驻可见，按真实状态禁用） -->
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

      <Button variant="outline" :disabled="isReadonly || generating" @click="generateOpen = true">
        <KeyRound class="size-4" />
        {{ generating ? '生成中...' : '生成账号' }}
      </Button>
      <Button :disabled="!canPush || isPushRunning || pushing || !hasAnyAccounts" @click="handlePush">
        <Loader2 v-if="isPushRunning || pushing" class="size-4 animate-spin" />
        <Upload v-else class="size-4" />
        {{ isPushRunning ? '推送中...' : '推送到 OJ' }}
      </Button>
      <Button
        variant="outline"
        :disabled="!canPush || isPushRunning || verifying || !hasAnyPushedAccounts"
        @click="handleVerify"
      >
        <Loader2 v-if="verifying" class="size-4 animate-spin" />
        <ShieldCheck v-else class="size-4" />
        {{ verifying ? '校验中...' : '校验推送' }}
      </Button>
    </div>

    <p v-if="!props.contest.oj_config_id" class="-mt-1 text-xs text-muted-foreground">
      推送需先在「概览」中配置 OJ 并同步比赛 ID，之后「推送到 OJ」按钮可用。
    </p>

    <!-- 推送任务条（有任务时显示） -->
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

    <!-- 账号表格：主内容常驻 -->
    <div class="flex min-h-0 flex-1 flex-col gap-3">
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
            description="导入报名后即可生成账号，也可先排座再生成；配置 OJ 后点击「推送到 OJ」。"
          />
        </template>
      </DataTable>
    </div>

    <!-- ── 生成对话框 ── -->
    <Dialog v-model:open="generateOpen">
      <DialogContent class="max-w-sm">
        <DialogHeader>
          <DialogTitle>生成账号</DialogTitle>
          <DialogDescription>为已分配座位的选手批量生成竞赛登录账号与随机密码。</DialogDescription>
        </DialogHeader>
        <div class="space-y-4 py-2">
          <div class="space-y-2">
            <Label for="pwd-len-dialog">正赛密码长度</Label>
            <Input id="pwd-len-dialog" v-model="passwordLength" type="number" min="6" max="20" />
          </div>
          <p class="text-xs text-muted-foreground">
            仅补齐缺失账号，已有账号和密码保持不变。准备期配置热身赛后会补齐热身赛账号；赛中新增只生成正赛账号。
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
          <DialogDescription>对比本地竞赛账号与远端 OJ 实例中的队伍及用户一致性。</DialogDescription>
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
            <p class="text-xs text-muted-foreground">这些资源需要核对，可能属于其他比赛。修复账号同步不会删除它们。</p>
            <div class="max-h-32 divide-y overflow-y-auto rounded-md border border-warning/30 bg-warning-muted/50">
              <div v-for="(item, idx) in verifyResult.orphans" :key="idx" class="px-3 py-1.5 text-sm text-warning">
                {{ item.username }} — {{ item.display_name }}
              </div>
            </div>
          </div>

          <p class="text-xs text-muted-foreground">
            校验不会修改远端数据。「重新同步」会原地更新本场账号，保留密码、身份和提交记录。
          </p>
        </div>
        <DialogFooter>
          <Button v-if="verifyResult && verifyResult.issues.length > 0" :disabled="isPushRunning || !canPush" @click="handleRepair">重新同步</Button>
          <Button variant="outline" @click="verifyOpen = false">关闭</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>
