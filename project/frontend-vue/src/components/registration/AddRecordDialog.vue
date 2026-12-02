<script setup lang="ts">
// 添加选手 Dialog（05 §3.2）：单条添加 / CSV·Excel 批量导入 双模式（移植自 React AddRecordDialog）
import { ref, watch } from 'vue'

import { Loader2, Upload } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { createRecord, importRecords } from '@/api/registration'
import { buildImportData, matchColumns, parseFile } from '@/lib/import-parser'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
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
  sources: string[]
  defaultSource?: string
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  created: []
}>()

type Mode = 'single' | 'csv'
type CsvStep = 'upload' | 'mapping' | 'importing'

const mode = ref<Mode>('single')
const sourceMode = ref<'existing' | 'new'>('existing')
const source = ref(props.defaultSource ?? '')
const newSource = ref('')
const formData = ref<Record<string, string>>({})
const csvStep = ref<CsvStep>('upload')
const importMode = ref<'append' | 'replace'>('append')
const parseResult = ref<ParseResult | null>(null)
const matches = ref<ColumnMatch[]>([])
const submitting = ref(false)

const effectiveSource = () => (sourceMode.value === 'new' ? newSource.value.trim() : source.value)

function reset() {
  formData.value = {}
  source.value = props.defaultSource ?? ''
  newSource.value = ''
  sourceMode.value = 'existing'
  mode.value = 'single'
  csvStep.value = 'upload'
  importMode.value = 'append'
  parseResult.value = null
  matches.value = []
}

function handleOpenChange(open: boolean) {
  if (!open) reset()
  emit('update:open', open)
}

/**
 * open 变 false 而 reset 没被调用时（父组件把 frozen 表已打开的弹窗强制关掉），
 * 也要清掉上一次的草稿。reka 的 Dialog 在关闭后仍留在 DOM 里，下次打开时若
 * 状态没重置，用户会看到上一位（可能是上一张表）的残留输入。
 */
watch(
  () => props.open,
  (open, wasOpen) => {
    if (!open && wasOpen) reset()
  },
)

async function handleSingleSubmit() {
  if (!effectiveSource()) {
    toast.error('请选择或输入来源名称')
    return
  }
  const data: Record<string, unknown> = {}
  for (const f of props.fields) data[f.key] = formData.value[f.key] || ''
  submitting.value = true
  try {
    await createRecord(props.formId, { data, source: effectiveSource() })
    toast.success('添加成功')
    emit('created')
    handleOpenChange(false)
  } catch (err) {
    toastErrorUnlessFrozen(err, '添加失败，请重试')
  } finally {
    submitting.value = false
  }
}

async function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (!effectiveSource()) {
    const name = file.name.replace(/\.(xlsx|xls|csv)$/i, '')
    if (sourceMode.value === 'new') newSource.value = name
    else source.value = name
  }
  try {
    const result = await parseFile(file)
    if (result.totalRows === 0) {
      toast.error('文件为空')
      return
    }
    parseResult.value = result
    matches.value = matchColumns(result.headers, props.fields)
    csvStep.value = 'mapping'
  } catch {
    toast.error('文件解析失败')
  }
}

function handleMatchChange(fieldKey: string, header: string | null) {
  matches.value = matches.value.map((m) =>
    m.field.key === fieldKey ? { ...m, matchedHeader: header } : m,
  )
}

async function handleCsvImport() {
  if (!parseResult.value || !effectiveSource()) return
  csvStep.value = 'importing'
  submitting.value = true
  try {
    const data = buildImportData(parseResult.value.rows, matches.value)
    const res = await importRecords(props.formId, {
      source: effectiveSource(),
      records: data,
      mode: importMode.value,
    })
    const msg = res.replaced ? `（已替换 ${res.old_count} 条旧数据）` : ''
    toast.success(`成功导入 ${res.success_count} 条数据${msg}`)
    emit('created')
    handleOpenChange(false)
  } catch (err) {
    toastErrorUnlessFrozen(err, '导入失败，请重试')
    csvStep.value = 'mapping'
  } finally {
    submitting.value = false
  }
}

const matchedCount = () => matches.value.filter((m) => m.matchedHeader !== null).length
</script>

