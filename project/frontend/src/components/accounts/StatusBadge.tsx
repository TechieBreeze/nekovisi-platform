import { Badge } from '@/components/ui/badge'
import type { AccountStatus } from '@/types/account'

const statusConfig: Record<AccountStatus, { variant: 'pending' | 'success' | 'failed' | 'abandoned'; label: string }> = {
  pending: { variant: 'pending', label: '待推送' },
  pushed: { variant: 'success', label: '已推送 ✓' },
  failed: { variant: 'failed', label: '失败' },
  abandoned: { variant: 'abandoned', label: '已废弃' },
}

interface StatusBadgeProps {
  status: AccountStatus
  pushError?: string | null
}

export function StatusBadge({ status, pushError }: StatusBadgeProps) {
  const config = statusConfig[status]

  return (
    <Badge variant={config.variant} title={status === 'failed' && pushError ? pushError : undefined}>
      {config.label}
    </Badge>
  )
}
