import { Controller, type Control, type ControllerRenderProps, type ControllerFieldState } from 'react-hook-form'
import { useDropzone } from 'react-dropzone'
import { useCallback } from 'react'
import type { ManifestInput } from '@/types/tool'
import { Input } from '@/components/ui/input'
import { Textarea } from '@/components/ui/textarea'
import { Checkbox } from '@/components/ui/checkbox'
import { CustomSelect } from '@/components/ui/select'
import { Label } from '@/components/ui/label'
import { cn } from '@/lib/utils'

interface InputRendererProps {
  input: ManifestInput
  control: Control<Record<string, unknown>>
}

export function InputRenderer({ input, control }: InputRendererProps) {
  return (
    <Controller
      name={input.name}
      control={control}
      render={({ field, fieldState }) => (
        <div className="space-y-2">
          {input.type !== 'checkbox' && (
            <Label htmlFor={input.name}>
              {input.label}
              {input.required && <span className="text-red-500 ml-1">*</span>}
            </Label>
          )}
          {input.description && (
            <p className="text-xs text-muted-foreground">{input.description}</p>
          )}
          <FieldSwitch input={input} field={field} fieldState={fieldState} />
          {fieldState.error && (
            <p className="text-sm text-destructive">{fieldState.error.message}</p>
          )}
        </div>
      )}
    />
  )
}

interface FieldSwitchProps {
  input: ManifestInput
  field: ControllerRenderProps<Record<string, unknown>, string>
  fieldState: ControllerFieldState
}

function FieldSwitch({ input, field, fieldState }: FieldSwitchProps) {
  switch (input.type) {
    case 'text':
      return (
        <Input
          id={input.name}
          type="text"
          placeholder={input.placeholder}
          className={cn(fieldState.error && 'border-destructive')}
          {...field}
          value={(field.value as string) ?? ''}
        />
      )
    case 'number':
      return (
        <Input
          id={input.name}
          type="number"
          min={input.min}
          max={input.max}
          placeholder={input.placeholder}
          className={cn(fieldState.error && 'border-destructive')}
          {...field}
          value={(field.value as number) ?? ''}
          onChange={(e) => field.onChange(e.target.valueAsNumber || '')}
        />
      )
    case 'select':
      return (
        <CustomSelect
          value={(field.value as string) ?? ''}
          onChange={(v) => field.onChange(v)}
          placeholder="请选择..."
          options={input.options?.map(opt => ({ value: opt.value, label: opt.label })) ?? []}
        />
      )
    case 'checkbox':
      return (
        <div className="flex items-center space-x-2">
          <Checkbox
            id={input.name}
            checked={!!field.value}
            onCheckedChange={(checked) => field.onChange(checked)}
          />
          <Label htmlFor={input.name} className="font-normal">
            {input.label}
            {input.required && <span className="text-red-500 ml-1">*</span>}
          </Label>
        </div>
      )
    case 'textarea':
      return (
        <Textarea
          id={input.name}
          rows={input.rows ?? 4}
          placeholder={input.placeholder}
          className={cn(fieldState.error && 'border-destructive')}
          {...field}
          value={(field.value as string) ?? ''}
        />
      )
    case 'file':
      return <FileDropzone input={input} field={field} fieldState={fieldState} />
    default:
      return null
  }
}

function FileDropzone({ input, field, fieldState }: FieldSwitchProps) {
  const onDrop = useCallback(
    (acceptedFiles: File[]) => {
      if (acceptedFiles.length > 0) {
        field.onChange(acceptedFiles[0])
      }
    },
    [field]
  )

  const { getRootProps, getInputProps, isDragActive } = useDropzone({
    onDrop,
    multiple: false,
    accept: input.accept
      ? Object.fromEntries(
          input.accept.split(',').map((ext) => [ext.trim(), []])
        )
      : undefined,
  })

  const file = field.value as File | null

  return (
    <div
      {...getRootProps()}
      className={cn(
        'flex flex-col items-center justify-center rounded-md border-2 border-dashed p-6 cursor-pointer transition-colors',
        isDragActive && 'border-primary bg-primary/5',
        fieldState.error && 'border-destructive',
        !isDragActive && !fieldState.error && 'border-input hover:border-primary/50'
      )}
    >
      <input {...getInputProps()} />
      {file ? (
        <p className="text-sm text-foreground">{file.name}</p>
      ) : (
        <p className="text-sm text-muted-foreground">
          {isDragActive ? '释放文件到此处' : '拖拽文件到此处，或点击选择'}
        </p>
      )}
      {input.accept && (
        <p className="text-xs text-muted-foreground mt-1">
          支持格式: {input.accept}
        </p>
      )}
    </div>
  )
}
