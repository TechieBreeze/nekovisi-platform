import { useState, useEffect, useRef, useCallback } from 'react'
import type { CellContext, RowData } from '@tanstack/react-table'
import { Input } from '@/components/ui/input'
import { Checkbox } from '@/components/ui/checkbox'
import type { FieldDef, RegistrationRecord } from '@/types/registration'

declare module '@tanstack/react-table' {
  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  interface TableMeta<TData extends RowData> {
    updateData: (rowIndex: number, columnId: string, value: unknown) => void
    fieldDefs: FieldDef[]
  }

  // eslint-disable-next-line @typescript-eslint/no-unused-vars
  interface ColumnMeta<TData extends RowData, TValue> {
    fieldType?: string
    fieldConfig?: FieldDef
  }
}

interface EditableCellProps extends CellContext<RegistrationRecord, unknown> {}

export function EditableCell({ getValue, row, column, table }: EditableCellProps) {
  const initialValue = getValue()
  const [value, setValue] = useState(initialValue)
  const [isEditing, setIsEditing] = useState(false)
  const inputRef = useRef<HTMLInputElement>(null)

  const fieldConfig = column.columnDef.meta?.fieldConfig
  const fieldType = fieldConfig?.type ?? 'text'

  useEffect(() => {
    setValue(initialValue)
  }, [initialValue])

  useEffect(() => {
    if (isEditing && inputRef.current) {
      inputRef.current.focus()
      if (inputRef.current.type !== 'date') {
        inputRef.current.select()
      }
    }
  }, [isEditing])

  const handleSave = useCallback(() => {
    setIsEditing(false)
    if (value !== initialValue) {
      table.options.meta?.updateData(row.index, column.id, value)
    }
  }, [value, initialValue, table.options.meta, row.index, column.id])

  const handleKeyDown = useCallback((e: React.KeyboardEvent) => {
    if (e.key === 'Enter') {
      handleSave()
    } else if (e.key === 'Escape') {
      setValue(initialValue)
      setIsEditing(false)
    }
  }, [handleSave, initialValue])

  // Display mode
  if (!isEditing) {
    const displayValue = formatDisplayValue(value, fieldType)
    return (
      <div
        className="cursor-text px-2 py-1 min-h-[32px] rounded hover:bg-slate-50 flex items-center"
        onClick={() => setIsEditing(true)}
        role="button"
        tabIndex={0}
        onKeyDown={(e) => { if (e.key === 'Enter') setIsEditing(true) }}
      >
        {displayValue || <span className="text-slate-400">-</span>}
      </div>
    )
  }

  // Editing mode - render based on field type
  switch (fieldType) {
    case 'select':
      return (
        <select
          className="w-full h-8 px-2 rounded border bg-white ring-2 ring-blue-500 text-sm focus:outline-none"
          value={(value as string) ?? ''}
          onChange={(e) => {
            setValue(e.target.value)
          }}
          onBlur={handleSave}
          onKeyDown={handleKeyDown}
          autoFocus
        >
          <option value="">请选择</option>
          {fieldConfig?.options?.map((opt) => (
            <option key={opt} value={opt}>{opt}</option>
          ))}
        </select>
      )

    case 'multiselect':
      return (
        <div className="flex flex-wrap gap-1 p-1 rounded border bg-white ring-2 ring-blue-500">
          {fieldConfig?.options?.map((opt) => {
            const selected = Array.isArray(value) ? (value as string[]).includes(opt) : false
            return (
              <label key={opt} className="flex items-center gap-1 text-xs px-1">
                <Checkbox
                  checked={selected}
                  onCheckedChange={(checked) => {
                    const current = Array.isArray(value) ? [...(value as string[])] : []
                    if (checked) {
                      current.push(opt)
                    } else {
                      const idx = current.indexOf(opt)
                      if (idx >= 0) current.splice(idx, 1)
                    }
                    setValue(current)
                  }}
                />
                {opt}
              </label>
            )
          })}
          <button
            className="text-xs text-blue-600 ml-auto px-1"
            onClick={handleSave}
            type="button"
          >
            确定
          </button>
        </div>
      )

    case 'number':
      return (
        <Input
          ref={inputRef}
          type="number"
          className="h-8 ring-2 ring-blue-500 bg-white"
          value={(value as number) ?? ''}
          min={fieldConfig?.min}
          max={fieldConfig?.max}
          onChange={(e) => setValue(e.target.value === '' ? '' : Number(e.target.value))}
          onBlur={handleSave}
          onKeyDown={handleKeyDown}
        />
      )

    case 'date':
      return (
        <Input
          ref={inputRef}
          type="date"
          className="h-8 ring-2 ring-blue-500 bg-white"
          value={(value as string) ?? ''}
          onChange={(e) => setValue(e.target.value)}
          onBlur={handleSave}
          onKeyDown={handleKeyDown}
        />
      )

    default: // text, textarea
      return (
        <Input
          ref={inputRef}
          type="text"
          className="h-8 ring-2 ring-blue-500 bg-white"
          value={(value as string) ?? ''}
          maxLength={fieldConfig?.maxLength}
          onChange={(e) => setValue(e.target.value)}
          onBlur={handleSave}
          onKeyDown={handleKeyDown}
        />
      )
  }
}

function formatDisplayValue(value: unknown, fieldType: string): string {
  if (value === null || value === undefined || value === '') return ''
  if (fieldType === 'multiselect' && Array.isArray(value)) {
    return (value as string[]).join(', ')
  }
  return String(value)
}
