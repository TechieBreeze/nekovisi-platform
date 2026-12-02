<script setup lang="ts">
// 来源明细视图（05 §3.2）：该来源记录表 + 内联新增行 + EditableCell 编辑 + 导出 + 批量删除
import { computed, onMounted, ref, watch } from 'vue'

import { ArrowLeft, Download, Plus, Trash2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  createRecord,
  deleteRecords,
  downloadExport,
  listRecordsBySource,
  updateRecord,
} from '@/api/registration'
import { ConfirmDialog, EmptyState } from '@/components/common'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
import type { RegistrationForm, RegistrationRecord } from '@/types/registration'
import type { FieldDef } from '@/types/templates'

import EditableCell from './EditableCell.vue'

const props = defineProps<{
  form: RegistrationForm
  formId: number
  source: string
}>()

/** 冻结表整页只读：单元格、行内新增、批量删除、添加按钮全部禁用 */
const frozen = computed(() => props.form.frozen === true)

const emit = defineEmits<{
  back: []
}>()

const records = ref<RegistrationRecord[]>([])
const loading = ref(true)
const selectedIds = ref<Set<number>>(new Set())
const addingRow = ref(false)
const newRowData = ref<Record<string, string>>({})
const bulkDeleteOpen = ref(false)
const deleting = ref(false)

async function load() {
  loading.value = true
  try {
    records.value = await listRecordsBySource(props.formId, props.source)
  } catch {
    toast.error('加载来源数据失败')
  } finally {
    loading.value = false
  }
}

onMounted(load)
watch(() => props.source, load)

function toggleSelect(id: number) {
  const next = new Set(selectedIds.value)
  if (next.has(id)) next.delete(id)
  else next.add(id)
  selectedIds.value = next
}

function toggleAll(checked: boolean) {
  selectedIds.value = checked ? new Set(records.value.map((r) => r.id)) : new Set()
}

async function handleAddRow() {
  const data: Record<string, unknown> = {}
  for (const field of props.form.fields) {
    data[field.key] = newRowData.value[field.key] || ''
  }
  try {
    await createRecord(props.formId, { data, source: props.source })
    toast.success('添加成功')
    newRowData.value = {}
    addingRow.value = false
    await load()
  } catch (err) {
    toastErrorUnlessFrozen(err, '添加失败，请重试')
  }
}

async function handleCellSave(record: RegistrationRecord, field: FieldDef, value: unknown) {
  const prev = records.value.find((r) => r.id === record.id)
  if (!prev) return
  try {
    await updateRecord(props.formId, record.id, {
      data: { ...prev.data, [field.key]: value },
    })
  } catch (err) {
    toastErrorUnlessFrozen(err, '保存失败，请重试')
  }
}

async function handleBulkDelete() {
  if (selectedIds.value.size === 0) return
  deleting.value = true
  try {
    await deleteRecords(props.formId, [...selectedIds.value])
    toast.success(`已删除 ${selectedIds.value.size} 条记录`)
    bulkDeleteOpen.value = false
    selectedIds.value = new Set()
    await load()
  } catch (err) {
    toastErrorUnlessFrozen(err, '删除失败，请重试')
  } finally {
    deleting.value = false
  }
}

async function handleExport() {
  try {
    await downloadExport(props.formId, props.form.name, props.source)
    toast.success('导出完成')
  } catch {
    toast.error('导出失败')
  }
}
</script>

<template>
  <div class="space-y-3">
    <!-- 头部 -->
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-2">
        <Button variant="ghost" size="sm" @click="emit('back')">
          <ArrowLeft class="size-4" />
          返回
        </Button>
        <h4 class="font-semibold">{{ source }}</h4>
        <span class="text-[13px] text-muted-foreground">({{ records.length }} 条记录)</span>
      </div>
      <div class="flex items-center gap-2">
        <Button
          v-if="selectedIds.size > 0"
          variant="destructive"
          size="sm"
          :disabled="frozen"
          :title="frozen ? '该报名表已被归档比赛冻结' : undefined"
          @click="bulkDeleteOpen = true"
        >
          <Trash2 class="size-4" />
          删除 ({{ selectedIds.size }})
        </Button>
        <Button
          variant="outline"
          size="sm"
          :disabled="frozen"
          :title="frozen ? '该报名表已被归档比赛冻结' : undefined"
          @click="addingRow = true"
        >
          <Plus class="size-4" />
          添加
        </Button>
        <Button variant="outline" size="sm" @click="handleExport">
          <Download class="size-4" />
          导出
        </Button>
      </div>
    </div>

    <!-- 表格 -->
    <div v-if="loading" class="space-y-2">
      <div v-for="i in 5" :key="i" class="h-8 animate-pulse rounded bg-muted" />
    </div>

    <EmptyState
      v-else-if="records.length === 0"
      :icon="Plus"
      title="该来源暂无数据"
      description="点击「添加」单条录入，或返回汇总表通过 CSV/Excel 导入"
    />

    <div v-else class="overflow-x-auto rounded-lg border bg-card">
      <table class="w-full text-[13px]">
        <thead class="sticky top-0 bg-muted/80">
          <tr>
            <th scope="col" class="w-10 px-3 py-2.5">
              <Checkbox
                aria-label="全选"
                :model-value="records.length > 0 && selectedIds.size === records.length"
                @update:model-value="toggleAll(!!$event)"
              />
            </th>
            <th scope="col" v-for="field in form.fields" :key="field.key" class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">
              {{ field.label }}
            </th>
          </tr>
        </thead>
        <tbody>
          <!-- 内联新增行 -->
          <tr v-if="addingRow && !frozen" class="border-t bg-primary-muted">
            <td class="px-2 py-1.5" />
            <td v-for="field in form.fields" :key="field.key" class="px-1 py-1.5">
              <Input
                v-model="newRowData[field.key]"
                class="h-7 text-[13px]"
                :placeholder="field.label"
                @keydown.enter.prevent="handleAddRow"
              />
            </td>
          </tr>
          <tr v-if="addingRow && !frozen" class="bg-primary-muted">
            <td :colspan="form.fields.length + 1" class="px-3 py-1.5">
              <div class="flex justify-end gap-2">
                <Button size="sm" variant="ghost" @click="addingRow = false; newRowData = {}">取消</Button>
                <Button size="sm" @click="handleAddRow">确认添加</Button>
              </div>
            </td>
          </tr>

          <tr v-for="record in records" :key="record.id" class="border-t transition-colors hover:bg-muted/40">
            <td class="px-3 py-1.5">
              <Checkbox
                :aria-label="`选择记录 ${record.id}`"
                :model-value="selectedIds.has(record.id)"
                @update:model-value="toggleSelect(record.id)"
              />
            </td>
            <td v-for="field in form.fields" :key="field.key" class="px-1 py-1.5">
              <EditableCell
                :model-value="record.data[field.key]"
                :field="field"
                :readonly="frozen"
                @save="handleCellSave(record, field, $event)"
              />
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- 批量删除确认（ConfirmDialog danger 级；React 版此处为 window.confirm） -->
    <ConfirmDialog
      :open="bulkDeleteOpen"
      :title="`删除选中的 ${selectedIds.size} 条记录`"
      danger-level="danger"
      :warning="'删除后不可恢复；若有关联比赛，相关选手的座位分配和未推送账号将被一并清理。'"
      confirm-text="确认删除"
      :loading="deleting"
      @update:open="bulkDeleteOpen = $event"
      @confirm="handleBulkDelete"
    />
  </div>
</template>
