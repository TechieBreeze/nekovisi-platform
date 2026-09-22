import { useState, useMemo } from 'react'
import { toast } from 'sonner'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Textarea } from '@/components/ui/textarea'
import { useAddSeats, useReplaceSeats } from '@/hooks/useRooms'
import type { Room } from '@/types/contest'

interface SeatEditorProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  room: Room
  /** replace=true 时全量替换，否则追加 */
  replace?: boolean
}

export function SeatEditor({ open, onOpenChange, room, replace = false }: SeatEditorProps) {
  const [mode, setMode] = useState<'rule' | 'manual'>('rule')
  const [prefix, setPrefix] = useState('')
  const [start, setStart] = useState('1')
  const [end, setEnd] = useState('60')
  const [manualText, setManualText] = useState('')

  const addSeats = useAddSeats()
  const replaceSeats = useReplaceSeats()

  // 规则模式预览
  const preview = useMemo(() => {
    if (mode !== 'rule' || !prefix || !start || !end) return []
    const s = parseInt(start, 10)
    const e = parseInt(end, 10)
    if (isNaN(s) || isNaN(e) || e < s || e - s + 1 > 500) return []
    const width = String(e).length
    return Array.from({ length: Math.min(e - s + 1, 10) }, (_, i) =>
      `${prefix}${String(s + i).padStart(width, '0')}`
    )
  }, [mode, prefix, start, end])

  const totalCount = useMemo(() => {
    if (mode === 'rule') {
      const s = parseInt(start, 10)
      const e = parseInt(end, 10)
      if (isNaN(s) || isNaN(e) || e < s) return 0
      return e - s + 1
    }
    return manualText.split('\n').filter((l) => l.trim()).length
  }, [mode, start, end, manualText])

  const handleSubmit = () => {
    const mutation = replace ? replaceSeats : addSeats

    if (mode === 'rule') {
      const s = parseInt(start, 10)
      const e = parseInt(end, 10)
      if (!prefix.trim() || isNaN(s) || isNaN(e)) {
        toast.error('请填写完整的规则参数')
        return
      }
      mutation.mutate(
        { roomId: room.id, data: { mode: 'rule', prefix: prefix.trim(), start: s, end: e } },
        {
          onSuccess: () => {
            toast.success(`已${replace ? '替换' : '添加'} ${e - s + 1} 个座位`)
            onOpenChange(false)
          },
          onError: (err) => toast.error(err.message),
        }
      )
    } else {
      const labels = manualText
        .split('\n')
        .map((l) => l.trim())
        .filter(Boolean)
      if (labels.length === 0) {
        toast.error('请输入至少一个座位号')
        return
      }
      mutation.mutate(
        { roomId: room.id, data: { mode: 'manual', labels } },
        {
          onSuccess: () => {
            toast.success(`已${replace ? '替换' : '添加'} ${labels.length} 个座位`)
            onOpenChange(false)
          },
          onError: (err) => toast.error(err.message),
        }
      )
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{replace ? '替换座位' : '生成座位'} — {room.name}</DialogTitle>
        </DialogHeader>
        <div className="space-y-4 py-4">
          {/* 模式切换 */}
          <div className="flex gap-4">
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="seat-mode"
                checked={mode === 'rule'}
                onChange={() => setMode('rule')}
                className="accent-primary"
              />
              <span className="text-sm font-medium">规则生成</span>
            </label>
            <label className="flex items-center gap-2 cursor-pointer">
              <input
                type="radio"
                name="seat-mode"
                checked={mode === 'manual'}
                onChange={() => setMode('manual')}
                className="accent-primary"
              />
              <span className="text-sm font-medium">手动输入</span>
            </label>
          </div>

          {mode === 'rule' ? (
            <div className="space-y-3">
              <div className="grid grid-cols-3 gap-3">
                <div className="space-y-1">
                  <Label htmlFor="seat-prefix">前缀</Label>
                  <Input
                    id="seat-prefix"
                    value={prefix}
                    onChange={(e) => setPrefix(e.target.value)}
                    placeholder="A"
                  />
                </div>
                <div className="space-y-1">
                  <Label htmlFor="seat-start">起始</Label>
                  <Input
                    id="seat-start"
                    type="number"
                    value={start}
                    onChange={(e) => setStart(e.target.value)}
                    min={0}
                  />
                </div>
                <div className="space-y-1">
                  <Label htmlFor="seat-end">结束</Label>
                  <Input
                    id="seat-end"
                    type="number"
                    value={end}
                    onChange={(e) => setEnd(e.target.value)}
                    min={0}
                  />
                </div>
              </div>
              {preview.length > 0 && (
                <div className="rounded-md bg-muted p-3 text-sm">
                  <p className="text-muted-foreground mb-1">
                    预览（共 {totalCount} 个）：
                  </p>
                  <p className="font-mono text-xs">
                    {preview.join(', ')}
                    {totalCount > 10 && ', ...'}
                  </p>
                </div>
              )}
            </div>
          ) : (
            <div className="space-y-2">
              <Label htmlFor="seat-manual">每行一个座位号</Label>
              <Textarea
                id="seat-manual"
                value={manualText}
                onChange={(e) => setManualText(e.target.value)}
                placeholder={"A01\nA02\nA03"}
                rows={8}
                className="font-mono text-sm"
              />
              {totalCount > 0 && (
                <p className="text-sm text-muted-foreground">
                  共 {totalCount} 个座位
                </p>
              )}
            </div>
          )}
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>
            取消
          </Button>
          <Button
            onClick={handleSubmit}
            disabled={totalCount === 0 || addSeats.isPending || replaceSeats.isPending}
          >
            确认{replace ? '替换' : '添加'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
