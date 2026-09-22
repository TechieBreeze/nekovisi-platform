import { useState, useRef } from 'react'
import { useDropzone } from 'react-dropzone'
import { FolderPlus, Upload } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import {
  AlertDialog,
  AlertDialogContent,
  AlertDialogHeader,
  AlertDialogFooter,
  AlertDialogTitle,
  AlertDialogDescription,
  AlertDialogAction,
  AlertDialogCancel,
} from '@/components/ui/alert-dialog'
import { FileTree } from '@/components/files/FileTree'
import { CreateFolderDialog } from '@/components/files/CreateFolderDialog'
import { RenameDialog } from '@/components/files/RenameDialog'
import { PreviewDialog } from '@/components/files/PreviewDialog'
import {
  useFileTree,
  useUploadFile,
  useCreateFolder,
  useRenameFile,
  useDeleteFile,
} from '@/hooks/useFiles'
import type { FileNode } from '@/types/file'

export function FileManager() {
  const { data: tree, isLoading } = useFileTree()
  const uploadMutation = useUploadFile()
  const createFolderMutation = useCreateFolder()
  const renameMutation = useRenameFile()
  const deleteMutation = useDeleteFile()

  const [createFolderOpen, setCreateFolderOpen] = useState(false)
  const [renameTarget, setRenameTarget] = useState<FileNode | null>(null)
  const [previewTarget, setPreviewTarget] = useState<FileNode | null>(null)
  const [deleteTarget, setDeleteTarget] = useState<FileNode | null>(null)

  const fileInputRef = useRef<HTMLInputElement>(null)

  const handleUpload = (files: File[]) => {
    files.forEach((file) => {
      uploadMutation.mutate(
        { file, path: '' },
        {
          onSuccess: () => toast.success(`文件 "${file.name}" 上传成功`),
          onError: (err) => toast.error(`上传失败: ${err.message}`),
        }
      )
    })
  }

  const { getRootProps, getInputProps, isDragActive } = useDropzone({
    onDrop: handleUpload,
    noClick: true,
  })

  const handleCreateFolder = (name: string) => {
    createFolderMutation.mutate(
      { path: '', name },
      {
        onSuccess: () => toast.success(`文件夹 "${name}" 创建成功`),
        onError: (err) => toast.error(`创建失败: ${err.message}`),
      }
    )
  }

  const handleRename = (newName: string) => {
    if (!renameTarget) return
    renameMutation.mutate(
      { path: renameTarget.path, new_name: newName },
      {
        onSuccess: () => {
          toast.success('重命名成功')
          setRenameTarget(null)
        },
        onError: (err) => toast.error(`重命名失败: ${err.message}`),
      }
    )
  }

  const handleDelete = () => {
    if (!deleteTarget) return
    deleteMutation.mutate(deleteTarget.path, {
      onSuccess: () => {
        toast.success(`已删除 "${deleteTarget.name}"`)
        setDeleteTarget(null)
      },
      onError: (err) => toast.error(`删除失败: ${err.message}`),
    })
  }

  return (
    <div className="p-6">
      <div className="flex items-center justify-between mb-6">
        <h1 className="text-2xl font-bold text-slate-900">资料管理</h1>
        <div className="flex items-center gap-2">
          <Button variant="outline" onClick={() => setCreateFolderOpen(true)}>
            <FolderPlus className="h-4 w-4 mr-2" />
            新建文件夹
          </Button>
          <Button onClick={() => fileInputRef.current?.click()}>
            <Upload className="h-4 w-4 mr-2" />
            上传文件
          </Button>
          <input
            ref={fileInputRef}
            type="file"
            multiple
            className="hidden"
            onChange={(e) => {
              if (e.target.files) handleUpload(Array.from(e.target.files))
              e.target.value = ''
            }}
          />
        </div>
      </div>

      {uploadMutation.isPending && (
        <div className="mb-4">
          <div className="h-1 bg-slate-100 rounded-full overflow-hidden">
            <div className="h-full bg-blue-500 rounded-full animate-pulse w-2/3" />
          </div>
          <p className="text-xs text-slate-500 mt-1">上传中...</p>
        </div>
      )}

      <div
        {...getRootProps()}
        className={`border rounded-lg transition-colors ${
          isDragActive
            ? 'border-dashed border-blue-400 bg-blue-50'
            : 'border-slate-200'
        }`}
      >
        <input {...getInputProps()} />
        {isLoading ? (
          <div className="py-8 space-y-3 px-4">
            {[1, 2, 3, 4, 5].map((i) => (
              <div key={i} className="h-10 bg-slate-100 rounded animate-pulse" />
            ))}
          </div>
        ) : (
          <FileTree
            nodes={tree || []}
            onPreview={setPreviewTarget}
            onRename={setRenameTarget}
            onDelete={setDeleteTarget}
          />
        )}
        {isDragActive && (
          <div className="py-8 text-center text-blue-500 text-sm font-medium">
            释放文件以上传
          </div>
        )}
      </div>

      {/* Dialogs */}
      <CreateFolderDialog
        open={createFolderOpen}
        onOpenChange={setCreateFolderOpen}
        parentPath=""
        onConfirm={handleCreateFolder}
      />

      <RenameDialog
        open={!!renameTarget}
        onOpenChange={(open) => { if (!open) setRenameTarget(null) }}
        currentName={renameTarget?.name || ''}
        onConfirm={handleRename}
      />

      <PreviewDialog
        open={!!previewTarget}
        onOpenChange={(open) => { if (!open) setPreviewTarget(null) }}
        file={previewTarget}
      />

      <AlertDialog open={!!deleteTarget} onOpenChange={(open) => { if (!open) setDeleteTarget(null) }}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>确认删除</AlertDialogTitle>
            <AlertDialogDescription>
              {deleteTarget?.is_dir
                ? `确定要删除文件夹 "${deleteTarget?.name}" 及其所有内容吗？此操作不可撤销。`
                : `确定要删除文件 "${deleteTarget?.name}" 吗？此操作不可撤销。`}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>取消</AlertDialogCancel>
            <AlertDialogAction onClick={handleDelete} className="bg-red-600 hover:bg-red-700">
              删除
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  )
}
