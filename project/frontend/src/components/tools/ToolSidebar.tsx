import { useState } from 'react'
import { NavLink } from 'react-router-dom'
import { ChevronRight, ChevronDown } from 'lucide-react'
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from '@/components/ui/collapsible'
import { Skeleton } from '@/components/ui/skeleton'
import { useToolList } from '@/hooks/useTools'
import { DynamicIcon } from './DynamicIcon'
import type { ToolManifest } from '@/types/tool'

function groupByCategory(tools: ToolManifest[]): Record<string, ToolManifest[]> {
  const groups: Record<string, ToolManifest[]> = {}
  for (const tool of tools) {
    const category = tool.category || '未分类'
    if (!groups[category]) {
      groups[category] = []
    }
    groups[category].push(tool)
  }
  // Sort tools within each category by name (zh-CN locale)
  for (const category of Object.keys(groups)) {
    groups[category].sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
  }
  return groups
}

export function ToolSidebar() {
  const { data: tools, isLoading } = useToolList()

  if (isLoading) {
    return (
      <div className="space-y-2 px-2">
        <Skeleton className="h-5 w-20" />
        <Skeleton className="h-8 w-full" />
        <Skeleton className="h-8 w-full" />
        <Skeleton className="h-8 w-full" />
      </div>
    )
  }

  if (!tools || tools.length === 0) {
    return null
  }

  const grouped = groupByCategory(tools)

  return (
    <nav className="space-y-1 px-2">
      {Object.entries(grouped).map(([category, categoryTools]) => (
        <CategoryGroup key={category} category={category} tools={categoryTools} />
      ))}
    </nav>
  )
}

interface CategoryGroupProps {
  category: string
  tools: ToolManifest[]
}

function CategoryGroup({ category, tools }: CategoryGroupProps) {
  const [open, setOpen] = useState(true)

  return (
    <Collapsible open={open} onOpenChange={setOpen}>
      <CollapsibleTrigger className="flex w-full items-center gap-1 rounded-md px-2 py-1.5 text-xs font-medium text-slate-500 hover:text-slate-700">
        {open ? (
          <ChevronDown className="h-3.5 w-3.5" />
        ) : (
          <ChevronRight className="h-3.5 w-3.5" />
        )}
        {category}
      </CollapsibleTrigger>
      <CollapsibleContent className="space-y-0.5 pl-1">
        {tools.map(tool => (
          <NavLink
            key={tool.id}
            to={`/tools/${tool.id}`}
            className={({ isActive }) =>
              `flex items-center gap-2 rounded-md px-3 py-2 text-sm transition-colors ${
                isActive
                  ? 'bg-blue-100 text-blue-700 font-medium'
                  : 'text-slate-600 hover:bg-slate-100 hover:text-slate-900'
              }`
            }
          >
            <DynamicIcon name={tool.icon} className="h-4 w-4" />
            {tool.name}
          </NavLink>
        ))}
      </CollapsibleContent>
    </Collapsible>
  )
}
