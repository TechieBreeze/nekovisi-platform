<script setup lang="ts">
// 预览对话框（05 §9）：图片 / 文本 / markdown / PDF / CSV 表格 / JSON；不支持的类型提示下载
import { computed, ref, watch } from 'vue'
import { Download, FileText } from 'lucide-vue-next'

import { fileDownloadUrl, filePreviewUrl } from '@/api/files'
import {
  Dialog,
  DialogContent,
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

const textContent = ref('')
const mdHtml = ref('')
const csvRows = ref<string[][]>([])
const csvColumns = ref<string[]>([])
const textLoading = ref(false)
const textError = ref('')

const ext = computed(() => props.file?.name.split('.').pop()?.toLowerCase() ?? '')

const isImage = computed(() => ['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg'].includes(ext.value))
const isPdf = computed(() => ext.value === 'pdf')
const isMarkdown = computed(() => ext.value === 'md' || ext.value === 'markdown')
const isCsv = computed(() => ext.value === 'csv')
const isText = computed(
  () => ['txt', 'json', 'log', 'yml', 'yaml', 'xml', 'html', 'css', 'js', 'ts', 'py', 'java', 'c', 'cpp', 'sql', 'ini', 'conf'].includes(ext.value) || ext.value === '',
)

const previewUrl = computed(() => (props.file ? filePreviewUrl(props.file.path) : ''))
const downloadUrl = computed(() => (props.file ? fileDownloadUrl(props.file.path) : ''))

function parseCsv(text: string): { columns: string[]; rows: string[][] } {
  // 简易 CSV 解析（逗号分隔 + 引号包裹），预览足够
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
  if (parsed.length === 0) return { columns: [], rows: [] }
  return { columns: parsed[0], rows: parsed.slice(1).slice(0, 200) }
}

watch(
  () => [props.open, props.file] as const,
  async ([open, file]) => {
    textContent.value = ''
    mdHtml.value = ''
    csvRows.value = []
    csvColumns.value = []
    textError.value = ''
    if (!open || !file) return
    if (isMarkdown.value || isText.value || isCsv.value) {
      textLoading.value = true
      try {
        const res = await fetch(filePreviewUrl(file.path))
        if (!res.ok) throw new Error(`加载失败（HTTP ${res.status}）`)
        const text = await res.text()
        if (isMarkdown.value) {
          mdHtml.value = renderMarkdown(text)
        } else if (isCsv.value) {
          const { columns, rows } = parseCsv(text)
          csvColumns.value = columns
          csvRows.value = rows
        } else {
          textContent.value = text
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
    <DialogContent class="max-w-3xl">
      <DialogHeader>
        <DialogTitle class="truncate pr-8">{{ file?.name }}</DialogTitle>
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

        <!-- Markdown -->
        <div
          v-else-if="file && isMarkdown"
          v-html="mdHtml"
          class="max-h-[70vh] overflow-auto rounded-md bg-card p-4 text-foreground [&_code]:text-[13px]"
        />

        <!-- CSV 表格 -->
        <div v-else-if="file && isCsv" class="max-h-[70vh] overflow-auto rounded-md border">
          <table class="w-full border-collapse text-[13px]">
            <thead class="sticky top-0 bg-muted/80">
              <tr>
                <th v-for="(c, i) in csvColumns" :key="i" class="border-b px-3 py-2 text-left font-medium">
                  {{ c }}
                </th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(row, ri) in csvRows" :key="ri" class="odd:bg-muted/30">
                <td v-for="(cell, ci) in row" :key="ci" class="border-b px-3 py-1.5 whitespace-nowrap">
                  {{ cell }}
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <!-- 纯文本 -->
        <pre
          v-else-if="file && isText"
          class="max-h-[70vh] overflow-auto whitespace-pre-wrap rounded-md bg-muted/40 p-4 font-mono text-[13px] leading-relaxed"
        >{{ textContent }}</pre>

        <!-- 加载中 / 错误 / 不支持 -->
        <div v-else class="flex flex-col items-center justify-center gap-4 py-12">
          <template v-if="textLoading">
            <div class="size-8 animate-spin rounded-full border-2 border-primary border-t-transparent" />
            <p class="text-sm text-muted-foreground">加载中...</p>
          </template>
          <template v-else-if="textError">
            <p class="text-sm text-destructive">{{ textError }}</p>
          </template>
          <template v-else>
            <FileText class="size-16 text-muted-foreground/40" />
            <p class="text-sm text-foreground">{{ file?.name }}</p>
            <p class="text-xs text-muted-foreground">{{ formatSize(file?.size ?? null) }}</p>
            <p class="text-xs text-muted-foreground">该文件类型暂不支持在线预览，请下载查看。</p>
          </template>
        </div>
      </div>

      <div class="flex justify-end border-t pt-3">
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
