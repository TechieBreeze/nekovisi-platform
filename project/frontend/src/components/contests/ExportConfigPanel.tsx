import { useState, useEffect, useRef } from 'react'
import { useQueryClient } from '@tanstack/react-query'
import {
  DndContext,
  closestCenter,
  KeyboardSensor,
  PointerSensor,
  useSensor,
  useSensors,
  type DragEndEvent,
} from '@dnd-kit/core'
import { restrictToVerticalAxis, restrictToParentElement } from '@dnd-kit/modifiers'
import {
  arrayMove,
  SortableContext,
  sortableKeyboardCoordinates,
  useSortable,
  verticalListSortingStrategy,
} from '@dnd-kit/sortable'
import { CSS } from '@dnd-kit/utilities'
import { Download, X, Plus, GripVertical } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'

// 固定可用的系统字段
const SYSTEM_FIELDS = [
  { key: '__seat_label__', label: '座位号', source: '系统' },
  { key: '__username__', label: '账号', source: '系统' },
  { key: '__password__', label: '密码', source: '系统' },
]

interface ExportConfigPanelProps {
  formFields: { key: string; label: string }[]
  savedFields: string[]
  contestId: number
  rooms: { id: number; name: string; hasAssignments: boolean }[]
  onExport: (format: 'excel' | 'pdf', fields: string[], roomIds: number[] | null) => void
  isExporting: boolean
}

function SortableItem({ label, source, onRemove }: { label: string; source: string; onRemove: () => void }) {
  const { attributes, listeners, setNodeRef, transform, transition, isDragging } = useSortable({ id: label })

  const style = {
    transform: CSS.Transform.toString(transform),
    transition,
    opacity: isDragging ? 0.5 : 1,
  }

  return (
    <div
      ref={setNodeRef}
      style={style}
      className="flex items-center gap-2 px-3 py-2 text-sm border-b last:border-b-0 bg-white"
    >
      <button type="button" className="cursor-grab active:cursor-grabbing text-muted-foreground hover:text-foreground" {...attributes} {...listeners}>
        <GripVertical className="h-3.5 w-3.5" />
      </button>
      <span className="flex-1">
        {label}
        <span className="ml-2 text-xs text-muted-foreground">{source}</span>
      </span>
      <button
        type="button"
        className="p-0.5 text-muted-foreground hover:text-destructive"
        onClick={onRemove}
      >
        <X className="h-3.5 w-3.5" />
      </button>
    </div>
  )
}

