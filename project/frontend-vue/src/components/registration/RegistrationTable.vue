<script setup lang="ts">
// 报名汇总表（04 §3.4）：DataTable + EditableCell 内联编辑 + 行选择 + 批量删除 + 去重
// 全局过滤（防抖搜索）与失败行标红在本地完成；排序/分页由 DataTable（@tanstack/vue-table）承担
import { computed, h, onMounted, ref, watch } from 'vue'

import { Copy, Trash2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { deleteRecords, listRecords, updateRecord } from '@/api/registration'
import { ConfirmDialog, DataTable, EmptyState, type DataColumn } from '@/components/common'
import { Button } from '@/components/ui/button'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
import type { RegistrationForm, RegistrationRecord } from '@/types/registration'
import type { FieldDef } from '@/types/templates'

import BulkActionBar from './BulkActionBar.vue'
import DedupeDialog from './DedupeDialog.vue'
import EditableCell from './EditableCell.vue'
import SearchInput from './SearchInput.vue'

const props = defineProps<{
  form: RegistrationForm
}>()

const records = ref<RegistrationRecord[]>([])
const loading = ref(true)
const errorMessage = ref('')
const filter = ref('')
const selectedIds = ref<Array<string | number>>([])
const failedIds = ref<Set<number>>(new Set())
const dedupeOpen = ref(false)
const bulkDeleteOpen = ref(false)
const deleting = ref(false)

async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    records.value = await listRecords(props.form.id)
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '加载记录失败，请检查网络后重试'
  } finally {
    loading.value = false
  }
}

onMounted(load)
watch(() => props.form.id, load)

/** 全局过滤：来源/组别/全部字段值 任一命中（与 React includesString 语义对齐，大小写不敏感） */
const filteredRecords = computed(() => {
  const q = filter.value.trim().toLowerCase()
  if (!q) return records.value
  const groups = props.form.source_groups ?? {}
  return records.value.filter((r) => {
    if (String(r.source ?? '').toLowerCase().includes(q)) return true
    if (String(groups[r.source] ?? '').toLowerCase().includes(q)) return true
    return props.form.fields.some((f) => String(r.data[f.key] ?? '').toLowerCase().includes(q))
  })
})

function rowKeyOf(r: RegistrationRecord): string {
  return String(r.id)
}

function rowClassOf(r: RegistrationRecord): string {
  return failedIds.value.has(r.id) ? 'bg-destructive-muted' : ''
}

/** 乐观更新：先改本地，PATCH 失败回滚 + 标红 + toast */
async function handleCellSave(record: RegistrationRecord, field: FieldDef, value: unknown) {
  const prev = records.value.find((r) => r.id === record.id)
  if (!prev) return
  const newData = { ...prev.data, [field.key]: value }
  const idx = records.value.indexOf(prev)
  records.value = records.value.map((r, i) => (i === idx ? { ...r, data: newData } : r))
  failedIds.value.delete(record.id)
  try {
    await updateRecord(props.form.id, record.id, { data: newData })
  } catch (err) {
    // 回滚
    records.value = records.value.map((r) => (r.id === record.id ? prev : r))
    failedIds.value.add(record.id)
    toastErrorUnlessFrozen(err, `保存失败（${field.label}）`)
  }
}

function editCell(record: RegistrationRecord, field: FieldDef) {
  return h(EditableCell, {
    modelValue: record.data[field.key],
    field,
    // 冻结表整列只读
    readonly: props.form.frozen === true,
    onSave: (v: unknown) => handleCellSave(record, field, v),
  })
}

