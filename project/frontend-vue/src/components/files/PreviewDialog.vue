<script setup lang="ts">
// 预览对话框（05 §9）：图片 / 文本 / markdown / PDF / CSV / Excel (.xlsx/.xls) 表格；不支持的类型提示下载
import { computed, ref, watch } from 'vue'
import { Download, FileText } from 'lucide-vue-next'
import * as XLSX from 'xlsx'

import { fileDownloadUrl, filePreviewUrl } from '@/api/files'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { renderMarkdown } from '@/lib/markdown'
import type { FileNode } from '@/types/file'

const props = defineProps<{
  open: boolean
  file: FileNode | null
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
}>()

const MAX_PREVIEW_ROWS = 200

const textContent = ref('')
const mdHtml = ref('')
const sheetNames = ref<string[]>([])
const activeSheet = ref('')
const sheetDataMap = ref<Record<string, { columns: string[]; rows: string[][]; totalRows: number }>>({})
const textLoading = ref(false)
const textError = ref('')

const ext = computed(() => props.file?.name.split('.').pop()?.toLowerCase() ?? '')

const isImage = computed(() => ['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg'].includes(ext.value))
const isPdf = computed(() => ext.value === 'pdf')
const isMarkdown = computed(() => ext.value === 'md' || ext.value === 'markdown')
const isCsv = computed(() => ext.value === 'csv')
const isExcel = computed(() => ext.value === 'xlsx' || ext.value === 'xls')
const isTable = computed(() => isCsv.value || isExcel.value)
const isText = computed(
  () =>
    ['txt', 'json', 'log', 'yml', 'yaml', 'xml', 'html', 'css', 'js', 'ts', 'py', 'java', 'c', 'cpp', 'sql', 'ini', 'conf'].includes(ext.value) ||
    ext.value === '',
)

const currentTable = computed(() => {
  if (!activeSheet.value) return { columns: [], rows: [], totalRows: 0 }
  return sheetDataMap.value[activeSheet.value] ?? { columns: [], rows: [], totalRows: 0 }
})

const previewUrl = computed(() => (props.file ? filePreviewUrl(props.file.path) : ''))
const downloadUrl = computed(() => (props.file ? fileDownloadUrl(props.file.path) : ''))

function parseCsv(text: string): { columns: string[]; rows: string[][]; totalRows: number } {
  const lines = text.split(/\r?\n/).filter((l) => l.trim() !== '')
  const parsed = lines.map((line) => {
    const cells: string[] = []
    let cur = ''
    let inQ = false
    for (let i = 0; i < line.length; i++) {
      const ch = line[i]
      if (inQ) {
        if (ch === '"') {
          if (line[i + 1] === '"') {
            cur += '"'
            i++
          } else {
            inQ = false
          }
        } else {
          cur += ch
        }
      } else if (ch === '"') {
        inQ = true
      } else if (ch === ',') {
        cells.push(cur)
        cur = ''
      } else {
        cur += ch
      }
    }
    cells.push(cur)
    return cells
  })
  if (parsed.length === 0) return { columns: [], rows: [], totalRows: 0 }
  const body = parsed.slice(1)
  return { columns: parsed[0], rows: body.slice(0, MAX_PREVIEW_ROWS), totalRows: body.length }
}

function parseExcelBuffer(buffer: ArrayBuffer) {
  const wb = XLSX.read(buffer, { type: 'array', cellDates: true })
  const map: Record<string, { columns: string[]; rows: string[][]; totalRows: number }> = {}
  for (const name of wb.SheetNames) {
    const sheet = wb.Sheets[name]
    const matrix = XLSX.utils.sheet_to_json<unknown[]>(sheet, { header: 1, defval: '' })
    if (matrix.length === 0) {
      map[name] = { columns: [], rows: [], totalRows: 0 }
    } else {
      const columns = (matrix[0] ?? []).map((v) => String(v ?? ''))
      const body = matrix.slice(1)
      const rows = body.slice(0, MAX_PREVIEW_ROWS).map((row) =>
        columns.map((_, ci) => {
          const v = row[ci]
          if (v instanceof Date) return v.toISOString().slice(0, 10)
          return v === null || v === undefined ? '' : String(v)
        }),
      )
      map[name] = { columns, rows, totalRows: body.length }
    }
  }
  sheetNames.value = wb.SheetNames
  sheetDataMap.value = map
  activeSheet.value = wb.SheetNames[0] ?? ''
}

watch(
  () => [props.open, props.file] as const,
  async ([open, file]) => {
    textContent.value = ''
    mdHtml.value = ''
    sheetNames.value = []
    activeSheet.value = ''
    sheetDataMap.value = {}
    textError.value = ''
    if (!open || !file) return
    if (isMarkdown.value || isText.value || isCsv.value || isExcel.value) {
      textLoading.value = true
      try {
        const res = await fetch(filePreviewUrl(file.path), { credentials: 'same-origin' })
        if (!res.ok) throw new Error(`加载失败（HTTP ${res.status}）`)
        if (isExcel.value) {
          const buf = await res.arrayBuffer()
          parseExcelBuffer(buf)
        } else {
          const text = await res.text()
          if (isMarkdown.value) {
            mdHtml.value = renderMarkdown(text)
          } else if (isCsv.value) {
            const parsed = parseCsv(text)
            sheetNames.value = ['CSV']
            sheetDataMap.value = { CSV: parsed }
            activeSheet.value = 'CSV'
          } else {
            textContent.value = text
          }
        }
      } catch (err) {
        textError.value = (err as Error).message
      } finally {
        textLoading.value = false
      }
    }
  },
)

