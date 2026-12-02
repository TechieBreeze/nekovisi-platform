<script setup lang="ts">
// 比赛详情 · 题目管理 Tab（容器 + 题目列表；弹窗已拆分为独立子组件）
import { computed, onMounted, ref, watch } from 'vue'
import {
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  CloudDownload,
  Download,
  ExternalLink,
  FileText,
  Loader2,
  Pencil,
  Send,
  Trash2,
  Upload,
} from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  deleteContestProblem,
  getProblemPackageDownloadUrl,
  getProblemStatementUrl,
  listContestProblems,
  pushAllContestProblems,
  pushContestProblem,
} from '@/api/contests'
import { ConfirmDialog, EmptyState, ErrorState, SkeletonTable } from '@/components/common'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import type { Contest, ContestProblem, ContestProblemsResponse } from '@/types/contest'

import PolygonImportDialog from './problems/PolygonImportDialog.vue'
import ProblemEditDialog from './problems/ProblemEditDialog.vue'
import ProblemUploadDialog from './problems/ProblemUploadDialog.vue'

const props = defineProps<{
  contestId: number
  contest: Contest
  active?: boolean
}>()

const emit = defineEmits<{
  updated: [contest?: Contest]
}>()

const loading = ref(true)
const error = ref('')
const data = ref<ContestProblemsResponse | null>(null)
const pushingAll = ref(false)
const pushingIds = ref<Set<number>>(new Set())
const expandedWarningIds = ref<Set<number>>(new Set())

const uploadOpen = ref(false)
const polygonOpen = ref(false)
const editOpen = ref(false)
const editTarget = ref<ContestProblem | null>(null)
const deleteTarget = ref<ContestProblem | null>(null)
const deleting = ref(false)

const isReadonly = computed(() =>
  ['finished', 'archiving', 'archived'].includes(props.contest.status),
)
const problems = computed(() => data.value?.problems ?? [])
const canPushToOj = computed(() => Boolean(data.value?.can_push_to_oj) && !isReadonly.value)
const targetOjLabel = computed(() => {
  const t = (data.value?.target_oj_type || 'domjudge').toLowerCase()
  return t === 'domjudge' ? 'DOMjudge (ICPC 题包)' : t.toUpperCase()
})

const stats = computed(() => {
  const list = problems.value
  return {
    total: list.length,
    synced: list.filter((p) => p.sync_status === 'synced').length,
    pending: list.filter((p) => p.sync_status === 'pending').length,
    failed: list.filter((p) => p.sync_status === 'failed').length,
  }
})