const columns = computed<DataColumn<RegistrationRecord>[]>(() => {
  const groups = props.form.source_groups ?? {}
  const starredSet = new Set(props.form.starred_groups ?? [])
  const cols: DataColumn<RegistrationRecord>[] = [
    {
      key: 'source',
      header: '来源',
      sortable: true,
      accessor: (r) => r.source ?? '',
      cell: (r) => h('span', { class: 'block max-w-[140px] truncate text-xs text-muted-foreground' }, r.source || '—'),
    },
    {
      key: 'group',
      header: '组别',
      sortable: true,
      accessor: (r) => groups[r.source] ?? '',
      cell: (r) => {
        const g = groups[r.source]
        if (!g) return h('span', { class: 'block max-w-[120px] truncate text-xs text-muted-foreground' }, '—')
        if (!starredSet.has(g)) {
          return h('span', { class: 'block max-w-[120px] truncate text-xs text-muted-foreground' }, g)
        }
        return h('span', { class: 'inline-flex items-center gap-1 text-xs' }, [
          h('span', { class: 'max-w-[96px] truncate text-muted-foreground' }, g),
          h(
            'span',
            {
              class:
                'shrink-0 rounded border border-amber-500/40 bg-amber-500/15 px-1 py-0.5 text-[10px] font-medium text-amber-700 dark:text-amber-300',
            },
            '★ 打星',
          ),
        ])
      },
    },
  ]
  for (const f of props.form.fields) {
    cols.push({
      key: f.key,
      header: f.label,
      sortable: true,
      accessor: (r) => String(r.data[f.key] ?? ''),
      cell: (r) => editCell(r, f),
    })
  }
  return cols
})

function clearSelection() {
  selectedIds.value = []
}

async function handleBulkDelete() {
  if (selectedIds.value.length === 0) return
  deleting.value = true
  try {
    await deleteRecords(props.form.id, selectedIds.value.map(Number))
    toast.success(`已删除 ${selectedIds.value.length} 条记录`)
    bulkDeleteOpen.value = false
    clearSelection()
    await load()
  } catch (err) {
    toastErrorUnlessFrozen(err, '删除失败，请重试')
  } finally {
    deleting.value = false
  }
}

async function handleDedupeDelete(ids: number[]) {
  try {
    await deleteRecords(props.form.id, ids)
    toast.success(`已删除 ${ids.length} 条重复记录`)
    dedupeOpen.value = false
    clearSelection()
    await load()
  } catch (err) {
    toastErrorUnlessFrozen(err, '删除失败，请重试')
  }
}
</script>

<template>
  <div class="space-y-3">
    <DataTable
      :columns="columns"
      :data="filteredRecords"
      :loading="loading"
      :error="!!errorMessage"
      :error-message="errorMessage"
      :row-key="rowKeyOf"
      :row-class-name="rowClassOf"
      :selectable="true"
      v-model:selected-row-ids="selectedIds"
      density="standard"
      sticky-first-col
      count-prefix="共"
      @retry="load"
    >
      <template #toolbar>
        <div class="flex flex-wrap items-center gap-2">
          <SearchInput v-model="filter" placeholder="搜索选手..." class="w-full max-w-sm" />
          <Button
            v-if="form.fields.length > 0"
            variant="outline"
            size="sm"
            class="h-9"
            :disabled="props.form.frozen"
            :title="props.form.frozen ? '该报名表已被归档比赛冻结' : undefined"
            @click="dedupeOpen = true"
          >
            <Copy class="size-4" />
            去重
          </Button>
          <BulkActionBar v-if="selectedIds.length > 0" :count="selectedIds.length" @clear="clearSelection">
            <Button
              variant="destructive"
              size="sm"
              class="h-7 text-xs"
              :disabled="props.form.frozen"
              :title="props.form.frozen ? '该报名表已被归档比赛冻结' : undefined"
              @click="bulkDeleteOpen = true"
            >
              <Trash2 class="size-3.5" />
              删除
            </Button>
          </BulkActionBar>
        </div>
      </template>

      <template #empty>
        <EmptyState
          :icon="Copy"
          title="暂无选手数据"
          description="点击上方「添加选手」按钮，单条录入或批量导入 CSV/Excel"
        />
      </template>
    </DataTable>

    <!-- 去重 Dialog -->
    <DedupeDialog
      :open="dedupeOpen"
      :fields="form.fields"
      :records="records"
      @update:open="dedupeOpen = $event"
      @delete="handleDedupeDelete"
    />

    <!-- 批量删除确认（ConfirmDialog danger 级） -->
    <ConfirmDialog
      :open="bulkDeleteOpen"
      :title="`删除选中的 ${selectedIds.length} 条记录`"
      danger-level="danger"
      :warning="'删除后不可恢复；若有关联比赛，相关选手的座位分配和未推送账号将被一并清理。'"
      confirm-text="确认删除"
      :loading="deleting"
      @update:open="bulkDeleteOpen = $event"
      @confirm="handleBulkDelete"
    />
  </div>
</template>
