import { Badge } from '@/components/ui/badge'
import type { ContestStatus } from '@/types/contest'

const STATUS_CONFIG: Record<ContestStatus, { label: string; className: string }> = {
  preparing: {
    label: '准备中',
    className: 'border-transparent bg-primary text-primary-foreground',
  },
  running: {
    label: '进行中',
    className: 'border-transparent bg-amber-100 text-amber-800',
  },
  finished: {
    label: '已结束',
    className: 'border-transparent bg-slate-100 text-slate-600',
  },
  archiving: {
    label: '归档中',
    className: 'border-transparent bg-orange-100 text-orange-700',
  },
  archived: {
    label: '已归档',
    className: 'border-transparent bg-slate-100 text-slate-500',
  },
}

interface ContestStatusBadgeProps {
  status: ContestStatus
  className?: string
}

export function ContestStatusBadge({ status, className }: ContestStatusBadgeProps) {
  const config = STATUS_CONFIG[status]
  return (
    <Badge className={`${config.className} ${className || ''}`}>
      {config.label}
    </Badge>
  )
}