<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent class="max-w-lg">
      <DialogHeader>
        <DialogTitle>添加选手</DialogTitle>
        <DialogDescription>单条添加或通过 CSV/Excel 批量导入</DialogDescription>
      </DialogHeader>

      <!-- 来源 -->
      <div class="space-y-2">
        <Label>来源名称 *</Label>
        <div class="flex gap-2 text-sm">
          <button
            type="button"
            :class="sourceMode === 'existing' ? 'bg-muted text-foreground' : 'text-muted-foreground hover:text-foreground'"
            class="rounded-md px-3 py-1 transition-colors"
            @click="sourceMode = 'existing'"
          >
            选择已有
          </button>
          <button
            type="button"
            :class="sourceMode === 'new' ? 'bg-muted text-foreground' : 'text-muted-foreground hover:text-foreground'"
            class="rounded-md px-3 py-1 transition-colors"
            @click="sourceMode = 'new'"
          >
            新建来源
          </button>
        </div>
        <Select
          v-if="sourceMode === 'existing'"
          :model-value="source"
          placeholder="— 选择来源 —"
          :options="sources.map((s) => ({ value: s, label: s }))"
          @update:model-value="source = $event"
        />
        <Input
          v-else
          v-model="newSource"
          placeholder="输入新来源名称，如：XX大学"
        />
      </div>

      <!-- 模式切换 -->
      <div class="flex gap-2 border-b pb-2">
        <Button
          :variant="mode === 'single' ? 'default' : 'ghost'"
          size="sm"
          @click="mode = 'single'; csvStep = 'upload'; parseResult = null"
        >
          单条添加
        </Button>
        <Button variant="ghost" size="sm" :class="mode === 'csv' ? 'bg-primary-muted text-foreground' : ''" @click="mode = 'csv'">
          CSV/Excel 导入
        </Button>
      </div>

      <!-- 单条 -->
      <div v-if="mode === 'single'" class="space-y-3">
        <div v-for="field in fields" :key="field.key" class="space-y-1">
          <Label>{{ field.label }}<span v-if="field.required" class="ml-0.5 text-destructive">*</span></Label>
          <Input v-model="formData[field.key]" :placeholder="field.label" />
        </div>
        <div class="flex justify-end">
          <Button :disabled="submitting" @click="handleSingleSubmit">
            <Loader2 v-if="submitting" class="size-4 animate-spin" />
            {{ submitting ? '添加中...' : '添加' }}
          </Button>
        </div>
      </div>

      <!-- CSV -->
      <div v-else class="space-y-3">
        <label
          v-if="csvStep === 'upload'"
          class="flex cursor-pointer flex-col items-center gap-2 rounded-lg border-2 border-dashed p-8 text-center transition-colors hover:border-primary/50"
        >
          <input type="file" accept=".xlsx,.xls,.csv" class="hidden" @change="onFileChange" />
          <Upload class="size-8 text-muted-foreground" />
          <span class="text-sm font-medium">拖拽文件到此处，或点击选择</span>
          <span class="text-xs text-muted-foreground">支持 .xlsx, .xls, .csv</span>
        </label>

        <div v-if="csvStep === 'mapping' && parseResult" class="space-y-3">
          <h4 class="text-sm font-medium">列映射（{{ parseResult.totalRows }} 行待导入）</h4>
          <div class="grid gap-2">
            <div v-for="m in matches" :key="m.field.key" class="flex items-center gap-2">
              <span class="w-24 shrink-0 truncate text-sm" :title="m.field.label">{{ m.field.label }}</span>
              <span class="text-xs text-muted-foreground">←</span>
              <Select
                class="h-8 flex-1 text-sm"
                :model-value="m.matchedHeader ?? '__none__'"
                :options="[{ value: '__none__', label: '— 不导入 —' }, ...parseResult.headers.map((h) => ({ value: h, label: h }))]"
                @update:model-value="handleMatchChange(m.field.key, $event === '__none__' ? null : $event)"
              />
            </div>
          </div>
          <p class="text-xs text-muted-foreground">已匹配 {{ matchedCount() }}/{{ matches.length }} 个字段</p>
          <div class="flex items-center gap-3 rounded-md bg-muted/50 px-3 py-2 text-xs">
            <span class="text-muted-foreground">导入方式：</span>
            <label class="inline-flex cursor-pointer items-center gap-1.5">
              <input v-model="importMode" type="radio" value="append" class="accent-primary" />
              <span>追加到该来源（保留已有选手，推荐）</span>
            </label>
            <label class="inline-flex cursor-pointer items-center gap-1.5">
              <input v-model="importMode" type="radio" value="replace" class="accent-primary" />
              <span>覆盖该来源旧数据</span>
            </label>
          </div>
          <div class="flex justify-between">
            <Button variant="ghost" size="sm" @click="csvStep = 'upload'; parseResult = null">重新选择</Button>
            <Button :disabled="matchedCount() === 0 || !effectiveSource() || submitting" @click="handleCsvImport">
              <Loader2 v-if="submitting" class="size-4 animate-spin" />
              确认导入 {{ parseResult.totalRows }} 行
            </Button>
          </div>
        </div>

        <div v-if="csvStep === 'importing'" class="flex flex-col items-center py-8">
          <Loader2 class="size-8 animate-spin text-primary" />
          <p class="mt-4 text-sm text-muted-foreground">正在导入...</p>
        </div>
      </div>
    </DialogContent>
  </Dialog>
</template>
