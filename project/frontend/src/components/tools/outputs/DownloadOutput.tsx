import { Download } from 'lucide-react'
import { Button } from '@/components/ui/button'

interface DownloadOutputProps {
  filename: string
  path: string
}

export function DownloadOutput({ filename, path }: DownloadOutputProps) {
  const downloadUrl = `/api/tools/download?path=${encodeURIComponent(path)}`

  return (
    <div className="rounded-lg border bg-card p-4">
      <a href={downloadUrl} download={filename}>
        <Button variant="outline" type="button">
          <Download className="mr-2 h-4 w-4" />
          {filename}
        </Button>
      </a>
    </div>
  )
}
