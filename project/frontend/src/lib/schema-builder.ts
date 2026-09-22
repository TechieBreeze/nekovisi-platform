import { z } from 'zod'
import type { ManifestInput } from '@/types/tool'

export function buildZodSchema(inputs: ManifestInput[]): z.ZodObject<Record<string, z.ZodTypeAny>> {
  const shape: Record<string, z.ZodTypeAny> = {}

  for (const input of inputs) {
    let field: z.ZodTypeAny

    switch (input.type) {
      case 'text':
      case 'textarea':
        field = z.string()
        if (input.required) field = (field as z.ZodString).min(1, '此字段必填')
        else field = field.optional().default('')
        break
      case 'number':
        field = z.coerce.number()
        if (input.min !== undefined) field = (field as z.ZodNumber).min(input.min, `最小值为 ${input.min}`)
        if (input.max !== undefined) field = (field as z.ZodNumber).max(input.max, `最大值为 ${input.max}`)
        if (!input.required) field = field.optional()
        break
      case 'select':
        field = z.string()
        if (input.required) field = (field as z.ZodString).min(1, '请选择')
        else field = field.optional().default('')
        break
      case 'checkbox':
        field = z.boolean().default((input.default as boolean) ?? false)
        break
      case 'file':
        field = z.any()
        if (input.required) field = field.refine((v: unknown) => v != null, '请选择文件')
        else field = field.optional()
        break
      default:
        field = z.string().optional()
    }

    shape[input.name] = field
  }

  return z.object(shape)
}

export function buildDefaultValues(inputs: ManifestInput[]): Record<string, unknown> {
  const defaults: Record<string, unknown> = {}
  for (const input of inputs) {
    if (input.default !== undefined) {
      defaults[input.name] = input.default
    } else {
      switch (input.type) {
        case 'text':
        case 'textarea':
        case 'select':
          defaults[input.name] = ''
          break
        case 'number':
          defaults[input.name] = input.min ?? 0
          break
        case 'checkbox':
          defaults[input.name] = false
          break
        case 'file':
          defaults[input.name] = null
          break
      }
    }
  }
  return defaults
}
