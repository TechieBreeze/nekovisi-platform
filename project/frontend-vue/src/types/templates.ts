// 报名模板（契约对齐 project/frontend/src/types/registration.ts + 后端 RegistrationController /templates）

export type FieldType = 'text' | 'textarea' | 'number' | 'select' | 'multiselect' | 'date'

export interface FieldDef {
  key: string
  label: string
  type: FieldType
  required: boolean
  maxLength?: number | null
  min?: number | null
  max?: number | null
  options?: string[] | null
}

export interface FieldTemplate {
  id: number
  name: string
  fields: FieldDef[]
  is_builtin: boolean
  created_at: string
}
