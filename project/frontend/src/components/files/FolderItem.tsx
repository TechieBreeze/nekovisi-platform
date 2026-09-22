import { useState } from 'react'
import { ChevronRight, ChevronDown, Folder, MoreVertical, Pencil, Trash2 } from 'lucide-react'
import { Collapsible, CollapsibleTrigger, CollapsibleContent } from '@/components/ui/collapsible'
import {
  DropdownMenu,
  DropdownMenuTrigger,
  DropdownMenuContent,
  DropdownMenuItem,
} from '@/components/ui/dropdown-menu'
import { Button } from '@/components/ui/button'
import { FileItem } from './FileItem'
import type { FileNode } from '@/types/file'

interface FolderItemProps {
  node: FileNode
  depth: number
  onPreview: (node: FileNode) => void
  onRename: (node: FileNode) => void
  onDelete: (node: FileNode) => void
}

export function FolderItem({ node, depth, onPreview, onRename, onDelete }: FolderItemProps) {
  const [open, setOpen] = useState(false)

  return (
    <Collapsible open={open} onOpenChange={setOpen}>
      <div
        className="flex items-center h-10 hover:bg-slate-50 group"
        style={{ paddingLeft: `${depth * 32}px` }}
      >
        <CollapsibleTrigger asChild>
          <button className="flex items-center gap-2 flex-1 min-w-0 text-left">
            {open ? (
              <ChevronDown className="h-4 w-4 text-slate-500 shrink-0" />
            ) : (
              <ChevronRight className="h-4 w-4 text-slate-500 shrink-0" />
            )}
            <Folder className="h-4 w-4 text-amber-500 shrink-0" />
            <span className="text-sm text-slate-700 truncate">{node.name}</span>
          </button>
        </CollapsibleTrigger>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <Button
              variant="ghost"
              size="icon"
              className="h-7 w-7 opacity-0 group-hover:opacity-100 mr-2"
            >
              <MoreVertical className="h-4 w-4" />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end">
            <DropdownMenuItem onClick={() => onRename(node)}>
              <Pencil className="h-4 w-4 mr-2" />
              重命名
            </DropdownMenuItem>
            <DropdownMenuItem onClick={() => onDelete(node)} className="text-red-600 focus:text-red-600">
              <Trash2 className="h-4 w-4 mr-2" />
              删除
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
      <CollapsibleContent>
        {node.children?.map((child) =>
          child.is_dir ? (
            <FolderItem
              key={child.path}
              node={child}
              depth={depth + 1}
              onPreview={onPreview}
              onRename={onRename}
              onDelete={onDelete}
            />
          ) : (
            <FileItem
              key={child.path}
              node={child}
              depth={depth + 1}
              onPreview={onPreview}
              onRename={onRename}
              onDelete={onDelete}
            />
          )
        )}
      </CollapsibleContent>
    </Collapsible>
  )
}
