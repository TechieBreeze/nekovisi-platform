<script setup lang="ts" generic="T extends Record<string, unknown>">
import { computed, h, ref, watch } from 'vue'

import {
  createColumnHelper,
  FlexRender,
  getCoreRowModel,
  getPaginationRowModel,
  getSortedRowModel,
  useVueTable,
  type ColumnDef as TanstackColumnDef,
  type PaginationState,
  type RowSelectionState,
  type SortingState,
} from '@tanstack/vue-table'
import { ArrowDown, ArrowUp, ArrowUpDown, ChevronLeft, ChevronRight } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Select } from '@/components/ui/select'
import { cn } from '@/lib/utils'

import type { DataColumn } from './tableTypes'
import EmptyState from './EmptyState.vue'
import ErrorState from './ErrorState.vue'
import SkeletonTable from './SkeletonTable.vue'

interface ColMeta {
  align?: 'left' | 'center' | 'right'
  className?: string
  width?: string
}

const props = withDefaults(
  defineProps<{
    columns: DataColumn<T>[]
    data: T[]
    rowKey?: (row: T) => string | number
    loading?: boolean
    error?: boolean
    errorMessage?: string
    density?: 'standard' | 'compact'
    pagination?: boolean
    pageSize?: number
    showCount?: boolean
    countPrefix?: string
    stickyHeader?: boolean
    stickyFirstCol?: boolean
    /** Phase 2 扩展点：行选择（冻结接口外新增，缺省关闭不改变既有行为） */
    selectable?: boolean
    /** v-model：选中行 id 数组（getRowId 的字符串值） */
    selectedRowIds?: Array<string | number>
    /** Phase 2 扩展点：行级自定义类（如保存失败行标红） */
    rowClassName?: (row: T) => string
    /** Phase 2b 扩展点：整行点击（比赛列表进入详情）；提供时行加 pointer 光标 */
    onRowClick?: (row: T) => void
    /** 全表对齐（默认 left）；单列 align 仍可覆盖 */
    align?: 'left' | 'center' | 'right'
  }>(),
  {
    rowKey: (row: T) => String((row as Record<string, unknown>).id ?? ''),
    loading: false,
    error: false,
    errorMessage: '',
    density: 'standard',
    pagination: true,
    pageSize: 20,
    showCount: true,
    countPrefix: '共',
    stickyHeader: true,
    stickyFirstCol: false,
    selectable: false,
    selectedRowIds: () => [],
    rowClassName: () => '',
    onRowClick: undefined,
    align: 'left',
  },
)

const emit = defineEmits<{
  retry: []
  'update:selectedRowIds': [value: Array<string | number>]
}>()

const sorting = ref<SortingState>([])
const pagination = ref<PaginationState>({ pageIndex: 0, pageSize: props.pageSize })
const rowSelection = ref<RowSelectionState>({})

watch(
  () => props.pageSize,
  (size) => {
    pagination.value = { pageIndex: 0, pageSize: size }
  },
)

// 外部 v-model 同步（仅当外部显式传 selectedRowIds 时生效；键集合一致时跳过，避免双向循环）
watch(
  () => props.selectedRowIds,
  (ids) => {
    const next: RowSelectionState = {}
    for (const id of ids ?? []) next[String(id)] = true
    const curKeys = Object.keys(rowSelection.value)
      .filter((k) => rowSelection.value[k])
      .sort()
      .join(',')
    const nextKeys = Object.keys(next).sort().join(',')
    if (curKeys !== nextKeys) rowSelection.value = next
  },
  { immediate: true },
)

watch(
  rowSelection,
  (sel) => {
    emit('update:selectedRowIds', Object.keys(sel).filter((k) => sel[k]))
  },
  { deep: true },
)

const columnHelper = createColumnHelper<T>()

function valueOf(row: T, col: DataColumn<T>): unknown {
  if (col.accessor) return col.accessor(row)
  return (row as Record<string, unknown>)[col.key]
}

/** 行选择列（冻结接口外新增；选中行 bg-primary-muted 见下行样式） */
function selectColumn(): TanstackColumnDef<T, unknown> {
  return columnHelper.display({
    id: 'select',
    header: ({ table }) =>
      h(Checkbox, {
        'aria-label': '全选',
        modelValue: table.getIsAllPageRowsSelected(),
        'onUpdate:modelValue': (checked: boolean | 'indeterminate') => {
          table.toggleAllPageRowsSelected(!!checked)
        },
      }),
    cell: ({ row }) =>
      h(Checkbox, {
        'aria-label': `选择行 ${row.id}`,
        modelValue: row.getIsSelected(),
        'onUpdate:modelValue': (checked: boolean | 'indeterminate') => {
          row.toggleSelected(!!checked)
        },
        onClick: (e: MouseEvent) => e.stopPropagation(),
      }),
    enableSorting: false,
    meta: { align: 'center', className: 'w-9 px-1' } satisfies ColMeta,
  })
}

