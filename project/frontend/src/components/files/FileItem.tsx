import { FileText, FileImage, File as FileIcon, MoreVertical, Eye, Pencil, Trash2 } from 'lucide-react'
import {
  DropdownMenu,
  DropdownMenuTrigger,
  DropdownMenuContent,
  DropdownMenuItem,
} from '@/components/ui/dropdown-menu'
import { Button } from '@/components/ui/button'
import type { FileNode } from '@/types/file'

interface FileItemProps {
  node: FileNode
  depth: number
  onPreview: (node: FileNode) => void
  onRename: (node: FileNode) => void
  onDelete: (node: FileNode) => void
}

function getFileIcon(name: string) {
  const ext = name.split('.').pop()?.toLowerCase() || ''
  const imageExts = ['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg']
  if (imageExts.includes(ext)) return <FileImage className="h-4 w-4 text-slate-400" />
  const docExts = ['pdf', 'doc', 'docx', 'txt', 'md', 'markdown']
  if (docExts.includes(ext)) return <FileText className="h-4 w-4 text-slate-400" />
  return <FileIcon className="h-4 w-4 text-slate-400" />
}

function formatSize(bytes: number | null): string {
  if (bytes === null || bytes === undefined) return ''
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`
}

export function FileItem({ node, depth, onPreview, onRename, onDelete }: FileItemProps) {
  return (
    <div
      className="flex items-center h-10 hover:bg-slate-50 group"
      style={{ paddingLeft: `${depth * 32}px` }}
    >
      <div className="flex items-center gap-2 flex-1 min-w-0">
        {getFileIcon(node.name)}
        <span
          className="text-sm text-slate-700 truncate cursor-pointer hover:underline"
          onClick={() => onPreview(node)}
        >
          {node.name}
        </span>
        <span className="text-xs text-slate-400 tabular-nums ml-auto mr-2">
          {formatSize(node.size)}
        </span>
      </div>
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
          <DropdownMenuItem onClick={() => onPreview(node)}>
            <Eye className="h-4 w-4 mr-2" />
            预览
          </DropdownMenuItem>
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
  )
}
