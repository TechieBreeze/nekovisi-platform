import { NavLink } from 'react-router-dom'
import { Dice5 } from 'lucide-react'

export function FeatureSidebar() {
  return (
    <div className="px-1">
      <p className="px-2 mb-1 text-xs font-medium text-slate-400 uppercase" role="heading" aria-level={3}>
        功能页面
      </p>
      <nav className="space-y-1">
        <NavLink
          to="/lottery"
          className={({ isActive }) =>
            `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
              isActive
                ? 'bg-slate-200 text-slate-900'
                : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
            }`
          }
        >
          <Dice5 className="h-4 w-4" />
          抽奖
        </NavLink>
      </nav>
    </div>
  )
}
