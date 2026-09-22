import { Badge } from '@/components/ui/badge'
import type { Contest } from '@/types/contest'

interface PendingActionBarProps {
  contest: Contest
}

export function PendingActionBar({ contest }: PendingActionBarProps) {
  const pendingAssign = contest.registration_count - contest.assigned_count
  const pendingAccount = contest.assigned_count - contest.account_count
  // For now we don't track push count, show account_count as generated
  const hasPending = pendingAssign > 0 || pendingAccount > 0

  if (!hasPending) return null

  return (
    <div className="flex flex-wrap gap-2">
      {pendingAssign > 0 && (
        <Badge variant="pending">{pendingAssign} 名待分配</Badge>
      )}
      {pendingAccount > 0 && (
        <Badge variant="pending">{pendingAccount} 名待生成账号</Badge>
      )}
    </div>
  )
}
