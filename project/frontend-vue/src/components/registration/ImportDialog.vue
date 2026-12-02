<script setup lang="ts">
// 批量导入 Dialog（05 §3.2）：CSV/Excel 解析 + 字段映射预览（移植自 React ImportDialog）
import { computed, ref, watch } from 'vue'

import { CheckCircle2, FileSpreadsheet, FolderOpen, Loader2, RefreshCw, Search, Upload, XCircle } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { collectSpreadsheetFiles, fetchFileAsFile, getFileTree } from '@/api/files'
import { importRecords } from '@/api/registration'
import { buildImportData, parseFile } from '@/lib/import-parser'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
import type { FileNode } from '@/types/file'
import type { ColumnMatch, ParseResult } from '@/types/registration'
import type { FieldDef } from '@/types/templates'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'

const props = defineProps<{
  open: boolean
  formId: number
  fields: FieldDef[]
  defaultSource?: string
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  imported: []
}>()

type Step = 'upload' | 'preview' | 'importing' | 'result'
type ImportOrigin = 'local' | 'files'

const step = ref<Step>('upload')
const origin = ref<ImportOrigin>('local')
const parseResult = ref<ParseResult | null>(null)
const matches = ref<ColumnMatch[]>([])
const errors = ref<Array<{ row: number; message: string }>>([])
const source = ref(props.defaultSource ?? '')
const importing = ref(false)
const mode = ref<'append' | 'replace'>('append')
const isDragging = ref(false)

// ─── 从资料管理选择表格 ──────────────────────────────────────
const repoFiles = ref<FileNode[]>([])
const repoLoading = ref(false)
const repoError = ref('')
const repoSearch = ref('')
const repoPickingPath = ref<string | null>(null)

const filteredRepoFiles = computed(() => {
  const q = repoSearch.value.trim().toLowerCase()
  if (!q) return repoFiles.value
  return repoFiles.value.filter(
    (f) => f.name.toLowerCase().includes(q) || f.path.toLowerCase().includes(q),
  )
})

async function loadRepoFiles() {
  repoLoading.value = true
  repoError.value = ''
  try {
    const tree = await getFileTree()
    repoFiles.value = collectSpreadsheetFiles(tree)
  } catch (err) {
    repoError.value = (err as Error).message || '加载资料列表失败'
  } finally {
    repoLoading.value = false
  }
}

async function selectRepoFile(node: FileNode) {
  if (repoPickingPath.value) return
  repoPickingPath.value = node.path
  try {
    const file = await fetchFileAsFile(node.path, node.name)
    await processFile(file)
  } catch (err) {
    toast.error(`读取「${node.name}」失败：${(err as Error).message}`)
  } finally {
    repoPickingPath.value = null
  }
}

function formatFileSize(bytes: number | null): string {
  if (bytes === null || bytes === undefined) return ''
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

function parentFolderOf(path: string): string {
  const idx = path.lastIndexOf('/')
  return idx > 0 ? path.slice(0, idx) : '根目录'
}

function switchOrigin(next: ImportOrigin) {
  origin.value = next
  if (next === 'files' && repoFiles.value.length === 0 && !repoLoading.value) {
    void loadRepoFiles()
  }
}

function reset() {
  step.value = 'upload'
  origin.value = 'local'
  mode.value = 'append'
  parseResult.value = null
  matches.value = []
  errors.value = []
  source.value = props.defaultSource ?? ''
  isDragging.value = false
  repoSearch.value = ''
  repoPickingPath.value = null
}

function handleOpenChange(open: boolean) {
  if (!open) reset()
  emit('update:open', open)
}

/**
 * open 变 false 而 reset 没被调用时（父组件把 frozen 表已打开的弹窗强制关掉），
 * 也要清掉上一次的草稿/解析结果。见 AddRecordDialog 里的同名 watch。
 */
watch(
  () => props.open,
  (open, wasOpen) => {
    if (!open && wasOpen) reset()
  },
)

function preventDefaults(e: DragEvent) {
  e.preventDefault()
  e.stopPropagation()
}

function onDragEnter(e: DragEvent) {
  preventDefaults(e)
  if (e.dataTransfer?.types.includes('Files')) {
    isDragging.value = true
  }
}

function onDragOver(e: DragEvent) {
  preventDefaults(e)
  if (e.dataTransfer) {
    // dragover 必须 preventDefault 才能触发 drop
    e.dataTransfer.dropEffect = 'copy'
  }
}

function onDragLeave(e: DragEvent) {
  preventDefaults(e)
  // 只有真正离开 dropzone 才取消高亮（不是从子元素回到容器内）
  const target = e.currentTarget as HTMLElement
  if (e.relatedTarget && target.contains(e.relatedTarget as Node)) return
  isDragging.value = false
}

async function onDrop(e: DragEvent) {
  preventDefaults(e)
  isDragging.value = false
  const file = e.dataTransfer?.files?.[0]
  if (!file) return
  await processFile(file)
}

async function processFile(file: File) {
  // 来源名自动取文件名（去扩展名）
  source.value = file.name.replace(/\.(xlsx|xls|csv)$/i, '')

  try {
    const result = await parseFile(file)
    if (result.totalRows === 0) {
      toast.error('文件为空，请检查文件内容')
      return
    }
    parseResult.value = result
    // 按 label 精确匹配自动映射，用户可覆盖
    matches.value = props.fields.map((field) => {
      const trimmedHeaders = result.headers.map((h) => h.trim())
      const idx = trimmedHeaders.findIndex((h) => h === field.label.trim())
      return { field, matchedHeader: idx >= 0 ? result.headers[idx] : null }
    })
    step.value = 'preview'
  } catch {
    toast.error('文件解析失败，请检查文件格式')
  }
}

async function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  await processFile(file)
}

