import { Trash2, Plus } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { CustomSelect } from '@/components/ui/select'
import { Checkbox } from '@/components/ui/checkbox'
import type { FieldDef, FieldType } from '@/types/registration'

const FIELD_TYPES: { value: FieldType; label: string }[] = [
  { value: 'text', label: '文本' },
  { value: 'textarea', label: '多行文本' },
  { value: 'number', label: '数字' },
  { value: 'select', label: '单选' },
  { value: 'multiselect', label: '多选' },
  { value: 'date', label: '日期' },
]

interface FieldEditorProps {
  fields: FieldDef[]
  onChange: (fields: FieldDef[]) => void
}

export function FieldEditor({ fields, onChange }: FieldEditorProps) {
  const addField = () => {
    onChange([
      ...fields,
      { key: `field_${Date.now()}`, label: '', type: 'text', required: false },
    ])
  }

  const removeField = (index: number) => {
    onChange(fields.filter((_, i) => i !== index))
  }

  const updateField = (index: number, updates: Partial<FieldDef>) => {
    const updated = fields.map((f, i) => {
      if (i !== index) return f
      const merged = { ...f, ...updates }
      // 类型切换时清除不适用的验证属性
      if (updates.type && updates.type !== f.type) {
        if (updates.type !== 'number') {
          delete merged.min
          delete merged.max
        }
        if (updates.type !== 'text' && updates.type !== 'textarea') {
          delete merged.maxLength
        }
        if (updates.type !== 'select' && updates.type !== 'multiselect') {
          delete merged.options
        }
      }
      return merged
    })
    onChange(updated)
  }

  return (
    <div className="space-y-2">
      {fields.map((field, index) => (
        <div key={field.key} className="flex items-center gap-2">
          <Input
            placeholder="字段名"
            value={field.label}
            onChange={(e) => updateField(index, { label: e.target.value })}
            className="flex-1"
          />
          <CustomSelect
            value={field.type}
            onChange={(v) => updateField(index, { type: v as FieldType })}
            className="w-28"
            options={FIELD_TYPES.map(t => ({ value: t.value, label: t.label }))}
          />
          <label className="flex items-center gap-1 text-xs whitespace-nowrap">
            <Checkbox
              checked={field.required}
              onCheckedChange={(checked) => updateField(index, { required: !!checked })}
            />
            必填
          </label>
          <Button variant="ghost" size="icon" onClick={() => removeField(index)} className="h-8 w-8 shrink-0">
            <Trash2 className="h-4 w-4" />
          </Button>
        </div>
      ))}
      <Button variant="outline" size="sm" onClick={addField} className="w-full">
        <Plus className="h-4 w-4 mr-1" />
        添加字段
      </Button>
    </div>
  )
}
