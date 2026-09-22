import { Outlet, NavLink } from 'react-router-dom'
import { Home, ClipboardList, FileStack, Settings, Users, Building2, Trophy, FolderOpen } from 'lucide-react'
import { ScrollArea } from '@/components/ui/scroll-area'
import { Separator } from '@/components/ui/separator'
import { FeatureSidebar } from '@/components/FeatureSidebar'

export function Layout() {
  return (
    <div className="flex h-screen">
      {/* Sidebar */}
      <aside className="w-64 border-r bg-slate-50 flex flex-col">
        <div className="p-4">
          <h1 className="text-xl font-bold">ContestHelper</h1>
        </div>
        <ScrollArea className="flex-1 px-2">
          <nav className="space-y-1">
            <NavLink
              to="/"
              end
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <Home className="h-4 w-4" />
              首页
            </NavLink>
            <NavLink
              to="/registration"
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <ClipboardList className="h-4 w-4" />
              报名管理
            </NavLink>
            <NavLink
              to="/templates"
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <FileStack className="h-4 w-4" />
              模板管理
            </NavLink>
            <NavLink
              to="/accounts"
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <Users className="h-4 w-4" />
              OJ 概览
            </NavLink>
            <NavLink
              to="/rooms"
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <Building2 className="h-4 w-4" />
              机房管理
            </NavLink>
            <NavLink
              to="/contests"
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <Trophy className="h-4 w-4" />
              比赛管理
            </NavLink>
            <NavLink
              to="/files"
              className={({ isActive }) =>
                `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                  isActive
                    ? 'bg-slate-200 text-slate-900'
                    : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                }`
              }
            >
              <FolderOpen className="h-4 w-4" />
              资料管理
            </NavLink>
          </nav>
          <Separator className="my-3" />
          <FeatureSidebar />
          <Separator className="my-3" />
          <div className="px-1">
            <p className="px-2 mb-1 text-xs font-medium text-slate-400 uppercase">设置</p>
            <nav className="space-y-1">
              <NavLink
                to="/settings/oj"
                className={({ isActive }) =>
                  `flex items-center gap-2 rounded-md px-3 py-2 text-sm font-medium transition-colors ${
                    isActive
                      ? 'bg-slate-200 text-slate-900'
                      : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
                  }`
                }
              >
                <Settings className="h-4 w-4" />
                OJ 配置
              </NavLink>
            </nav>
          </div>
        </ScrollArea>
        <div className="p-4 text-xs text-slate-400">v0.1.0</div>
      </aside>

      {/* Main content */}
      <main className="flex-1 overflow-hidden p-6">
        <Outlet />
      </main>
    </div>
  )
}