function formatSize(bytes: number | null): string {
  if (bytes === null || bytes === undefined) return '未知大小'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-4xl">
      <DialogHeader>
        <DialogTitle class="truncate pr-8">{{ file?.name }}</DialogTitle>
        <DialogDescription class="sr-only">文件内容在线预览</DialogDescription>
      </DialogHeader>

      <div class="min-h-[120px]">
        <!-- 图片 -->
        <img
          v-if="file && isImage"
          :src="previewUrl"
          :alt="file.name"
          class="mx-auto max-h-[70vh] max-w-full rounded-md object-contain"
        />

        <!-- PDF -->
        <iframe v-else-if="file && isPdf" :src="previewUrl" class="h-[70vh] w-full rounded-md border" :title="file.name" />

        <!-- 加载中 / 错误 -->
        <div v-else-if="textLoading" class="flex flex-col items-center justify-center gap-3 py-12">
          <div class="size-8 animate-spin rounded-full border-2 border-primary border-t-transparent" />
          <p class="text-sm text-muted-foreground">加载预览中...</p>
        </div>
        <div v-else-if="textError" class="flex flex-col items-center justify-center gap-3 py-12">
          <p class="text-sm text-destructive">{{ textError }}</p>
        </div>

        <!-- Markdown -->
        <div
          v-else-if="file && isMarkdown"
          v-html="mdHtml"
          class="max-h-[70vh] overflow-auto rounded-md bg-card p-4 text-foreground [&_code]:text-[13px]"
        />

        <!-- CSV / Excel 表格 -->
        <div v-else-if="file && isTable" class="space-y-2.5">
          <div v-if="sheetNames.length > 1" class="flex flex-wrap items-center gap-1.5">
            <button
              v-for="name in sheetNames"
              :key="name"
              type="button"
              class="rounded-md border px-2.5 py-1 text-xs font-medium transition-colors"
              :class="
                activeSheet === name
                  ? 'border-primary bg-primary/10 text-primary'
                  : 'border-border bg-muted/40 text-muted-foreground hover:text-foreground'
              "
              @click="activeSheet = name"
            >
              {{ name }}
            </button>
          </div>
          <div v-if="currentTable.columns.length === 0" class="rounded-md border py-10 text-center text-sm text-muted-foreground">
            该工作表为空
          </div>
          <div v-else class="max-h-[65vh] overflow-auto rounded-md border">
            <table class="w-full border-collapse text-[13px]">
              <thead class="sticky top-0 bg-muted/90 backdrop-blur-sm">
                <tr>
                  <th scope="col" v-for="(c, i) in currentTable.columns" :key="i" class="border-b px-3 py-2 text-left font-medium whitespace-nowrap">
                    {{ c || `列 ${i + 1}` }}
                  </th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(row, ri) in currentTable.rows" :key="ri" class="odd:bg-muted/30">
                  <td v-for="(cell, ci) in row" :key="ci" class="border-b px-3 py-1.5 whitespace-nowrap">
                    {{ cell }}
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-if="currentTable.totalRows > 0" class="text-xs text-muted-foreground">
            共 {{ currentTable.totalRows }} 行数据
            <span v-if="currentTable.totalRows > MAX_PREVIEW_ROWS">（当前仅预览前 {{ MAX_PREVIEW_ROWS }} 行）</span>
          </p>
        </div>

        <!-- 纯文本 -->
        <pre
          v-else-if="file && isText"
          class="max-h-[70vh] overflow-auto whitespace-pre-wrap rounded-md bg-muted/40 p-4 font-mono text-[13px] leading-relaxed"
        >{{ textContent }}</pre>

        <!-- 不支持的类型 -->
        <div v-else class="flex flex-col items-center justify-center gap-4 py-12">
          <FileText class="size-16 text-muted-foreground/40" />
          <p class="text-sm text-foreground">{{ file?.name }}</p>
          <p class="text-xs text-muted-foreground">{{ formatSize(file?.size ?? null) }}</p>
          <p class="text-xs text-muted-foreground">该文件类型暂不支持在线预览，请下载查看。</p>
        </div>
      </div>

      <div class="flex items-center justify-between border-t pt-3">
        <span class="text-xs text-muted-foreground">{{ formatSize(file?.size ?? null) }}</span>
        <a
          :href="downloadUrl"
          download
          class="inline-flex h-8 items-center gap-2 rounded-md border border-input bg-background px-3 text-xs font-medium shadow-sm transition-colors hover:bg-accent hover:text-accent-foreground"
        >
          <Download class="size-3.5" />
          下载文件
        </a>
      </div>
    </DialogContent>
  </Dialog>
</template>