function handleMatchChange(fieldKey: string, header: string | null) {
  matches.value = matches.value.map((m) =>
    m.field.key === fieldKey ? { ...m, matchedHeader: header } : m,
  )
}

async function handleImport() {
  if (!parseResult.value || !source.value.trim()) return
  step.value = 'importing'
  importing.value = true
  try {
    const data = buildImportData(parseResult.value.rows, matches.value)
    const result = await importRecords(props.formId, {
      source: source.value.trim(),
      records: data,
      mode: mode.value,
    })
    const replaceMsg = result.replaced ? `（已替换「${source.value.trim()}」的 ${result.old_count} 条旧数据）` : ''
    if (result.error_count === 0) {
      toast.success(`成功导入 ${result.success_count} 条数据${replaceMsg}`)
      emit('imported')
      handleOpenChange(false)
    } else if (result.success_count === 0) {
      toast.error(`导入失败：${result.error_count} 行数据格式错误`)
      errors.value = result.errors
      step.value = 'result'
    } else {
      toast.info(`导入完成：${result.success_count} 条成功，${result.error_count} 条失败${replaceMsg}`)
      errors.value = result.errors
      step.value = 'result'
    }
  } catch (err) {
    toastErrorUnlessFrozen(err, '导入失败，请重试')
    step.value = 'preview'
  } finally {
    importing.value = false
  }
}

const matchedCount = () => matches.value.filter((m) => m.matchedHeader !== null).length
const previewRows = () => parseResult.value?.rows.slice(0, 5) ?? []
const activeMatches = () => matches.value.filter((m) => m.matchedHeader !== null)
</script>

