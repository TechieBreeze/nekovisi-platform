import { useMemo, useCallback } from 'react'
import {
  useReactTable,
  getCoreRowModel,
  getSortedRowModel,
  getFilteredRowModel,
  getPaginationRowModel,
  flexRender,
  type ColumnDef,
  type SortingState,
} from '@tanstack/react-table'
import { useState } from 'react'
import { ArrowUpDown, ArrowUp, ArrowDown, ChevronLeft, ChevronRight, Trash2 } from 'lucide-react'
import { useRegistrationRecords, useUpdateRecord } from '@/hooks/useRegistration'
import { EditableCell } from '@/components/registration/EditableCell'
import { TableToolbar } from '@/components/registration/TableToolbar'
import { Checkbox } from '@/components/ui/checkbox'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import {
  Table,
  TableHeader,
  TableBody,
  TableRow,
  TableHead,
  TableCell,
} from '@/components/ui/table'
import type { RegistrationForm, RegistrationRecord, FieldDef } from '@/types/registration'

interface RegistrationTableProps {
  form: RegistrationForm
  globalFilter: string
  onGlobalFilterChange: (value: string) => void
  onDeleteRecords: (ids: number[]) => void
}

function buildColumns(fields: FieldDef[], sourceGroups: Record<string, string>): ColumnDef<RegistrationRecord, unknown>[] {
  const selectCol: ColumnDef<RegistrationRecord, unknown> = {
    id: 'select',
    header: ({ table }) => (
      <Checkbox
        checked={table.getIsAllPageRowsSelected()}
        onCheckedChange={(checked) => table.toggleAllPageRowsSelected(!!checked)}
        aria-label="全选"
      />
    ),
    cell: ({ row }) => (
      <Checkbox
        checked={row.getIsSelected()}
        onCheckedChange={(checked) => row.toggleSelected(!!checked)}
        aria-label="选择行"
      />
    ),
    enableSorting: false,
  }

  const sourceCol: ColumnDef<RegistrationRecord, unknown> = {
    accessorKey: 'source',
    id: '_source',
    header: '来源',
    cell: ({ row }) => (
      <span className="text-xs text-muted-foreground truncate max-w-[120px] block">
        {row.original.source || '—'}
      </span>
    ),
  }

  const groupCol: ColumnDef<RegistrationRecord, unknown> = {
    id: '_group',
    header: '组别',
    accessorFn: (row) => sourceGroups[row.source] || '',
    cell: ({ row }) => {
      const group = sourceGroups[row.original.source]
      return (
        <span className="text-xs text-muted-foreground truncate max-w-[100px] block">
          {group || '—'}
        </span>
      )
    },
  }

  const dataCols: ColumnDef<RegistrationRecord, unknown>[] = fields.map((field) => ({
    accessorFn: (row: RegistrationRecord) => row.data[field.key],
    id: field.key,
    header: field.label,
    cell: EditableCell,
    meta: { fieldType: field.type, fieldConfig: field },
  }))

  return [selectCol, sourceCol, groupCol, ...dataCols]
}

