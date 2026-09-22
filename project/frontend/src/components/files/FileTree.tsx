import { FolderOpen } from 'lucide-react'
import { FileItem } from './FileItem'
import { FolderItem } from './FolderItem'
import type { FileNode } from '@/types/file'

interface FileTreeProps {
  nodes: FileNode[]
  onPreview: (node: FileNode) => void
  onRename: (node: FileNode) => void
  onDelete: (node: FileNode) => void
}

export function FileTree({ nodes, onPreview, onRename, onDelete }: FileTreeProps) {
  if (nodes.length === 0) {
    return (
      <div className="flex flex-col items-center justify-center py-16 text-slate-400">
        <FolderOpen className="h-12 w-12 mb-3" />
        <p className="text-sm">暂无文件，点击上传或拖拽文件到此处</p>
      </div>
    )
  }

  return (
    <div className="py-1">
      {nodes.map((node) =>
        node.is_dir ? (
          <FolderItem
            key={node.path}
            node={node}
            depth={1}
            onPreview={onPreview}
            onRename={onRename}
            onDelete={onDelete}
          />
        ) : (
          <FileItem
            key={node.path}
            node={node}
            depth={1}
            onPreview={onPreview}
            onRename={onRename}
            onDelete={onDelete}
          />
        )
      )}
    </div>
  )
}