<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent class="max-w-2xl">
      <DialogHeader>
        <DialogTitle>导入数据</DialogTitle>
        <DialogDescription>上传 Excel 或 CSV 文件，手动指定列与字段的对应关系</DialogDescription>
      </DialogHeader>

      <!-- 选择文件：本地上传 / 从资料管理导入 -->
      <div v-if="step === 'upload'" class="space-y-4">
        <div class="grid grid-cols-2 gap-1 rounded-lg bg-muted p-1">
          <button
            type="button"
            class="flex items-center justify-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-medium transition-colors"
            :class="
              origin === 'local'
                ? 'bg-background text-foreground shadow-sm'
                : 'text-muted-foreground hover:text-foreground'
            "
            @click="switchOrigin('local')"
          >
            <Upload class="size-3.5" />
            本地上传
          </button>
          <button
            type="button"
            class="flex items-center justify-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-medium transition-colors"
            :class="
              origin === 'files'
                ? 'bg-background text-foreground shadow-sm'
                : 'text-muted-foreground hover:text-foreground'
            "
            @click="switchOrigin('files')"
          >
            <FolderOpen class="size-3.5" />
            从资料管理导入
          </button>
        </div>

        <!-- 本地上传 -->
        <label
          v-if="origin === 'local'"
          class="flex cursor-pointer flex-col items-center gap-2 rounded-lg border-2 border-dashed p-10 text-center transition-colors hover:border-primary/50"
          :class="isDragging ? 'border-primary bg-primary/10 ring-2 ring-primary/30' : 'border-input'"
          @dragenter="onDragEnter"
          @dragover="onDragOver"
          @dragleave="onDragLeave"
          @drop="onDrop"
        >
          <input type="file" accept=".xlsx,.xls,.csv" class="hidden" @change="onFileChange" />
          <Upload class="size-10" :class="isDragging ? 'text-primary' : 'text-muted-foreground'" />
          <span class="text-sm font-medium">
            {{ isDragging ? '松开鼠标以上传文件' : '拖拽文件到此处，或点击选择文件' }}
          </span>
          <span class="text-xs text-muted-foreground">支持 .xlsx, .xls, .csv 格式</span>
        </label>

        <!-- 从资料管理导入 -->
        <div v-else class="space-y-3">
          <div class="flex items-center gap-2">
            <div class="relative flex-1">
              <Search class="pointer-events-none absolute left-2.5 top-1/2 size-3.5 -translate-y-1/2 text-muted-foreground" />
              <Input
                v-model="repoSearch"
                placeholder="搜索资料管理中的 Excel / CSV 文件..."
                class="h-8 pl-8 text-xs"
              />
            </div>
            <Button variant="outline" size="sm" class="h-8" :disabled="repoLoading" @click="loadRepoFiles">
              <RefreshCw class="size-3.5" :class="repoLoading && 'animate-spin'" />
              刷新
            </Button>
          </div>

          <div v-if="repoLoading" class="flex items-center justify-center gap-2 rounded-lg border py-10 text-xs text-muted-foreground">
            <Loader2 class="size-4 animate-spin" />
            正在读取资料管理中的表格文件...
          </div>

          <div v-else-if="repoError" class="rounded-lg border border-destructive/30 bg-destructive/5 p-4 text-center text-xs text-destructive">
            {{ repoError }}
          </div>

          <div v-else-if="repoFiles.length === 0" class="flex flex-col items-center gap-2 rounded-lg border border-dashed py-10 text-center">
            <FileSpreadsheet class="size-8 text-muted-foreground/40" />
            <p class="text-sm font-medium text-foreground">资料管理中暂无可导入的表格</p>
            <p class="text-xs text-muted-foreground">请先在「资料管理」中上传 .xlsx、.xls 或 .csv 文件</p>
          </div>

          <div v-else-if="filteredRepoFiles.length === 0" class="rounded-lg border py-8 text-center text-xs text-muted-foreground">
            没有匹配的表格文件
          </div>

          <div v-else class="max-h-64 divide-y overflow-y-auto rounded-lg border">
            <button
              v-for="node in filteredRepoFiles"
              :key="node.path"
              type="button"
              class="flex w-full items-center gap-3 px-3.5 py-2.5 text-left transition-colors hover:bg-muted/50 disabled:opacity-60"
              :disabled="repoPickingPath !== null"
              @click="selectRepoFile(node)"
            >
              <span class="flex size-8 shrink-0 items-center justify-center rounded-md bg-emerald-500/15 text-emerald-600 dark:text-emerald-400">
                <Loader2 v-if="repoPickingPath === node.path" class="size-4 animate-spin" />
                <FileSpreadsheet v-else class="size-4" />
              </span>
              <div class="min-w-0 flex-1">
                <p class="truncate text-sm font-medium text-foreground">{{ node.name }}</p>
                <p class="truncate text-xs text-muted-foreground">{{ parentFolderOf(node.path) }}</p>
              </div>
              <span class="shrink-0 text-xs tabular-nums text-muted-foreground">
                {{ formatFileSize(node.size) }}
              </span>
            </button>
          </div>
        </div>
      </div>

      <!-- 映射预览 -->
      <div v-else-if="step === 'preview' && parseResult" class="space-y-4">
        <div class="space-y-1.5">
          <Label>来源名称 *</Label>
          <p class="text-xs text-muted-foreground">
            标识数据来源（如学校名称），追加选手可沿用原来源及分组。
          </p>
          <Input v-model="source" placeholder="如：XX大学、YY学院" />
        </div>

        <div class="space-y-1.5">
          <Label>导入方式</Label>
          <Select v-model="mode" :options="[{ value: 'append', label: '追加新选手' }, { value: 'replace', label: '替换该来源' }]" />
          <p class="text-xs text-muted-foreground">
            {{ mode === 'append' ? '只新增记录，不改已有选手。重复导入同一批数据会重复新增，请核对后提交。' : '删除该来源的旧记录后导入。仅准备期且未生成账号或排座时可用。' }}
          </p>
        </div>

        <div class="space-y-2">
          <h4 class="text-sm font-medium">列映射</h4>
          <p class="text-xs text-muted-foreground">为每个字段选择对应的 Excel 列</p>
          <div class="grid gap-2">
            <div v-for="m in matches" :key="m.field.key" class="flex items-center gap-3">
              <span class="w-28 shrink-0 truncate text-sm" :title="m.field.label">
                {{ m.field.label }}
                <span v-if="m.field.required" class="ml-0.5 text-destructive">*</span>
              </span>
              <span class="text-xs text-muted-foreground">←</span>
              <Select
                class="h-8 flex-1 text-sm"
                :model-value="m.matchedHeader ?? '__none__'"
                :options="[{ value: '__none__', label: '— 不导入 —' }, ...parseResult.headers.map((h) => ({ value: h, label: h }))]"
                @update:model-value="handleMatchChange(m.field.key, $event === '__none__' ? null : $event)"
              />
              <CheckCircle2 v-if="m.matchedHeader" class="size-4 shrink-0 text-success" />
              <XCircle v-else class="size-4 shrink-0 text-muted-foreground/30" />
            </div>
          </div>
          <p class="text-xs text-muted-foreground">
            已匹配 {{ matchedCount() }}/{{ matches.length }} 个字段
          </p>
        </div>

        <div v-if="activeMatches().length > 0" class="space-y-2">
          <h4 class="text-sm font-medium">数据预览（前 5 行）</h4>
          <div class="overflow-x-auto rounded-md border">
            <table class="w-full text-xs">
              <thead>
                <tr class="border-b bg-muted/50">
                  <th scope="col"
                    v-for="m in activeMatches()"
                    :key="m.field.key"
                    class="px-3 py-2 text-left font-medium"
                  >
                    {{ m.field.label }}
                  </th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(row, i) in previewRows()" :key="i" class="border-b last:border-0">
                  <td v-for="m in activeMatches()" :key="m.field.key" class="max-w-[200px] truncate px-3 py-1.5">
                    {{ String(row[m.matchedHeader!] ?? '') }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>

        <p class="text-sm text-muted-foreground">共 {{ parseResult.totalRows }} 行数据待导入</p>

        <div class="flex justify-end gap-2">
          <Button variant="outline" @click="reset">取消</Button>
          <Button
            :disabled="matchedCount() === 0 || !source.trim() || importing"
            @click="handleImport"
          >
            <Loader2 v-if="importing" class="size-4 animate-spin" />
            确认导入 {{ parseResult.totalRows }} 行数据
          </Button>
        </div>
      </div>

      <!-- 导入中 -->
      <div v-else-if="step === 'importing'" class="flex flex-col items-center py-8">
        <Loader2 class="size-8 animate-spin text-primary" />
        <p class="mt-4 text-sm text-muted-foreground">正在导入...</p>
      </div>

      <!-- 结果 -->
      <div v-else-if="step === 'result'" class="space-y-4">
        <div class="space-y-2">
          <h4 class="text-sm font-medium text-destructive">以下行导入失败</h4>
          <div class="max-h-[200px] overflow-y-auto rounded-md border">
            <table class="w-full text-xs">
              <thead>
                <tr class="border-b bg-muted/50">
                  <th scope="col" class="w-16 px-3 py-2 text-left font-medium">行号</th>
                  <th scope="col" class="px-3 py-2 text-left font-medium">错误原因</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(err, i) in errors" :key="i" class="border-b last:border-0">
                  <td class="px-3 py-1.5">{{ err.row }}</td>
                  <td class="px-3 py-1.5 text-destructive">{{ err.message }}</td>
                </tr>
              </tbody>
            </table>
          </div>
        </div>
        <div class="flex justify-end">
          <Button @click="handleOpenChange(false)">关闭</Button>
        </div>
      </div>
    </DialogContent>
  </Dialog>
</template>
