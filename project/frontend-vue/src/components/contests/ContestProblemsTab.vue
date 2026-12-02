<script setup lang="ts">
// 比赛详情 · 题目管理 Tab：支持本地 ZIP（Polygon / DOMjudge）上传与 Polygon API 拉取，
// 自动转换为目标 OJ（如 DOMjudge ICPC）题包格式，支持在线修改元信息自动重打包、题面 PDF 预览、下载与推送 OJ。
import { computed, onMounted, ref, watch } from 'vue'
import {
  AlertTriangle,
  ArrowRight,
  CheckCircle2,
  CloudDownload,
  Download,
  ExternalLink,
  FileArchive,
  FileText,
  Loader2,
  Pencil,
  RefreshCw,
  Send,
  Trash2,
  Upload,
  X,
} from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  deleteContestProblem,
  getProblemPackageDownloadUrl,
  getProblemStatementUrl,
  importPolygonProblems,
  listContestProblems,
  previewPolygonContest,
  pushAllContestProblems,
  pushContestProblem,
  updateContestProblem,
  uploadContestProblems,
} from '@/api/contests'
import { ConfirmDialog, EmptyState, ErrorState, SkeletonTable } from '@/components/common'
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
import type {
  Contest,
  ContestProblem,
  ContestProblemsResponse,
  PolygonContestProblemItem,
} from '@/types/contest'

const props = defineProps<{
  contestId: number
  contest: Contest
  active?: boolean
}>()

const emit = defineEmits<{
  updated: [contest?: Contest]
}>()

const BALLOON_PRESETS = [
  '#ef4444',
  '#3b82f6',
  '#22c55e',
  '#eab308',
  '#a855f7',
  '#f97316',
  '#06b6d4',
  '#ec4899',
  '#84cc16',
  '#6366f1',
  '#14b8a6',
  '#f43f5e',
]

const POLYGON_STORAGE_KEY = 'nekovisi_polygon_credentials'

const loading = ref(true)
const error = ref('')
const data = ref<ContestProblemsResponse | null>(null)
const pushingAll = ref(false)
const pushingIds = ref<Set<number>>(new Set())
const expandedWarningIds = ref<Set<number>>(new Set())