export function RegistrationTable({ form, globalFilter, onGlobalFilterChange, onDeleteRecords }: RegistrationTableProps) {
  const { data: records, isLoading } = useRegistrationRecords(form.id)
  const updateRecord = useUpdateRecord(form.id)
  const [sorting, setSorting] = useState<SortingState>([])
  const [rowSelection, setRowSelection] = useState<Record<string, boolean>>({})

  const columns = useMemo(() => buildColumns(form.fields, form.source_groups || {}), [form.fields, form.source_groups])

  const updateData = useCallback(
    (rowIndex: number, columnId: string, value: unknown) => {
      const record = records?.[rowIndex]
      if (!record) return
      const newData = { ...record.data, [columnId]: value }
      updateRecord.mutate({ id: record.id, data: newData })
    },
    [records, updateRecord]
  )

  const table = useReactTable({
    data: records ?? [],
    columns,
    state: { sorting, globalFilter, rowSelection },
    onSortingChange: setSorting,
    onRowSelectionChange: setRowSelection,
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: getSortedRowModel(),
    getFilteredRowModel: getFilteredRowModel(),
    getPaginationRowModel: getPaginationRowModel(),
    enableRowSelection: true,
    autoResetPageIndex: false,
    globalFilterFn: 'includesString',
    meta: { updateData, fieldDefs: form.fields },
    initialState: { pagination: { pageSize: 20 } },
  })

  const selectedRows = table.getFilteredSelectedRowModel().rows
  const selectedIds = selectedRows.map((r) => r.original.id)

  const handleBulkDelete = () => {
    onDeleteRecords(selectedIds)
    setRowSelection({})
  }

  if (isLoading) {
    return (
      <div className="space-y-4">
        <TableToolbar globalFilter="" onGlobalFilterChange={() => {}} />
        <div className="rounded-md border">
          <Table>
            <TableHeader>
              <TableRow>
                {Array.from({ length: form.fields.length + 1 }).map((_, i) => (
                  <TableHead key={i}>
                    <Skeleton className="h-4 w-20" />
                  </TableHead>
                ))}
              </TableRow>
            </TableHeader>
            <TableBody>
              {Array.from({ length: 5 }).map((_, i) => (
                <TableRow key={i}>
                  {Array.from({ length: form.fields.length + 1 }).map((_, j) => (
                    <TableCell key={j}>
                      <Skeleton className="h-4 w-full" />
                    </TableCell>
                  ))}
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>
      </div>
    )
  }

  return (
    <div className="h-full flex flex-col gap-3">
      <div className="flex items-center justify-between min-h-[32px] shrink-0">
        <TableToolbar
          globalFilter={globalFilter}
          onGlobalFilterChange={onGlobalFilterChange}
          fields={form.fields}
          records={records ?? undefined}
          onDeleteRecords={onDeleteRecords}
        />
        {selectedIds.length > 0 && (
          <div className="flex items-center gap-2 shrink-0">
            <span className="text-sm text-muted-foreground">已选 {selectedIds.length} 项</span>
            <Button variant="destructive" size="sm" className="h-7 text-xs" onClick={handleBulkDelete}>
              <Trash2 className="h-3.5 w-3.5 mr-1" />
              删除
            </Button>
            <Button variant="ghost" size="sm" className="h-7 text-xs" onClick={() => setRowSelection({})}>
              取消
            </Button>
          </div>
        )}
      </div>

      {(!records || records.length === 0) ? (
        <div className="text-center py-16 text-slate-500 border rounded-md">
          <p className="text-lg font-medium">暂无选手数据</p>
          <p className="text-sm mt-1">点击上方「添加选手」按钮，单条录入或批量导入 CSV/Excel</p>
        </div>
      ) : (
        <>
          <div className="flex-1 min-h-0 overflow-auto rounded-md border">
            <Table>
              <TableHeader className="sticky top-0 bg-white z-10">
                {table.getHeaderGroups().map((headerGroup) => (
                  <TableRow key={headerGroup.id}>
                    {headerGroup.headers.map((header) => (
                      <TableHead key={header.id}>
                        {header.isPlaceholder ? null : (
                          <div
                            className={
                              header.column.getCanSort()
                                ? 'flex items-center gap-1 cursor-pointer select-none'
                                : ''
                            }
                            onClick={header.column.getToggleSortingHandler()}
                          >
                            {flexRender(header.column.columnDef.header, header.getContext())}
                            {header.column.getCanSort() && (
                              <SortIcon direction={header.column.getIsSorted()} />
                            )}
                          </div>
                        )}
                      </TableHead>
                    ))}
                  </TableRow>
                ))}
              </TableHeader>
              <TableBody>
                {table.getRowModel().rows.map((row) => (
                  <TableRow
                    key={row.id}
                    data-state={row.getIsSelected() ? 'selected' : undefined}
                    className={row.getIsSelected() ? 'bg-blue-50' : ''}
                  >
                    {row.getVisibleCells().map((cell) => (
                      <TableCell key={cell.id}>
                        {flexRender(cell.column.columnDef.cell, cell.getContext())}
                      </TableCell>
                    ))}
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>

          {/* Pagination */}
          <div className="flex items-center justify-between px-2 shrink-0">
            <span className="text-sm text-slate-500">
              共 {table.getFilteredRowModel().rows.length} 条
            </span>
            <div className="flex items-center gap-2">
              <Button
                variant="outline"
                size="sm"
                onClick={() => table.setPageIndex(0)}
                disabled={!table.getCanPreviousPage()}
              >
                首页
              </Button>
              <Button
                variant="outline"
                size="sm"
                onClick={() => table.previousPage()}
                disabled={!table.getCanPreviousPage()}
              >
                <ChevronLeft className="h-4 w-4" />
                上一页
              </Button>
              <span className="text-sm text-slate-600">
                {table.getState().pagination.pageIndex + 1} / {table.getPageCount()}
              </span>
              <Button
                variant="outline"
                size="sm"
                onClick={() => table.nextPage()}
                disabled={!table.getCanNextPage()}
              >
                下一页
                <ChevronRight className="h-4 w-4" />
              </Button>
            </div>
          </div>
        </>
      )}
    </div>
  )
}

function SortIcon({ direction }: { direction: false | 'asc' | 'desc' }) {
  if (direction === 'asc') return <ArrowUp className="h-3.5 w-3.5" />
  if (direction === 'desc') return <ArrowDown className="h-3.5 w-3.5" />
  return <ArrowUpDown className="h-3.5 w-3.5 opacity-50" />
}
