import { useState } from 'react'
import { CustomSelect } from '@/components/ui/select'
import { useTemplates } from '@/hooks/useRegistration'
import type { FieldDef } from '@/types/registration'

interface TemplateSelectorProps {
  onSelect: (fields: FieldDef[]) => void
}

export function TemplateSelector({ onSelect }: TemplateSelectorProps) {
  const { data: templates } = useTemplates()
  const [value, setValue] = useState('')

  const handleChange = (v: string) => {
    const id = Number(v)
    if (!id || !templates) return
    const tpl = templates.find((t) => t.id === id)
    if (tpl) onSelect(tpl.fields)
    setValue('')
  }

  const options = (templates || []).map(tpl => ({
    value: String(tpl.id),
    label: `${tpl.name}${tpl.is_builtin ? ' (内置)' : ''}`,
  }))

  return (
    <div className="space-y-1">
      <label className="text-sm font-medium">从模板加载</label>
      <CustomSelect
        value={value}
        onChange={handleChange}
        placeholder="选择模板..."
        options={options}
      />
    </div>
  )
}
