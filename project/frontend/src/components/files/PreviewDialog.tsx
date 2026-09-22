import { useState, useEffect } from 'react'
import { marked } from 'marked'
import { Download, FileText } from 'lucide-react'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { API_BASE } from '@/lib/api'
import type { FileNode } from '@/types/file'

interface PreviewDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  file: FileNode | null
}

function getExtension(name: string): string {
  return name.split('.').pop()?.toLowerCase() || ''
}

export function PreviewDialog({ open, onOpenChange, file }: PreviewDialogProps) {
  const [mdHtml, setMdHtml] = useState('')

  useEffect(() => {
    if (!file || !open) return
    const ext = getExtension(file.name)
    if (ext === 'md' || ext === 'markdown') {
      fetch(`${API_BASE}/files/preview/${file.path}`)
        .then((res) => res.text())
        .then((text) => {
          const html = marked(text) as string
          setMdHtml(html)
        })
        .catch(() => setMdHtml('<p>加载失败</p>'))
    }
  }, [file, open])

  if (!file) return null

  const ext = getExtension(file.name)
  const previewUrl = `${API_BASE}/files/preview/${file.path}`
  const downloadUrl = `${API_BASE}/files/download/${file.path}`

  const imageExts = ['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg']
  const isImage = imageExts.includes(ext)
  const isPdf = ext === 'pdf'
  const isMarkdown = ext === 'md' || ext === 'markdown'

  const renderContent = () => {
    if (isPdf) {
      return <iframe src={previewUrl} className="w-full h-[70vh]" title={file.name} />
    }
    if (isImage) {
      return <img src={previewUrl} alt={file.name} className="max-h-[70vh] object-contain mx-auto" />
    }
    if (isMarkdown) {
      return (
        <div
          className="prose prose-sm max-w-none max-h-[70vh] overflow-auto p-4"
          dangerouslySetInnerHTML={{ __html: mdHtml }}
        />
      )
    }
    // Fallback: show file info + download button
    return (
      <div className="flex flex-col items-center justify-center py-12 gap-4">
        <FileText className="h-16 w-16 text-slate-300" />
        <p className="text-sm text-slate-600">{file.name}</p>
        <p className="text-xs text-slate-400">
          {file.size !== null ? `${(file.size / 1024).toFixed(1)} KB` : '未知大小'}
        </p>
        <Button asChild>
          <a href={downloadUrl} download>
            <Download className="h-4 w-4 mr-2" />
            下载文件
          </a>
        </Button>
      </div>
    )
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-4xl">
        <DialogHeader>
          <DialogTitle>{file.name}</DialogTitle>
        </DialogHeader>
        {renderContent()}
      </DialogContent>
    </Dialog>
  )
}