export function ExportConfigPanel({
  formFields,
  savedFields,
  contestId,
  rooms,
  onExport,
  isExporting,
}: ExportConfigPanelProps) {
  const [format, setFormat] = useState<'excel' | 'pdf'>('excel')
  const qc = useQueryClient()

  const allFields = [...SYSTEM_FIELDS, ...formFields.map((f) => ({ key: f.key, label: f.label, source: '报名表' }))]

  const [activeFields, setActiveFields] = useState<string[]>(() => {
    if (savedFields.length > 0) return savedFields
    return allFields.map((f) => f.label)
  })

  // savedFields 从后端更新时同步
  const prevSavedRef = useRef(savedFields)
  useEffect(() => {
    if (savedFields.length > 0 && savedFields !== prevSavedRef.current) {
      setActiveFields(savedFields)
      prevSavedRef.current = savedFields
    }
  }, [savedFields])

  // 自动保存字段配置
  const saveFields = (fields: string[]) => {
    setActiveFields(fields)
    fetch(`/api/contests/${contestId}/export-fields`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(fields),
    }).then(() => {
      qc.invalidateQueries({ queryKey: ['contests', contestId] })
    }).catch(() => {})
  }

  const inactiveFields = allFields.filter((f) => !activeFields.includes(f.label))

  const sensors = useSensors(
    useSensor(PointerSensor, { activationConstraint: { distance: 5 } }),
    useSensor(KeyboardSensor, { coordinateGetter: sortableKeyboardCoordinates })
  )

  const handleDragEnd = (event: DragEndEvent) => {
    const { active, over } = event
    if (over && active.id !== over.id) {
      const oldIndex = activeFields.indexOf(active.id as string)
      const newIndex = activeFields.indexOf(over.id as string)
      saveFields(arrayMove(activeFields, oldIndex, newIndex))
    }
  }

  const addField = (label: string) => {
    saveFields([...activeFields, label])
  }

  const removeField = (label: string) => {
    saveFields(activeFields.filter((f) => f !== label))
  }

  const roomsWithData = rooms.filter((r) => r.hasAssignments)

  // 预览示例数据
  const getPreviewValue = (label: string, row: number): string => {
    const examples: Record<string, string[]> = {
      '座位号': ['A01', 'A02', 'A03'],
      '账号': ['contest001', 'contest002', 'contest003'],
      '密码': ['xK7mNp', 'qR3vYt', 'hJ9wBc'],
    }
    if (examples[label]) return examples[label][row] || ''
    // 报名表字段用占位
    const placeholders: Record<string, string[]> = {
      '姓名': ['张三', '李四', '王五'],
      '学校': ['东华大学', '华东理工', '上海理工'],
      '学号': ['2024001', '2024002', '2024003'],
      '联系方式': ['138****1234', '139****5678', '137****9012'],
    }
    return placeholders[label]?.[row] || `${label}${row + 1}`
  }

  return (
    <div className="h-full flex flex-col gap-6">
      {/* 格式选择 */}
      <div className="space-y-2 shrink-0">
        <Label className="text-sm font-semibold">导出格式</Label>
        <Select value={format} onValueChange={(v) => setFormat(v as 'excel' | 'pdf')}>
          <SelectTrigger className="w-48">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="excel">Excel (.xlsx)</SelectItem>
            <SelectItem value="pdf">PDF (.pdf)</SelectItem>
          </SelectContent>
        </Select>
      </div>

      {/* 字段配置 + 预览 */}
      <div className="flex-1 min-h-0 flex flex-col gap-3">
        {/* 列配置 */}
        <div className="flex-1 min-h-0 flex flex-col">
          <Label className="text-sm font-semibold shrink-0">导出列（拖拽排序，× 移除）</Label>
          <div className="mt-2 flex gap-3 flex-1 min-h-0">
            {/* 可添加字段 */}
            <div className="w-28 shrink-0 border p-2 space-y-1 overflow-auto">
              <span className="text-xs text-muted-foreground font-medium">可添加</span>
              {inactiveFields.length === 0 ? (
                <p className="text-xs text-muted-foreground">已全部添加</p>
              ) : (
                inactiveFields.map((field) => (
                  <button
                    key={field.key}
                    type="button"
                    className="flex items-center gap-1 w-full px-2 py-1.5 text-xs hover:bg-muted text-muted-foreground hover:text-foreground transition-colors text-left"
                    onClick={() => addField(field.label)}
                  >
                    <Plus className="h-3 w-3 shrink-0" />
                    <span className="truncate">{field.label}</span>
                  </button>
                ))
              )}
            </div>

            {/* 已选字段 - 可拖拽排序 */}
            <div className="flex-1 min-h-0 border bg-slate-50 overflow-y-auto overflow-x-hidden">
              {activeFields.length === 0 ? (
                <p className="text-sm text-muted-foreground py-4 text-center">请至少添加一个字段</p>
              ) : (
                <DndContext sensors={sensors} collisionDetection={closestCenter} onDragEnd={handleDragEnd} modifiers={[restrictToVerticalAxis, restrictToParentElement]}>
                  <SortableContext items={activeFields} strategy={verticalListSortingStrategy}>
                    {activeFields.map((label) => (
                      <SortableItem key={label} label={label} source={allFields.find((f) => f.label === label)?.source || ''} onRemove={() => removeField(label)} />
                    ))}
                  </SortableContext>
                </DndContext>
              )}
            </div>
          </div>
        </div>

        {/* 预览 */}
        <div className="shrink-0 flex flex-col border max-h-36 overflow-auto">
          <div className="px-3 py-1.5 border-b bg-muted/30 text-xs text-muted-foreground shrink-0">
            预览
          </div>
          <div className="flex-1 min-h-0 overflow-auto">
            {activeFields.length === 0 ? (
              <p className="text-sm text-muted-foreground p-3">无列可预览</p>
            ) : (
              <table className="w-full text-xs">
                <thead>
                  <tr className="border-b bg-slate-50">
                    {activeFields.map((label) => (
                      <th key={label} className="px-3 py-1.5 text-left font-medium text-muted-foreground whitespace-nowrap">
                        {label}
                      </th>
                    ))}
                  </tr>
                </thead>
                <tbody>
                  {[0, 1, 2].map((i) => (
                    <tr key={i} className="border-b last:border-b-0">
                      {activeFields.map((label) => (
                        <td key={label} className="px-3 py-1.5 whitespace-nowrap text-muted-foreground">
                          {getPreviewValue(label, i)}
                        </td>
                      ))}
                    </tr>
                  ))}
                </tbody>
              </table>
            )}
          </div>
        </div>
      </div>

      {/* 导出按钮 */}
      <div className="space-y-3 shrink-0">
        <div className="flex flex-wrap gap-2">
          <Button
            onClick={() => onExport(format, activeFields, null)}
            disabled={isExporting || activeFields.length === 0}
          >
            <Download className="mr-2 h-4 w-4" />
            {isExporting ? '导出中...' : '导出全部机房'}
          </Button>
        </div>

        {roomsWithData.length > 0 && (
          <div className="space-y-2">
            <p className="text-xs text-muted-foreground">单独导出某个机房：</p>
            <div className="flex flex-wrap gap-2">
              {roomsWithData.map((room) => (
                <Button
                  key={room.id}
                  variant="outline"
                  size="sm"
                  onClick={() => onExport(format, activeFields, [room.id])}
                  disabled={isExporting || activeFields.length === 0}
                >
                  <Download className="mr-1 h-3 w-3" />
                  {room.name}
                </Button>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  )
}