const columns = computed<TanstackColumnDef<T, unknown>[]>(() => {
  const cols: TanstackColumnDef<T, unknown>[] = []
  if (props.selectable) cols.push(selectColumn())
  for (const col of props.columns) {
    cols.push(
      columnHelper.accessor((row) => valueOf(row, col), {
        id: col.key,
        header: () => col.header,
        cell: ({ row }) => {
          if (col.cell) return col.cell(row.original)
          const v = valueOf(row.original, col)
          if (v === null || v === undefined || v === '') return '—'
          return String(v)
        },
        enableSorting: col.sortable ?? false,
        meta: { align: col.align, className: col.className, width: col.width } satisfies ColMeta,
      }),
    )
  }
  return cols
})

const table = useVueTable({
  get data() {
    return props.data
  },
  get columns() {
    return columns.value
  },
  getRowId: (row) => String(props.rowKey(row)),
  enableRowSelection: props.selectable,
  state: {
    get sorting() {
      return sorting.value
    },
    get pagination() {
      return pagination.value
    },
    get rowSelection() {
      return rowSelection.value
    },
  },
  onSortingChange: (updater) => {
    sorting.value = typeof updater === 'function' ? updater(sorting.value) : updater
  },
  onPaginationChange: (updater) => {
    pagination.value = typeof updater === 'function' ? updater(pagination.value) : updater
  },
  onRowSelectionChange: (updater) => {
    rowSelection.value = typeof updater === 'function' ? updater(rowSelection.value) : updater
  },
  getCoreRowModel: getCoreRowModel(),
  getSortedRowModel: getSortedRowModel(),
  getPaginationRowModel: getPaginationRowModel(),
})

const rows = computed(() => table.getRowModel().rows)
const total = computed(() => props.data.length)
const totalPages = computed(() => table.getPageCount())
const firstColId = computed(() => table.getHeaderGroups()[0]?.headers[0]?.id ?? '')

const cellClass = (col: ColMeta | undefined, density: 'standard' | 'compact') =>
  cn(
    'align-middle text-[13px]',
    density === 'standard' ? 'px-3 py-2' : 'px-2.5 py-1.5',
    // 默认对齐走表级 props.align，单列 align 优先（向后兼容）
    ((col?.align ?? props.align) === 'center' ? 'text-center' : (col?.align ?? props.align) === 'right' ? 'text-right' : 'text-left'),
    col?.className,
  )

function onPageSizeChange(value: string) {
  pagination.value = { pageIndex: 0, pageSize: Number(value) }
}
</script>

