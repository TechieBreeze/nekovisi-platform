import { useNavigate } from 'react-router-dom'
import { ArrowLeft, Settings } from 'lucide-react'
import { Button } from '@/components/ui/button'

interface LotteryToolbarProps {
  onOpenSettings: () => void
}

export function LotteryToolbar({ onOpenSettings }: LotteryToolbarProps) {
  const navigate = useNavigate()

  return (
    <div className="h-14 px-6 flex items-center justify-between border-b border-slate-100 shrink-0">
      <div className="flex items-center gap-3">
        <Button
          variant="ghost"
          size="icon"
          onClick={() => navigate('/')}
          aria-label="返回主页"
        >
          <ArrowLeft className="h-5 w-5" />
        </Button>
        <span className="text-lg font-semibold text-slate-900">抽奖</span>
      </div>
      <Button
        variant="ghost"
        size="icon"
        onClick={onOpenSettings}
        aria-label="抽奖设置"
      >
        <Settings className="h-5 w-5 text-slate-400 hover:text-slate-600" />
      </Button>
    </div>
  )
}
