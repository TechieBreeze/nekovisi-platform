import { Trash2, X } from 'lucide-react'
import { Button } from '@/components/ui/button'

interface BulkActionBarProps {
  selectedCount: number
  onDelete: () => void
  onClearSelection: () => void
}

export function BulkActionBar({ selectedCount, onDelete, onClearSelection }: BulkActionBarProps) {
  if (selectedCount === 0) return null

  const handleDelete = () => {
    const confirmed = window.confirm(
      `确定删除选中的 ${selectedCount} 名选手？此操作不可撤销`
    )
    if (confirmed) {
      onDelete()
    }
  }

  return (
    <div className="flex items-center gap-3 px-4 py-2 bg-blue-50 border border-blue-200 rounded-md">
      <span className="text-sm font-medium text-blue-700">
        已选择 {selectedCount} 项
      </span>
      <div className="flex gap-2 ml-auto">
        <Button
          variant="destructive"
          size="sm"
          onClick={handleDelete}
        >
          <Trash2 className="h-3.5 w-3.5 mr-1" />
          删除
        </Button>
        <Button
          variant="ghost"
          size="sm"
          onClick={onClearSelection}
        >
          <X className="h-3.5 w-3.5 mr-1" />
          取消选择
        </Button>
      </div>
    </div>
  )
}