<template>
  <div class="space-y-3">
    <!-- 工具栏插槽 -->
    <div v-if="$slots.toolbar" class="flex flex-wrap items-center justify-between gap-3">
      <slot name="toolbar" />
    </div>

    <div class="overflow-hidden rounded-xl border border-border/80 bg-card shadow-sm">
      <!-- 加载态：SkeletonTable -->
      <SkeletonTable v-if="loading" :rows="6" :density="density" />

      <template v-else>
        <!-- 错误态 -->
        <div v-if="error" class="p-6">
          <slot name="error">
            <ErrorState
              :title="'加载失败'"
              :message="errorMessage"
              @retry="emit('retry')"
            />
          </slot>
        </div>

        <!-- 空态 -->
        <div v-else-if="rows.length === 0" class="p-6">
          <slot name="empty">
            <EmptyState title="暂无数据" />
          </slot>
        </div>

        <!-- 数据表 -->
        <div v-else class="overflow-x-auto">
          <table class="w-full caption-bottom border-separate border-spacing-0 text-[13px]">
            <thead :class="stickyHeader && 'sticky top-0 z-10'">
              <tr class="bg-muted/50">
                <th
                  v-for="header in table.getHeaderGroups()[0].headers"
                  :key="header.id"
                  scope="col"
                  :aria-sort="
                    header.column.getCanSort()
                      ? header.column.getIsSorted() === 'asc'
                        ? 'ascending'
                        : header.column.getIsSorted() === 'desc'
                          ? 'descending'
                          : 'none'
                      : undefined
                  "
                  :style="(header.column.columnDef.meta as ColMeta | undefined)?.width ? { width: (header.column.columnDef.meta as ColMeta | undefined)?.width } : undefined"
                  :class="
                    cn(
                      'sticky top-0 border-b border-border/80 align-middle text-[11px] font-semibold uppercase tracking-wider text-muted-foreground',
                      // 默认对齐走表级 props.align，单列 align 优先（向后兼容）
                      ((((header.column.columnDef.meta as ColMeta | undefined)?.align) ?? props.align) === 'center' ? 'text-center' : (((header.column.columnDef.meta as ColMeta | undefined)?.align) ?? props.align) === 'right' ? 'text-right' : 'text-left'),
                      density === 'standard' ? 'px-3 py-2.5' : 'px-2.5 py-2',
                      stickyFirstCol && header.id === firstColId && 'sticky left-0 z-20 bg-muted',
                    )
                  "
                >
                  <button
                    v-if="header.column.getCanSort()"
                    type="button"
                    class="inline-flex items-center gap-1 whitespace-nowrap rounded-sm transition-colors hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-1"
                    @click="header.column.toggleSorting()"
                  >
                    <FlexRender :render="header.column.columnDef.header" :props="header.getContext()" />
                    <ArrowUpDown v-if="!header.column.getIsSorted()" class="size-3 opacity-40" aria-hidden="true" />
                    <ArrowUp v-else-if="header.column.getIsSorted() === 'asc'" class="size-3 text-primary" aria-hidden="true" />
                    <ArrowDown v-else class="size-3 text-primary" aria-hidden="true" />
                  </button>
                  <FlexRender
                    v-else
                    :render="header.column.columnDef.header"
                    :props="header.getContext()"
                  />
                </th>
              </tr>
            </thead>
            <tbody>
              <tr
                v-for="row in rows"
                :key="row.id"
                :data-state="row.getIsSelected() ? 'selected' : undefined"
                :tabindex="props.onRowClick ? 0 : undefined"
                :class="
                  cn(
                    'group border-b border-border/50 transition-colors duration-100 last:border-0',
                    'hover:bg-accent/50',
                    row.getIsSelected() && 'bg-primary-muted/60 hover:bg-primary-muted',
                    row.getIsSelected() && 'border-l-2 border-l-primary',
                    props.onRowClick && 'cursor-pointer focus-visible:bg-accent/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring',
                    props.rowClassName(row.original),
                  )
                "
                @click="props.onRowClick?.(row.original)"
                @keydown.enter.self="props.onRowClick?.(row.original)"
              >
                <td
                  v-for="cell in row.getVisibleCells()"
                  :key="cell.id"
                  :class="
                    cn(
                      cellClass(cell.column.columnDef.meta as ColMeta | undefined, density),
                      stickyFirstCol && cell.column.id === firstColId && 'sticky left-0 z-10 bg-card group-hover:bg-accent/50',
                      row.getIsSelected() && stickyFirstCol && cell.column.id === firstColId && 'bg-primary-muted/60 group-hover:bg-primary-muted',
                    )
                  "
                >
                  <FlexRender :render="cell.column.columnDef.cell" :props="cell.getContext()" />
                </td>
              </tr>
            </tbody>
          </table>
        </div>
      </template>
    </div>

    <!-- 底部：总数 + 分页 -->
    <div
      v-if="!loading && !error && rows.length > 0 && (showCount || pagination)"
      class="flex flex-wrap items-center justify-between gap-2 text-[13px] text-muted-foreground"
    >
      <p v-if="showCount">{{ countPrefix }} {{ total }} 条</p>
      <div v-if="pagination" class="flex items-center gap-2">
        <Select
          class="h-8 w-28 text-xs"
          :model-value="String(pagination.pageSize)"
          :options="[
            { value: '20', label: '20 条/页' },
            { value: '50', label: '50 条/页' },
            { value: '100', label: '100 条/页' },
          ]"
          @update:model-value="onPageSizeChange"
        />
        <div class="flex items-center gap-1">
          <Button
            variant="outline"
            size="icon"
            class="size-8"
            :disabled="!table.getCanPreviousPage()"
            aria-label="上一页"
            @click="table.previousPage()"
          >
            <ChevronLeft class="size-4" />
          </Button>
          <span class="min-w-16 px-1 text-center text-xs">
            {{ pagination.pageIndex + 1 }} / {{ Math.max(totalPages, 1) }}
          </span>
          <Button
            variant="outline"
            size="icon"
            class="size-8"
            :disabled="!table.getCanNextPage()"
            aria-label="下一页"
            @click="table.nextPage()"
          >
            <ChevronRight class="size-4" />
          </Button>
        </div>
      </div>
    </div>
  </div>
</template>
