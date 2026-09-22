import { Badge } from '@/components/ui/badge'
import {
  Tooltip,
  TooltipContent,
  TooltipProvider,
  TooltipTrigger,
} from '@/components/ui/tooltip'
import type { ContestAccount, AccountPushStatus } from '@/types/contest'

interface ContestAccountTableProps {
  accounts: ContestAccount[]
}

const STATUS_CONFIG: Record<AccountPushStatus, { label: string; variant: 'secondary' | 'default' | 'destructive' | 'outline' }> = {
  pending: { label: '未推送', variant: 'secondary' },
  pushing: { label: '推送中', variant: 'outline' },
  pushed: { label: '已推送', variant: 'default' },
  failed: { label: '失败', variant: 'destructive' },
}

export function ContestAccountTable({ accounts }: ContestAccountTableProps) {
  if (accounts.length === 0) {
    return (
      <div className="flex items-center justify-center h-32 text-muted-foreground">
        暂无账号，请先分配座位后生成账号
      </div>
    )
  }

  return (
    <div className="border rounded-md flex-1 min-h-0 flex flex-col">
      <div className="shrink-0">
        <table className="w-full caption-bottom text-sm">
          <thead className="[&_tr]:border-b">
            <tr className="border-b">
              <th className="h-12 px-4 text-left align-middle font-medium text-muted-foreground">选手</th>
              <th className="h-12 px-4 text-left align-middle font-medium text-muted-foreground w-20">机房</th>
              <th className="h-12 px-4 text-left align-middle font-medium text-muted-foreground w-20">座位号</th>
              <th className="h-12 px-4 text-left align-middle font-medium text-muted-foreground w-36">账号</th>
              <th className="h-12 px-4 text-left align-middle font-medium text-muted-foreground w-36">密码</th>
              <th className="h-12 px-4 text-left align-middle font-medium text-muted-foreground w-24 whitespace-nowrap">推送</th>
            </tr>
          </thead>
        </table>
      </div>
      <div className="flex-1 min-h-0 overflow-auto">
        <table className="w-full caption-bottom text-sm">
          <tbody className="[&_tr:last-child]:border-0">
          {accounts.map((account) => {
            const statusConfig = STATUS_CONFIG[account.push_status] || STATUS_CONFIG.pending
            return (
              <tr key={account.id} className="border-b transition-colors hover:bg-muted/50">
                <td className="p-4 align-middle">{account.display_name}</td>
                <td className="p-4 align-middle w-20">{account.room_name || '-'}</td>
                <td className="p-4 align-middle w-20">{account.seat_label || '-'}</td>
                <td className="p-4 align-middle w-36 font-mono text-sm">{account.username}</td>
                <td className="p-4 align-middle w-36 font-mono text-sm">{account.password}</td>
                <td className="p-4 align-middle w-24 whitespace-nowrap">
                  {account.push_status === 'failed' && account.push_error ? (
                    <TooltipProvider>
                      <Tooltip>
                        <TooltipTrigger>
                          <Badge variant={statusConfig.variant}>
                            {statusConfig.label}
                          </Badge>
                        </TooltipTrigger>
                        <TooltipContent>
                          <p className="max-w-xs">{account.push_error}</p>
                        </TooltipContent>
                      </Tooltip>
                    </TooltipProvider>
                  ) : (
                    <Badge variant={statusConfig.variant}>
                      {statusConfig.label}
                    </Badge>
                  )}
                </td>
              </tr>
            )
          })}
          </tbody>
        </table>
      </div>
    </div>
  )
}
