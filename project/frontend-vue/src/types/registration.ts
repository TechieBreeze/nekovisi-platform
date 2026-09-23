// 报名功能类型（契约对齐 project/frontend/src/types/registration.ts + 后端 RegistrationController）
// 实际端点：/api/registrations/forms... 与 /api/registrations/templates...（以旧 React 实现实际调用为准，
// /api/registration-forms、/api/field-templates 不存在，2026-09-23 curl 实测 404）

import type { FieldDef } from './templates'

export interface RegistrationForm {
  id: number
  name: string
  fields: FieldDef[]
  /** source -> 组别 */
  source_groups: Record<string, string>
  /** source -> 记录数 */
  source_counts: Record<string, number>
  created_at: string
  updated_at: string
  record_count: number
  /** 去重后的来源名列表 */
  sources: string[]
}

export interface RegistrationRecord {
  id: number
  form_id: number
  source: string
  /** 字段 key -> 值 */
  data: Record<string, unknown>
  created_at: string
  updated_at: string
}

export interface BulkImportResult {
  success_count: number
  error_count: number
  replaced: boolean
  old_count: number
  errors: Array<{ row: number; message: string }>
}

/** 导入/导出过程中文件解析结果 */
export interface ParseResult {
  headers: string[]
  rows: Record<string, unknown>[]
  totalRows: number
}

export interface ColumnMatch {
  field: FieldDef
  matchedHeader: string | null
}