function toggleWarningExpand(id: number) {
  const next = new Set(expandedWarningIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  expandedWarningIds.value = next
}

// ZIP 上传弹窗
const uploadOpen = ref(false)
const uploadFiles = ref<File[]>([])
const uploadDragging = ref(false)
const uploadAutoPush = ref(false)
const uploading = ref(false)
const uploadErrors = ref<string[]>([])

// Polygon 拉取弹窗
const polygonOpen = ref(false)
const polygonMode = ref<'single' | 'contest'>('single')
const polygonBaseUrl = ref('https://polygon.codeforces.com/api')
const polygonApiKey = ref('')
const polygonApiSecret = ref('')
const polygonRemember = ref(false)
const polygonShowAdvanced = ref(false)
const polygonProblemId = ref('')
const polygonLabel = ref('')
const polygonContestId = ref('')
const polygonPreviewLoading = ref(false)
const polygonPreviewItems = ref<PolygonContestProblemItem[]>([])
const polygonSelectedIds = ref<Set<string>>(new Set())
const polygonAutoPush = ref(false)
const polygonImporting = ref(false)
const polygonErrors = ref<string[]>([])

// 编辑弹窗
const editOpen = ref(false)
const editTarget = ref<ContestProblem | null>(null)
const editLabel = ref('')
const editTitle = ref('')
const editColor = ref('#3b82f6')
const editTimeLimitMs = ref('1000')
const editMemoryLimitMb = ref('256')
const editSaving = ref(false)

// 删除确认
const deleteTarget = ref<ContestProblem | null>(null)
const deleting = ref(false)

const isReadonly = computed(() =>
  ['finished', 'archiving', 'archived'].includes(props.contest.status),
)

const problems = computed(() => data.value?.problems ?? [])
const canPushToOj = computed(() => Boolean(data.value?.can_push_to_oj) && !isReadonly.value)
const targetOjLabel = computed(() => {
  const t = (data.value?.target_oj_type || 'domjudge').toLowerCase()
  if (t === 'domjudge') return 'DOMjudge (ICPC 题包)'
  return t.toUpperCase()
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

onMounted(() => {
  loadSavedPolygonCredentials()
  void fetchProblems()
})

watch(
  () => props.active,
  (active) => {
    if (active) void fetchProblems(true)
  },
)

function loadSavedPolygonCredentials() {
  try {
    const raw = localStorage.getItem(POLYGON_STORAGE_KEY)
    if (!raw) return
    const saved = JSON.parse(raw) as { apiKey?: string; apiSecret?: string; baseUrl?: string }
    if (saved.apiKey) polygonApiKey.value = saved.apiKey
    if (saved.apiSecret) polygonApiSecret.value = saved.apiSecret
    if (saved.baseUrl) polygonBaseUrl.value = saved.baseUrl
    polygonRemember.value = Boolean(saved.apiKey || saved.apiSecret)
  } catch {
    /* ignore */
  }
}

function persistPolygonCredentialsIfRequested() {
  try {
    if (polygonRemember.value) {
      localStorage.setItem(
        POLYGON_STORAGE_KEY,
        JSON.stringify({
          apiKey: polygonApiKey.value.trim(),
          apiSecret: polygonApiSecret.value.trim(),
          baseUrl: polygonBaseUrl.value.trim(),
        }),
      )
    } else {
      localStorage.removeItem(POLYGON_STORAGE_KEY)
    }
  } catch {
    /* ignore */
  }
}

// ─── ZIP 上传 ──────────────────────────────────────────────────

function openUploadDialog() {
  uploadFiles.value = []
  uploadErrors.value = []
  uploadAutoPush.value = false
  uploadOpen.value = true
}

function appendZipFiles(fileList: FileList | File[]) {
  const arr = Array.from(fileList)
  const accepted: File[] = []
  const rejected: string[] = []
  for (const f of arr) {
    if (f.name.toLowerCase().endsWith('.zip')) {
      accepted.push(f)
    } else {
      rejected.push(f.name)
    }
  }
  if (rejected.length > 0) {
    toast.warning(`已跳过非 .zip 文件：${rejected.join('、')}`)
  }
  if (accepted.length > 0) {
    const existingKeys = new Set(uploadFiles.value.map((f) => `${f.name}_${f.size}`))
    const next = [...uploadFiles.value]
    for (const f of accepted) {
      const k = `${f.name}_${f.size}`
      if (!existingKeys.has(k)) {
        next.push(f)
        existingKeys.add(k)
      }
    }
    uploadFiles.value = next
  }
}

function onUploadInputChange(e: Event) {
  const input = e.target as HTMLInputElement
  if (input.files) appendZipFiles(input.files)
  input.value = ''
}

function onUploadDrop(e: DragEvent) {
  e.preventDefault()
  uploadDragging.value = false
  if (e.dataTransfer?.files) appendZipFiles(e.dataTransfer.files)
}

function removeUploadFile(idx: number) {
  uploadFiles.value = uploadFiles.value.filter((_, i) => i !== idx)
}

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

async function submitUpload() {
  if (uploadFiles.value.length === 0) {
    toast.error('请先选择至少一个 .zip 题目压缩包')
    return
  }
  uploading.value = true
  uploadErrors.value = []
  try {
    const res = await uploadContestProblems(
      props.contestId,
      uploadFiles.value,
      uploadAutoPush.value && canPushToOj.value,
    )
    if (res.uploaded_count > 0) {
      toast.success(`成功导入并转换 ${res.uploaded_count} 道题目`)
      await fetchProblems(true)
      emit('updated')
    }
    if (res.errors.length > 0) {
      uploadErrors.value = res.errors
      toast.warning(`有 ${res.errors.length} 个题包处理失败，请查看详情`)
    } else {
      uploadOpen.value = false
    }
  } catch (err) {
    toast.error(`上传失败：${(err as Error).message}`)
  } finally {
    uploading.value = false
  }
}

// ─── Polygon 拉取 ──────────────────────────────────────────────

function openPolygonDialog() {
  polygonErrors.value = []
  polygonPreviewItems.value = []
  polygonSelectedIds.value = new Set()
  polygonAutoPush.value = false
  polygonOpen.value = true
}

function togglePolygonItem(pid: string, checked: boolean) {
  const next = new Set(polygonSelectedIds.value)
  if (checked) next.add(pid)
  else next.delete(pid)
  polygonSelectedIds.value = next
}

function toggleAllPolygonItems(checked: boolean) {
  polygonSelectedIds.value = checked
    ? new Set(polygonPreviewItems.value.map((p) => p.problem_id))
    : new Set()
}

async function handlePreviewPolygonContest() {
  if (!polygonApiKey.value.trim() || !polygonApiSecret.value.trim()) {
    toast.error('请先填写 Polygon API Key 和 API Secret')
    return
  }
  if (!polygonContestId.value.trim()) {
    toast.error('请输入 Polygon 比赛 ID')
    return
  }
  persistPolygonCredentialsIfRequested()
  polygonPreviewLoading.value = true
  polygonErrors.value = []
  try {
    const res = await previewPolygonContest(props.contestId, {
      base_url: polygonBaseUrl.value.trim(),
      api_key: polygonApiKey.value.trim(),
      api_secret: polygonApiSecret.value.trim(),
      polygon_contest_id: polygonContestId.value.trim(),
    })
    polygonPreviewItems.value = res.problems
    polygonSelectedIds.value = new Set(res.problems.map((p) => p.problem_id))
    if (res.problems.length === 0) {
      toast.warning('该 Polygon 比赛下暂无题目')
    } else {
      toast.success(`已获取 ${res.problems.length} 道 Polygon 题目`)
    }
  } catch (err) {
    toast.error(`获取题目列表失败：${(err as Error).message}`)
  } finally {
    polygonPreviewLoading.value = false
  }
}

async function submitPolygonImport() {
  if (!polygonApiKey.value.trim() || !polygonApiSecret.value.trim()) {
    toast.error('请填写 Polygon API Key 和 API Secret')
    return
  }
  let items: Array<{ problem_id: string; label?: string }> = []
  if (polygonMode.value === 'single') {
    if (!polygonProblemId.value.trim()) {
      toast.error('请输入 Polygon 题目 ID')
      return
    }
    items = [
      {
        problem_id: polygonProblemId.value.trim(),
        ...(polygonLabel.value.trim() ? { label: polygonLabel.value.trim() } : {}),
      },
    ]
  } else {
    items = polygonPreviewItems.value
      .filter((it) => polygonSelectedIds.value.has(it.problem_id))
      .map((it) => ({ problem_id: it.problem_id, label: it.label }))
    if (items.length === 0) {
      toast.error('请先获取比赛题目列表并至少勾选一道题目')
      return
    }
  }

  persistPolygonCredentialsIfRequested()
  polygonImporting.value = true
  polygonErrors.value = []
  try {
    const res = await importPolygonProblems(props.contestId, {
      base_url: polygonBaseUrl.value.trim(),
      api_key: polygonApiKey.value.trim(),
      api_secret: polygonApiSecret.value.trim(),
      auto_push: polygonAutoPush.value && canPushToOj.value,
      items,
    })
    if (res.imported_count > 0) {
      toast.success(`已从 Polygon 拉取并转换 ${res.imported_count} 道题目`)
      await fetchProblems(true)
      emit('updated')
    }
    if (res.errors.length > 0) {
      polygonErrors.value = res.errors
      toast.warning(`有 ${res.errors.length} 道题目拉取失败，请查看详情`)
    } else {
      polygonOpen.value = false
    }
  } catch (err) {
    toast.error(`Polygon 导入失败：${(err as Error).message}`)
  } finally {
    polygonImporting.value = false
  }
}

// ─── 编辑 / 推送 / 删除 ────────────────────────────────────────

function openEditDialog(p: ContestProblem) {
  editTarget.value = p
  editLabel.value = p.label
  editTitle.value = p.title
  editColor.value = p.color || '#3b82f6'
  editTimeLimitMs.value = String(p.time_limit_ms || 1000)
  editMemoryLimitMb.value = String(p.memory_limit_mb || 256)
  editOpen.value = true
}

async function submitEdit() {
  if (!editTarget.value) return
  if (!editLabel.value.trim() || !editTitle.value.trim()) {
    toast.error('题号和题目名称不能为空')
    return
  }
  editSaving.value = true
  try {
    await updateContestProblem(props.contestId, editTarget.value.id, {
      label: editLabel.value.trim(),
      title: editTitle.value.trim(),
      color: editColor.value.trim() || null,
      time_limit_ms: Number(editTimeLimitMs.value) || 1000,
      memory_limit_mb: Number(editMemoryLimitMb.value) || 256,
    })
    toast.success('题目信息已更新，并已自动重新打包目标 OJ 题包')
    editOpen.value = false
    await fetchProblems(true)
  } catch (err) {
    toast.error(`更新失败：${(err as Error).message}`)
  } finally {
    editSaving.value = false
  }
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

// ─── 显示辅助 ──────────────────────────────────────────────────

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
    <!-- 顶部状态与操作栏 -->
    <div class="flex flex-wrap items-center justify-between gap-3 rounded-lg border bg-card p-4">
      <div class="space-y-1">
        <div class="flex flex-wrap items-center gap-2">
          <h2 class="text-sm font-semibold">题目与题包管理</h2>
          <Badge variant="info" class="text-[11px]">
            目标格式：{{ targetOjLabel }}
          </Badge>
          <span class="text-xs text-muted-foreground">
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
        <Button
          variant="outline"
          size="sm"
          :disabled="isReadonly"
          @click="openPolygonDialog"
        >
          <CloudDownload class="size-4" />
          从 Polygon 拉取
        </Button>
        <Button
          size="sm"
          :disabled="isReadonly"
          @click="openUploadDialog"
        >
          <Upload class="size-4" />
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
          <Loader2 v-if="pushingAll" class="size-4 animate-spin" />
          <Send v-else class="size-4" />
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

    <div v-else-if="problems.length === 0" class="flex flex-1 items-center justify-center rounded-lg border border-dashed bg-card/50 p-10">
      <EmptyState
        title="暂未添加比赛题目"
        description="上传 Polygon / DOMjudge 题目压缩包，或直接从 Codeforces Polygon 拉取题目，系统会自动解析测试点、题面 PDF、Checker 并打包为对应 OJ 格式。"
      >
        <template #action>
          <div class="flex flex-wrap items-center justify-center gap-2">
            <Button size="sm" :disabled="isReadonly" @click="openUploadDialog">
              <Upload class="size-4" />
              上传题包（ZIP）
            </Button>
            <Button variant="outline" size="sm" :disabled="isReadonly" @click="openPolygonDialog">
              <CloudDownload class="size-4" />
              从 Polygon 拉取
            </Button>
          </div>
        </template>
      </EmptyState>
    </div>

    <!-- 题目列表 -->
    <div v-else class="min-h-0 flex-1 overflow-auto rounded-lg border bg-card">
      <table class="w-full border-collapse text-left text-sm">
        <thead class="sticky top-0 z-10 border-b bg-muted/60 text-xs text-muted-foreground backdrop-blur">
          <tr>
            <th class="whitespace-nowrap px-4 py-2.5 font-medium">题号</th>
            <th class="whitespace-nowrap px-4 py-2.5 font-medium">题目信息</th>
            <th class="whitespace-nowrap px-4 py-2.5 font-medium">来源与格式转换</th>
            <th class="whitespace-nowrap px-4 py-2.5 font-medium">限制与测试数据</th>
            <th class="whitespace-nowrap px-4 py-2.5 font-medium">OJ 同步状态</th>
            <th class="whitespace-nowrap px-4 py-2.5 text-right font-medium">操作</th>
          </tr>
        </thead>
        <tbody class="divide-y">
          <tr v-for="p in problems" :key="p.id" class="align-top transition-colors hover:bg-muted/30">
            <!-- 题号与气球色 -->
            <td class="whitespace-nowrap px-4 py-3">
              <div class="flex items-center gap-2">
                <span
                  class="inline-flex h-7 min-w-7 items-center justify-center rounded-md px-2 text-xs font-bold text-white shadow-sm"
                  :style="{ backgroundColor: p.color || '#64748b' }"
                  :title="p.color ? `气球颜色 ${p.color}` : '默认颜色'"
                >
                  {{ p.label }}
                </span>
              </div>
            </td>

            <!-- 题目信息 -->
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
                    title="在新标签页预览题面 PDF"
                  >
                    <FileText class="size-3" />
                    题面 PDF
                    <ExternalLink class="size-2.5" />
                  </a>
                </div>
                <div class="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                  <span class="font-mono">{{ p.short_name }}</span>
                  <span v-if="p.polygon_problem_id" class="rounded bg-muted px-1.5 py-0.5 font-mono text-[11px]">
                    Polygon #{{ p.polygon_problem_id }}<template v-if="p.polygon_revision"> · r{{ p.polygon_revision }}</template>
                  </span>
                  <button
                    v-if="p.conversion_warnings && p.conversion_warnings.length > 0"
                    type="button"
                    class="inline-flex items-center gap-1 rounded bg-amber-500/10 px-1.5 py-0.5 text-[11px] text-amber-700 transition-colors hover:bg-amber-500/20 dark:text-amber-300"
                    :title="p.conversion_warnings.join('\n')"
                    @click="toggleWarningExpand(p.id)"
                  >
                    <AlertTriangle class="size-3 shrink-0" />
                    {{ p.conversion_warnings.length }} 项提示
                  </button>
                </div>
                <div
                  v-if="p.conversion_warnings && p.conversion_warnings.length > 0 && expandedWarningIds.has(p.id)"
                  class="mt-1 space-y-0.5 text-[11px] text-amber-700 dark:text-amber-300"
                >
                  <div v-for="(w, wi) in p.conversion_warnings" :key="wi">· {{ w }}</div>
                </div>
              </div>
            </td>

            <!-- 来源与格式转换 -->
            <td class="whitespace-nowrap px-4 py-3">
              <div class="flex flex-col gap-1.5">
                <div class="flex items-center gap-1.5 text-xs">
                  <Badge variant="outline" class="text-[11px] font-normal">
                    {{ sourceBadgeLabel(p.source_type) }}
                  </Badge>
                  <ArrowRight class="size-3 text-muted-foreground" />
                  <Badge variant="info" class="text-[11px]">
                    {{ (p.converted_format || 'domjudge').toUpperCase() }}
                  </Badge>
                </div>
                <div class="flex items-center gap-1.5">
                  <Badge
                    :variant="(p.interactive || p.checker_type === 'multi_pass' || p.checker_type === 'interactive_multi_pass') ? 'warning' : (p.checker_type === 'custom_testlib' || p.checker_type === 'custom') ? 'secondary' : 'neutral'"
                    class="text-[11px] font-normal"
                  >
                    {{ checkerBadgeLabel(p) }}
                  </Badge>
                </div>
              </div>
            </td>

            <!-- 限制与数据 -->
            <td class="whitespace-nowrap px-4 py-3 text-xs">
              <div class="font-mono text-foreground">
                {{ formatTimeLimit(p.time_limit_ms) }} / {{ p.memory_limit_mb }} MB
              </div>
              <div class="mt-1 text-muted-foreground">
                样例 {{ p.sample_count }} 组 · 隐藏 {{ p.secret_count }} 组
              </div>
            </td>

            <!-- OJ 同步状态 -->
            <td class="px-4 py-3">
              <div class="space-y-1">
                <Badge v-if="p.sync_status === 'synced'" variant="success" class="gap-1 whitespace-nowrap">
                  <CheckCircle2 class="size-3" />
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

            <!-- 操作 -->
            <td class="whitespace-nowrap px-4 py-3 text-right">
              <div class="inline-flex items-center gap-1">
                <a
                  :href="getProblemPackageDownloadUrl(contestId, p.id, 'converted')"
                  class="inline-flex h-8 items-center gap-1 rounded-md border border-input bg-background px-2.5 text-xs font-medium shadow-sm transition-colors hover:bg-accent hover:text-accent-foreground"
                  :title="`下载已转换的 ${(p.converted_format || 'domjudge').toUpperCase()} 题包 ZIP`"
                >
                  <Download class="size-3.5" />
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
                  <Loader2 v-if="pushingIds.has(p.id)" class="size-3.5 animate-spin" />
                  <Send v-else class="size-3.5" />
                  {{ p.sync_status === 'synced' ? '重推' : '推送' }}
                </Button>
                <Button
                  variant="ghost"
                  size="sm"
                  class="h-8 w-8 p-0"
                  :disabled="isReadonly"
                  title="编辑题号、题名、气球色与时空限制（自动重打包）"
                  @click="openEditDialog(p)"
                >
                  <Pencil class="size-3.5" />
                </Button>
                <Button
                  variant="ghost"
                  size="sm"
                  class="h-8 w-8 p-0 text-destructive hover:text-destructive"
                  :disabled="isReadonly"
                  title="删除题目"
                  @click="deleteTarget = p"
                >
                  <Trash2 class="size-3.5" />
                </Button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- 弹窗 1：压缩包上传 -->
    <Dialog v-model:open="uploadOpen">
      <DialogContent class="max-h-[88vh] max-w-xl overflow-y-auto">
        <DialogHeader>
          <DialogTitle>上传题目压缩包（ZIP）</DialogTitle>
          <DialogDescription>
            支持批量上传 <strong>Polygon 标准/Linux 题包</strong>（含 <code>problem.xml</code>）或 <strong>DOMjudge / ICPC 题包</strong>，上传时将自动转换为
            <strong>{{ targetOjLabel }}</strong> 格式。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-4 py-2">
          <label
            class="flex cursor-pointer flex-col items-center gap-2 rounded-lg border-2 border-dashed p-7 text-center transition-colors"
            :class="uploadDragging ? 'border-primary bg-primary/5' : 'border-border hover:border-primary/50'"
            @dragenter.prevent="uploadDragging = true"
            @dragover.prevent="uploadDragging = true"
            @dragleave.prevent="uploadDragging = false"
            @drop="onUploadDrop"
          >
            <input
              type="file"
              accept=".zip,application/zip"
              multiple
              class="hidden"
              @change="onUploadInputChange"
            />
            <Upload class="size-8 text-muted-foreground" />
            <span class="text-sm font-medium">拖拽一个或多个 .zip 题包到此处，或点击选择</span>
            <span class="text-xs text-muted-foreground">
              自动提取样例/隐藏测试点、题面 PDF、标程、标准/自定义 testlib.h Checker 与交互器（单包上限 200MB）
            </span>
          </label>

          <!-- 已选文件列表 -->
          <div v-if="uploadFiles.length > 0" class="space-y-2">
            <div class="flex items-center justify-between text-xs text-muted-foreground">
              <span>已选择 {{ uploadFiles.length }} 个压缩包</span>
              <button
                type="button"
                class="text-primary hover:underline"
                @click="uploadFiles = []"
              >
                清空列表
              </button>
            </div>
            <div class="max-h-48 divide-y overflow-y-auto rounded-md border">
              <div
                v-for="(file, idx) in uploadFiles"
                :key="`${file.name}_${file.size}`"
                class="flex items-center justify-between gap-2 px-3 py-2 text-xs"
              >
                <div class="flex min-w-0 items-center gap-2">
                  <FileArchive class="size-4 shrink-0 text-primary" />
                  <span class="truncate font-medium">{{ file.name }}</span>
                  <span class="shrink-0 text-muted-foreground">{{ formatFileSize(file.size) }}</span>
                </div>
                <button
                  type="button"
                  class="rounded p-1 text-muted-foreground hover:bg-muted hover:text-foreground"
                  @click="removeUploadFile(idx)"
                >
                  <X class="size-3.5" />
                </button>
              </div>
            </div>
          </div>

          <label
            class="flex items-center gap-2 text-xs"
            :class="canPushToOj ? 'cursor-pointer' : 'cursor-not-allowed opacity-60'"
          >
            <Checkbox
              :model-value="uploadAutoPush"
              :disabled="!canPushToOj"
              @update:model-value="(v: boolean | 'indeterminate') => (uploadAutoPush = v === true)"
            />
            <span>上传并转换完成后立即推送到 OJ{{ canPushToOj ? '' : '（需先关联并同步 OJ 比赛）' }}</span>
          </label>

          <div
            v-if="uploadErrors.length > 0"
            class="space-y-1 rounded-md border border-destructive/30 bg-destructive/10 p-3 text-xs text-destructive"
          >
            <div class="font-medium">以下题包处理失败：</div>
            <ul class="list-disc space-y-0.5 pl-4">
              <li v-for="(e, i) in uploadErrors" :key="i">{{ e }}</li>
            </ul>
          </div>
        </div>

        <DialogFooter>
          <Button variant="outline" :disabled="uploading" @click="uploadOpen = false">取消</Button>
          <Button :disabled="uploading || uploadFiles.length === 0" @click="submitUpload">
            <Loader2 v-if="uploading" class="size-4 animate-spin" />
            <Upload v-else class="size-4" />
            开始上传并转换{{ uploadFiles.length > 0 ? `（${uploadFiles.length}）` : '' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- 弹窗 2：从 Polygon API 拉取 -->
    <Dialog v-model:open="polygonOpen">
      <DialogContent class="max-h-[90vh] max-w-2xl overflow-y-auto">
        <DialogHeader>
          <DialogTitle>从 Codeforces Polygon 拉取题目</DialogTitle>
          <DialogDescription>
            使用 Polygon API Key / Secret 拉取最新已构建的 Standard/Linux 完整题包，并自动转换为
            <strong>{{ targetOjLabel }}</strong> 格式。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-4 py-2">
          <!-- 拉取模式切换 -->
          <div class="grid grid-cols-2 gap-2 rounded-lg bg-muted p-1 text-xs">
            <button
              type="button"
              class="rounded-md px-3 py-1.5 font-medium transition-colors"
              :class="polygonMode === 'single' ? 'bg-background text-foreground shadow-sm' : 'text-muted-foreground hover:text-foreground'"
              @click="polygonMode = 'single'"
            >
              拉取单题（按 Problem ID）
            </button>
            <button
              type="button"
              class="rounded-md px-3 py-1.5 font-medium transition-colors"
              :class="polygonMode === 'contest' ? 'bg-background text-foreground shadow-sm' : 'text-muted-foreground hover:text-foreground'"
              @click="polygonMode = 'contest'"
            >
              拉取整场 Polygon 比赛（按 Contest ID）
            </button>
          </div>

          <!-- API 凭证 -->
          <div class="grid gap-3 sm:grid-cols-2">
            <div class="space-y-1.5">
              <Label for="pg-key">Polygon API Key</Label>
              <Input id="pg-key" v-model="polygonApiKey" placeholder="在 Polygon Settings -> API 中生成" />
            </div>
            <div class="space-y-1.5">
              <Label for="pg-secret">Polygon API Secret</Label>
              <Input id="pg-secret" v-model="polygonApiSecret" type="password" placeholder="对应 API Secret" />
            </div>
          </div>

          <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
            <label class="inline-flex cursor-pointer items-center gap-2">
              <Checkbox
                :model-value="polygonRemember"
                @update:model-value="(v: boolean | 'indeterminate') => (polygonRemember = v === true)"
              />
              <span>在当前浏览器记住 Polygon 凭证（不落库）</span>
            </label>
            <button
              type="button"
              class="text-primary hover:underline"
              @click="polygonShowAdvanced = !polygonShowAdvanced"
            >
              {{ polygonShowAdvanced ? '收起高级地址设置' : '自定义 Polygon API 地址' }}
            </button>
          </div>

          <div v-if="polygonShowAdvanced" class="space-y-1.5">
            <Label for="pg-base">Polygon API Base URL</Label>
            <Input id="pg-base" v-model="polygonBaseUrl" placeholder="https://polygon.codeforces.com/api" />
          </div>

          <!-- 模式 A：单题 -->
          <div v-if="polygonMode === 'single'" class="grid gap-3 rounded-lg border bg-muted/20 p-3.5 sm:grid-cols-3">
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="pg-pid">Polygon 题目 ID</Label>
              <Input id="pg-pid" v-model="polygonProblemId" placeholder="例如：384920" />
            </div>
            <div class="space-y-1.5">
              <Label for="pg-label">题号（可选）</Label>
              <Input id="pg-label" v-model="polygonLabel" placeholder="留空自动顺延" />
            </div>
          </div>

          <!-- 模式 B：整场 Polygon 比赛 -->
          <div v-else class="space-y-3 rounded-lg border bg-muted/20 p-3.5">
            <div class="flex flex-wrap items-end gap-2">
              <div class="min-w-0 flex-1 space-y-1.5">
                <Label for="pg-cid">Polygon 比赛 ID</Label>
                <Input id="pg-cid" v-model="polygonContestId" placeholder="例如：48291" />
              </div>
              <Button
                variant="outline"
                :disabled="polygonPreviewLoading"
                @click="handlePreviewPolygonContest"
              >
                <Loader2 v-if="polygonPreviewLoading" class="size-4 animate-spin" />
                <RefreshCw v-else class="size-4" />
                获取题目列表
              </Button>
            </div>

            <div v-if="polygonPreviewItems.length > 0" class="space-y-2">
              <div class="flex items-center justify-between text-xs">
                <label class="inline-flex cursor-pointer items-center gap-2 font-medium">
                  <Checkbox
                    :model-value="polygonSelectedIds.size === polygonPreviewItems.length"
                    @update:model-value="(v: boolean | 'indeterminate') => toggleAllPolygonItems(v === true)"
                  />
                  <span>勾选要导入的题目（已选 {{ polygonSelectedIds.size }} / {{ polygonPreviewItems.length }}）</span>
                </label>
              </div>
              <div class="max-h-52 divide-y overflow-y-auto rounded-md border bg-background">
                <label
                  v-for="item in polygonPreviewItems"
                  :key="item.problem_id"
                  class="flex cursor-pointer items-center justify-between gap-3 px-3 py-2 text-xs hover:bg-muted/40"
                >
                  <div class="flex min-w-0 items-center gap-2.5">
                    <Checkbox
                      :model-value="polygonSelectedIds.has(item.problem_id)"
                      @update:model-value="(v: boolean | 'indeterminate') => togglePolygonItem(item.problem_id, v === true)"
                    />
                    <Badge variant="outline" class="font-mono">{{ item.label }}</Badge>
                    <span class="truncate font-medium">{{ item.name }}</span>
                  </div>
                  <div class="shrink-0 font-mono text-[11px] text-muted-foreground">
                    #{{ item.problem_id }}<template v-if="item.revision"> · r{{ item.revision }}</template>
                  </div>
                </label>
              </div>
            </div>
          </div>

          <label
            class="flex items-center gap-2 text-xs"
            :class="canPushToOj ? 'cursor-pointer' : 'cursor-not-allowed opacity-60'"
          >
            <Checkbox
              :model-value="polygonAutoPush"
              :disabled="!canPushToOj"
              @update:model-value="(v: boolean | 'indeterminate') => (polygonAutoPush = v === true)"
            />
            <span>拉取并转换完成后立即推送到 OJ{{ canPushToOj ? '' : '（需先关联并同步 OJ 比赛）' }}</span>
          </label>

          <div
            v-if="polygonErrors.length > 0"
            class="space-y-1 rounded-md border border-destructive/30 bg-destructive/10 p-3 text-xs text-destructive"
          >
            <div class="font-medium">以下题目拉取失败（请确认在 Polygon 中已 Build Full Package）：</div>
            <ul class="list-disc space-y-0.5 pl-4">
              <li v-for="(e, i) in polygonErrors" :key="i">{{ e }}</li>
            </ul>
          </div>
        </div>

        <DialogFooter>
          <Button variant="outline" :disabled="polygonImporting" @click="polygonOpen = false">取消</Button>
          <Button :disabled="polygonImporting" @click="submitPolygonImport">
            <Loader2 v-if="polygonImporting" class="size-4 animate-spin" />
            <CloudDownload v-else class="size-4" />
            {{ polygonMode === 'single' ? '拉取并转换题目' : `批量拉取并转换（${polygonSelectedIds.size}）` }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- 弹窗 3：编辑题目元信息（自动重打包） -->
    <Dialog v-model:open="editOpen">
      <DialogContent class="max-w-lg">
        <DialogHeader>
          <DialogTitle>编辑题目信息</DialogTitle>
          <DialogDescription>
            修改题号、名称、气球色或时空限制后，系统会基于原始题包自动重新生成
            <strong>{{ targetOjLabel }}</strong> 题包。
          </DialogDescription>
        </DialogHeader>

        <div v-if="editTarget" class="space-y-4 py-2">
          <div class="grid gap-3 sm:grid-cols-3">
            <div class="space-y-1.5">
              <Label for="edit-label">题号</Label>
              <Input id="edit-label" v-model="editLabel" placeholder="A" />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="edit-title">题目名称</Label>
              <Input id="edit-title" v-model="editTitle" placeholder="题目标题" />
            </div>
          </div>

          <div class="space-y-1.5">
            <Label>气球颜色</Label>
            <div class="flex flex-wrap items-center gap-2">
              <input
                v-model="editColor"
                type="color"
                class="h-8 w-10 cursor-pointer rounded border bg-background p-0.5"
              />
              <Input v-model="editColor" class="w-28 font-mono text-xs" placeholder="#ef4444" />
              <div class="flex flex-wrap items-center gap-1.5">
                <button
                  v-for="c in BALLOON_PRESETS"
                  :key="c"
                  type="button"
                  class="size-5 rounded-full border transition-transform hover:scale-110"
                  :class="editColor.toLowerCase() === c ? 'ring-2 ring-primary ring-offset-1' : ''"
                  :style="{ backgroundColor: c }"
                  :title="c"
                  @click="editColor = c"
                />
              </div>
            </div>
          </div>

          <div class="grid gap-3 sm:grid-cols-2">
            <div class="space-y-1.5">
              <Label for="edit-tl">时间限制（ms）</Label>
              <Input id="edit-tl" v-model="editTimeLimitMs" type="number" min="100" step="100" />
            </div>
            <div class="space-y-1.5">
              <Label for="edit-ml">内存限制（MB）</Label>
              <Input id="edit-ml" v-model="editMemoryLimitMb" type="number" min="16" step="16" />
            </div>
          </div>

          <div class="flex items-center justify-between rounded-md bg-muted/40 px-3 py-2 text-xs text-muted-foreground">
            <span>原始题包备份（{{ sourceBadgeLabel(editTarget.source_type) }}）</span>
            <a
              :href="getProblemPackageDownloadUrl(contestId, editTarget.id, 'source')"
              class="inline-flex items-center gap-1 font-medium text-primary hover:underline"
            >
              <Download class="size-3.5" />
              下载原始 ZIP
            </a>
          </div>
        </div>

        <DialogFooter>
          <Button variant="outline" :disabled="editSaving" @click="editOpen = false">取消</Button>
          <Button :disabled="editSaving" @click="submitEdit">
            <Loader2 v-if="editSaving" class="size-4 animate-spin" />
            保存并重新打包
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <!-- 删除确认 -->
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
