import { useState, useMemo } from 'react'
import {
  useReactTable,
  getCoreRowModel,
  flexRender,
  createColumnHelper,
} from '@tanstack/react-table'
import { RotateCw, Ban } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { StatusBadge } from './StatusBadge'
import type { Account } from '@/types/account'

interface AccountTableProps {
  accounts: Account[]
  onRetry: (accountId: number) => void
  onAbandon: (accountIds: number[]) => void
  isPushing?: boolean
}

const columnHelper = createColumnHelper<Account>()

export function AccountTable({ accounts, onRetry, onAbandon, isPushing }: AccountTableProps) {
  const [rowSelection, setRowSelection] = useState<Record<string, boolean>>({})

  const columns = useMemo(() => [
    columnHelper.display({
      id: 'select',
      header: ({ table }) => (
        <input
          type="checkbox"
          className="rounded border-slate-300"
          checked={table.getIsAllRowsSelected()}
          onChange={table.getToggleAllRowsSelectedHandler()}
        />
      ),
      cell: ({ row }) => (
        <input
          type="checkbox"
          className="rounded border-slate-300"
          checked={row.getIsSelected()}
          onChange={row.getToggleSelectedHandler()}
        />
      ),
      size: 40,
    }),
    columnHelper.accessor('username', {
      header: '用户名',
      cell: (info) => <span className="font-mono text-sm">{info.getValue()}</span>,
    }),
    columnHelper.accessor('password', {
      header: '密码',
      cell: (info) => <span className="font-mono text-sm">{info.getValue()}</span>,
    }),
    columnHelper.accessor('display_name', {
      header: '选手',
      cell: (info) => info.getValue(),
    }),
    columnHelper.accessor('status', {
      header: '状态',
      cell: (info) => (
        <StatusBadge status={info.getValue()} pushError={info.row.original.push_error} />
      ),
    }),
    columnHelper.display({
      id: 'actions',
      header: '操作',
      cell: ({ row }) => {
        const account = row.original
        if (account.status === 'failed') {
          return (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => onRetry(account.id)}
              disabled={isPushing}
            >
              <RotateCw className="h-3 w-3 mr-1" />
              重试
            </Button>
          )
        }
        if (account.status === 'pending' || account.status === 'pushed') {
          return (
            <Button
              variant="ghost"
              size="sm"
              onClick={() => onAbandon([account.id])}
              disabled={isPushing}
            >
              <Ban className="h-3 w-3 mr-1" />
              废弃
            </Button>
          )
        }
        return null
      },
    }),
  ], [onRetry, onAbandon, isPushing])

  const table = useReactTable({
    data: accounts,
    columns,
    state: { rowSelection },
    onRowSelectionChange: setRowSelection,
    getCoreRowModel: getCoreRowModel(),
    getRowId: (row) => String(row.id),
  })

  const selectedIds = Object.keys(rowSelection).map(Number)
  const stats = useMemo(() => {
    const pushed = accounts.filter((a) => a.status === 'pushed').length
    const failed = accounts.filter((a) => a.status === 'failed').length
    return { total: accounts.length, pushed, failed }
  }, [accounts])

  return (
    <div className="space-y-2">
      {selectedIds.length > 0 && (
        <div className="flex items-center gap-2 p-2 bg-slate-50 rounded-md">
          <span className="text-sm text-slate-600">已选 {selectedIds.length} 个账号</span>
          <Button
            variant="outline"
            size="sm"
            onClick={() => onAbandon(selectedIds)}
            disabled={isPushing}
          >
            <Ban className="h-3 w-3 mr-1" />
            废弃选中
          </Button>
        </div>
      )}

      <div className="rounded-md border">
        <table className="w-full text-sm">
          <thead>
            {table.getHeaderGroups().map((headerGroup) => (
              <tr key={headerGroup.id} className="border-b bg-slate-50">
                {headerGroup.headers.map((header) => (
                  <th key={header.id} className="px-3 py-2 text-left font-medium text-slate-600">
                    {header.isPlaceholder ? null : flexRender(header.column.columnDef.header, header.getContext())}
                  </th>
                ))}
              </tr>
            ))}
          </thead>
          <tbody>
            {table.getRowModel().rows.map((row) => (
              <tr
                key={row.id}
                className={`border-b transition-colors hover:bg-slate-50 ${
                  row.original.status === 'failed' ? 'bg-red-50' : ''
                }`}
              >
                {row.getVisibleCells().map((cell) => (
                  <td key={cell.id} className="px-3 py-2">
                    {flexRender(cell.column.columnDef.cell, cell.getContext())}
                  </td>
                ))}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      <div className="text-sm text-slate-500">
        共 {stats.total} 个账号，{stats.pushed} 已推送，{stats.failed} 失败
      </div>
    </div>
  )
}
