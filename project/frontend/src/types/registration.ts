export type FieldType = 'text' | 'textarea' | 'number' | 'select' | 'multiselect' | 'date'

export interface FieldDef {
  key: string
  label: string
  type: FieldType
  required: boolean
  maxLength?: number
  min?: number
  max?: number
  options?: string[]
}

export interface RegistrationForm {
  id: number
  name: string
  fields: FieldDef[]
  source_groups: Record<string, string>
  source_counts: Record<string, number>
  created_at: string
  updated_at: string
  record_count: number
  sources: string[]
}

export interface RegistrationRecord {
  id: number
  form_id: number
  source: string
  data: Record<string, unknown>
  created_at: string
  updated_at: string
}

export interface FieldTemplate {
  id: number
  name: string
  fields: FieldDef[]
  is_builtin: boolean
  created_at: string
}

export interface BulkImportResult {
  success_count: number
  error_count: number
  replaced: boolean
  old_count: number
  errors: Array<{ row: number; message: string }>
}
