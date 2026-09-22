import { z } from 'zod'
import type { FieldDef } from '@/types/registration'

/**
 * 根据报名表字段定义动态生成 Zod 验证 schema
 * 用于行内编辑时的单字段验证
 */
export function buildRegistrationSchema(fields: FieldDef[]): z.ZodObject<Record<string, z.ZodTypeAny>> {
  const shape: Record<string, z.ZodTypeAny> = {}

  for (const field of fields) {
    let schema: z.ZodTypeAny

    switch (field.type) {
      case 'text':
      case 'textarea': {
        let s = z.string()
        if (field.required) s = s.min(1, '此字段必填')
        if (field.maxLength) s = s.max(field.maxLength, `最多 ${field.maxLength} 个字符`)
        schema = field.required ? s : s.optional().or(z.literal(''))
        break
      }
      case 'number': {
        let n = z.coerce.number()
        if (field.min !== undefined) n = n.min(field.min, `最小值为 ${field.min}`)
        if (field.max !== undefined) n = n.max(field.max, `最大值为 ${field.max}`)
        schema = field.required ? n : n.optional()
        break
      }
      case 'select': {
        let s = z.string()
        if (field.required) s = s.min(1, '请选择')
        schema = field.required ? s : s.optional().or(z.literal(''))
        break
      }
      case 'multiselect': {
        let a = z.array(z.string())
        if (field.required) a = a.min(1, '至少选择一项')
        schema = field.required ? a : a.optional()
        break
      }
      case 'date': {
        let s = z.string()
        if (field.required) s = s.min(1, '请选择日期')
        schema = field.required ? s : s.optional().or(z.literal(''))
        break
      }
      default:
        schema = z.string().optional()
    }

    shape[field.key] = schema
  }

  return z.object(shape)
}

/**
 * 验证单个字段值
 */
export function validateField(field: FieldDef, value: unknown): string | null {
  const schema = buildRegistrationSchema([field])
  const result = schema.safeParse({ [field.key]: value })
  if (result.success) return null
  const error = result.error.issues[0]
  return error?.message ?? '验证失败'
}