async function fetchProblems(silent = false) {
  if (!silent) {
    loading.value = true
    error.value = ''
  }
  try {
    data.value = await listContestProblems(props.contestId)
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(() => void fetchProblems())

watch(
  () => props.active,
  (active) => {
    if (active) void fetchProblems(true)
  },
)

function toggleWarningExpand(id: number) {
  const next = new Set(expandedWarningIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  expandedWarningIds.value = next
}

function onImported() {
  void fetchProblems(true)
  emit('updated')
}

function openEdit(p: ContestProblem) {
  editTarget.value = p
  editOpen.value = true
}

async function handlePushSingle(p: ContestProblem) {
  const next = new Set(pushingIds.value)
  next.add(p.id)
  pushingIds.value = next
  try {
    const updated = await pushContestProblem(props.contestId, p.id)
    if (updated.sync_status === 'synced') {
      toast.success(`题目 ${updated.label}（${updated.title}）已成功推送到 OJ`)
    } else {
      toast.error(`推送失败：${updated.sync_error || '未知错误'}`)
    }
    await fetchProblems(true)
  } catch (err) {
    toast.error(`推送失败：${(err as Error).message}`)
  } finally {
    const cleaned = new Set(pushingIds.value)
    cleaned.delete(p.id)
    pushingIds.value = cleaned
  }
}

async function handlePushAll(force = false) {
  pushingAll.value = true
  try {
    const res = await pushAllContestProblems(props.contestId, force)
    if (res.synced_count > 0 && res.failed_count === 0) {
      toast.success(`已成功推送 ${res.synced_count} 道题目到 OJ`)
    } else if (res.synced_count === 0 && res.failed_count === 0) {
      toast.info('所有题目均已同步，无需重复推送')
    } else {
      toast.warning(`推送完成：成功 ${res.synced_count} 道，失败 ${res.failed_count} 道`)
    }
    await fetchProblems(true)
  } catch (err) {
    toast.error(`批量推送失败：${(err as Error).message}`)
  } finally {
    pushingAll.value = false
  }
}

async function confirmDelete() {
  if (!deleteTarget.value) return
  deleting.value = true
  try {
    await deleteContestProblem(props.contestId, deleteTarget.value.id)
    toast.success(`已删除题目 ${deleteTarget.value.label}（${deleteTarget.value.title}）`)
    deleteTarget.value = null
    await fetchProblems(true)
  } catch (err) {
    toast.error(`删除失败：${(err as Error).message}`)
  } finally {
    deleting.value = false
  }
}

function sourceBadgeLabel(source: ContestProblem['source_type']): string {
  switch (source) {
    case 'zip_polygon':
      return 'Polygon 压缩包'
    case 'polygon_api':
      return 'Polygon API'
    case 'zip_domjudge':
      return 'DOMjudge 压缩包'
    default:
      return source
  }
}

function checkerBadgeLabel(p: ContestProblem): string {
  if (p.checker_type === 'interactive_multi_pass') return '交互通信题（多轮）'
  if (p.checker_type === 'multi_pass') return '通信题（多轮）'
  if (p.interactive || p.checker_type === 'custom_interactive' || p.checker_type === 'interactive') return '交互题'
  switch (p.checker_type) {
    case 'default':
      return '标准比对'
    case 'float_tolerance':
    case 'float':
      return '浮点容差'
    case 'custom_testlib':
    case 'testlib_custom':
      return '自定义 testlib.h'
    case 'custom':
      return '自定义 Checker'
    default:
      return p.checker_type || '标准比对'
  }
}

function formatTimeLimit(ms: number): string {
  if (!ms) return '-'
  if (ms % 1000 === 0) return `${ms / 1000}s`
  return `${(ms / 1000).toFixed(2).replace(/\.?0+$/, '')}s`
}
</script>

<template>
  <div class="flex h-full flex-col gap-4 py-1">
    <!-- 顶部操作栏 -->
    <div class="flex flex-wrap items-center justify-between gap-3 rounded-lg border bg-card p-4">
      <div class="space-y-1">
        <div class="flex flex-wrap items-center gap-2">
          <h2 class="text-sm font-semibold">题目与题包管理</h2>
          <Badge variant="info" class="text-[11px]">目标格式：{{ targetOjLabel }}</Badge>
          <span class="text-xs tabular-nums text-muted-foreground">
            共 {{ stats.total }} 题
            <template v-if="stats.total > 0">
              · 已同步 {{ stats.synced }} · 待推送 {{ stats.pending }}
              <template v-if="stats.failed > 0">
                · <span class="text-destructive">失败 {{ stats.failed }}</span>
              </template>
            </template>
          </span>
        </div>
        <p class="text-xs text-muted-foreground">
          支持上传 Polygon / DOMjudge 题包或通过 Polygon API 拉取并自动转换格式<template v-if="data && !data.can_push_to_oj && !isReadonly">；在「概览」关联并同步 OJ 后即可一键推送</template>。
        </p>
      </div>

      <div class="flex flex-wrap items-center gap-2">
        <Button variant="outline" size="sm" :disabled="isReadonly" @click="polygonOpen = true">
          <CloudDownload class="size-4" aria-hidden="true" />
          从 Polygon 拉取
        </Button>
        <Button size="sm" :disabled="isReadonly" @click="uploadOpen = true">
          <Upload class="size-4" aria-hidden="true" />
          上传题包（ZIP）
        </Button>
        <Button
          v-if="problems.length > 0"
          variant="secondary"
          size="sm"
          :disabled="!canPushToOj || pushingAll"
          :title="!canPushToOj ? '请先在「概览」中关联 OJ 并同步正赛 ID' : '推送所有未同步/失败题目到 OJ'"
          @click="handlePushAll(stats.pending === 0 && stats.failed === 0)"
        >
          <Loader2 v-if="pushingAll" class="size-4 animate-spin" aria-hidden="true" />
          <Send v-else class="size-4" aria-hidden="true" />
          {{ stats.pending === 0 && stats.failed === 0 ? '全部重新推送 OJ' : '一键推送到 OJ' }}
        </Button>
      </div>
    </div>

    <!-- 主内容 -->
    <div v-if="loading" class="flex-1">
      <SkeletonTable :rows="4" />
    </div>

    <div v-else-if="error" class="flex flex-1 items-center justify-center">
      <ErrorState :message="error" @retry="fetchProblems" />
    </div>

    <div v-else-if="problems.length === 0" class="flex flex-1 items-center justify-center">
      <EmptyState
        title="暂未添加比赛题目"
        description="上传 Polygon / DOMjudge 题目压缩包，或直接从 Codeforces Polygon 拉取题目，自动解析并转换为目标 OJ 格式。"
        class="w-full"
      >
        <template #action>
          <div class="flex flex-wrap items-center justify-center gap-2">
            <Button size="sm" :disabled="isReadonly" @click="uploadOpen = true">
              <Upload class="size-4" aria-hidden="true" />
              上传题包（ZIP）
            </Button>
            <Button variant="outline" size="sm" :disabled="isReadonly" @click="polygonOpen = true">
              <CloudDownload class="size-4" aria-hidden="true" />
              从 Polygon 拉取
            </Button>
          </div>
        </template>
      </EmptyState>
    </div>

    <!-- 题目表格 -->
    <div v-else class="min-h-0 flex-1 overflow-auto rounded-lg border bg-card">
      <table class="w-full border-collapse text-left text-sm">
        <thead class="sticky top-0 z-10 border-b bg-muted/60 text-xs text-muted-foreground backdrop-blur">
          <tr>
            <th scope="col" class="whitespace-nowrap px-4 py-2.5 font-medium">题号</th>
            <th scope="col" class="whitespace-nowrap px-4 py-2.5 font-medium">题目信息</th>
            <th scope="col" class="whitespace-nowrap px-4 py-2.5 font-medium">来源与格式转换</th>
            <th scope="col" class="whitespace-nowrap px-4 py-2.5 font-medium">限制与测试数据</th>
            <th scope="col" class="whitespace-nowrap px-4 py-2.5 font-medium">OJ 同步状态</th>
            <th scope="col" class="whitespace-nowrap px-4 py-2.5 text-right font-medium">操作</th>
          </tr>
        </thead>
        <tbody class="divide-y">
          <tr v-for="p in problems" :key="p.id" class="align-top transition-colors hover:bg-muted/30">
            <td class="whitespace-nowrap px-4 py-3">
              <span
                class="inline-flex h-7 min-w-7 items-center justify-center rounded-md px-2 text-xs font-bold text-white shadow-sm"
                :style="{ backgroundColor: p.color || '#64748b' }"
                :title="p.color ? `气球颜色 ${p.color}` : '默认颜色'"
              >
                {{ p.label }}
              </span>
            </td>

            <td class="px-4 py-3">
              <div class="space-y-1">
                <div class="flex flex-wrap items-center gap-2">
                  <span class="font-medium text-foreground">{{ p.title }}</span>
                  <a
                    v-if="p.has_statement_pdf"
                    :href="getProblemStatementUrl(contestId, p.id)"
                    target="_blank"
                    rel="noopener noreferrer"
                    class="inline-flex items-center gap-1 rounded border bg-background px-1.5 py-0.5 text-[11px] text-primary transition-colors hover:bg-accent"
                    :aria-label="`在新标签页预览 ${p.title} 题面 PDF`"
                  >
                    <FileText class="size-3" aria-hidden="true" />
                    题面 PDF
                    <ExternalLink class="size-2.5" aria-hidden="true" />
                  </a>
                </div>
                <div class="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                  <span class="font-mono">{{ p.short_name }}</span>
                  <span v-if="p.polygon_problem_id" class="rounded bg-muted px-1.5 py-0.5 font-mono text-[11px] tabular-nums">
                    Polygon #{{ p.polygon_problem_id }}<template v-if="p.polygon_revision"> · r{{ p.polygon_revision }}</template>
                  </span>
                  <button
                    v-if="p.conversion_warnings && p.conversion_warnings.length > 0"
                    type="button"
                    class="inline-flex items-center gap-1 rounded bg-warning-muted px-1.5 py-0.5 text-[11px] text-warning transition-opacity hover:opacity-85"
                    :title="p.conversion_warnings.join('\n')"
                    :aria-expanded="expandedWarningIds.has(p.id)"
                    @click="toggleWarningExpand(p.id)"
                  >
                    <AlertTriangle class="size-3 shrink-0" aria-hidden="true" />
                    {{ p.conversion_warnings.length }} 项提示
                  </button>
                </div>
                <div
                  v-if="p.conversion_warnings && p.conversion_warnings.length > 0 && expandedWarningIds.has(p.id)"
                  class="mt-1 space-y-0.5 text-[11px] text-warning"
                >
                  <div v-for="(w, wi) in p.conversion_warnings" :key="wi">· {{ w }}</div>
                </div>
              </div>
            </td>

            <td class="whitespace-nowrap px-4 py-3">
              <div class="flex flex-col gap-1.5">
                <div class="flex items-center gap-1.5 text-xs">
                  <Badge variant="outline" class="text-[11px] font-normal">
                    {{ sourceBadgeLabel(p.source_type) }}
                  </Badge>
                  <ArrowRight class="size-3 text-muted-foreground" aria-hidden="true" />
                  <Badge variant="info" class="text-[11px]">
                    {{ (p.converted_format || 'domjudge').toUpperCase() }}
                  </Badge>
                </div>
                <div>
                  <Badge
                    :variant="(p.interactive || p.checker_type === 'multi_pass' || p.checker_type === 'interactive_multi_pass') ? 'warning' : (p.checker_type === 'custom_testlib' || p.checker_type === 'custom') ? 'secondary' : 'neutral'"
                    class="text-[11px] font-normal"
                  >
                    {{ checkerBadgeLabel(p) }}
                  </Badge>
                </div>
              </div>
            </td>

            <td class="whitespace-nowrap px-4 py-3 text-xs tabular-nums">
              <div class="font-mono text-foreground">
                {{ formatTimeLimit(p.time_limit_ms) }} / {{ p.memory_limit_mb }} MB
              </div>
              <div class="mt-1 text-muted-foreground">
                样例 {{ p.sample_count }} 组 · 隐藏 {{ p.secret_count }} 组
              </div>
            </td>

            <td class="px-4 py-3">
              <div class="space-y-1">
                <Badge v-if="p.sync_status === 'synced'" variant="success" class="gap-1 whitespace-nowrap">
                  <CheckCircle2 class="size-3" aria-hidden="true" />
                  已同步 OJ
                </Badge>
                <Badge v-else-if="p.sync_status === 'failed'" variant="destructive" class="whitespace-nowrap">
                  推送失败
                </Badge>
                <Badge v-else variant="neutral" class="whitespace-nowrap">
                  待推送
                </Badge>

                <div v-if="p.oj_problem_id" class="font-mono text-[11px] text-muted-foreground">
                  OJ ID: {{ p.oj_problem_id }}
                </div>
                <div
                  v-if="p.sync_error"
                  class="max-w-56 break-words text-[11px] text-destructive"
                  :title="p.sync_error"
                >
                  {{ p.sync_error }}
                </div>
              </div>
            </td>

            <td class="whitespace-nowrap px-4 py-3 text-right">
              <div class="inline-flex items-center gap-1">
                <a
                  :href="getProblemPackageDownloadUrl(contestId, p.id, 'converted')"
                  class="inline-flex h-8 items-center gap-1 rounded-md border border-input bg-background px-2.5 text-xs font-medium shadow-sm transition-colors hover:bg-accent hover:text-accent-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                  :aria-label="`下载 ${p.label} ${p.title} 的转换后 OJ 题包`"
                >
                  <Download class="size-3.5" aria-hidden="true" />
                  OJ 包
                </a>
                <Button
                  v-if="canPushToOj"
                  variant="outline"
                  size="sm"
                  class="h-8 px-2.5 text-xs"
                  :disabled="pushingIds.has(p.id)"
                  @click="handlePushSingle(p)"
                >
                  <Loader2 v-if="pushingIds.has(p.id)" class="size-3.5 animate-spin" aria-hidden="true" />
                  <Send v-else class="size-3.5" aria-hidden="true" />
                  {{ p.sync_status === 'synced' ? '重推' : '推送' }}
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  class="size-8"
                  :disabled="isReadonly"
                  :aria-label="`编辑题目 ${p.label} ${p.title}`"
                  @click="openEdit(p)"
                >
                  <Pencil class="size-3.5" aria-hidden="true" />
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  class="size-8 text-destructive hover:text-destructive"
                  :disabled="isReadonly"
                  :aria-label="`删除题目 ${p.label} ${p.title}`"
                  @click="deleteTarget = p"
                >
                  <Trash2 class="size-3.5" aria-hidden="true" />
                </Button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <ProblemUploadDialog
      v-model:open="uploadOpen"
      :contest-id="contestId"
      :target-oj-label="targetOjLabel"
      :can-push-to-oj="canPushToOj"
      @uploaded="onImported"
    />

    <PolygonImportDialog
      v-model:open="polygonOpen"
      :contest-id="contestId"
      :target-oj-label="targetOjLabel"
      :can-push-to-oj="canPushToOj"
      @imported="onImported"
    />

    <ProblemEditDialog
      v-model:open="editOpen"
      :contest-id="contestId"
      :problem="editTarget"
      :target-oj-label="targetOjLabel"
      :source-label="editTarget ? sourceBadgeLabel(editTarget.source_type) : ''"
      @saved="() => void fetchProblems(true)"
    />

    <ConfirmDialog
      :open="deleteTarget !== null"
      title="删除题目"
      :description="deleteTarget ? `确认删除题目「${deleteTarget.label} - ${deleteTarget.title}」吗？` : ''"
      warning="将删除平台保存的原始题包与转换后的 OJ 题包文件（不会删除已推送到 DOMjudge 远端的题目）。"
      danger-level="danger"
      confirm-text="确认删除"
      :loading="deleting"
      @update:open="(v: boolean) => { if (!v) deleteTarget = null }"
      @confirm="confirmDelete"
    />
  </div>
</template>
