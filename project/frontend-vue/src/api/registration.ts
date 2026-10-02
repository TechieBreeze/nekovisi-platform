import { request } from './http'

import type { FieldDef } from '@/types/templates'
import type { BulkImportResult, RegistrationForm, RegistrationRecord } from '@/types/registration'

// ── 报名表 ────────────────────────────────────────────────

/** GET /api/registrations/forms */
export function listForms(): Promise<RegistrationForm[]> {
  return request<RegistrationForm[]>('/api/registrations/forms')
}

/** GET /api/registrations/forms/{formId} */
export function getForm(formId: number): Promise<RegistrationForm> {
  return request<RegistrationForm>(`/api/registrations/forms/${formId}`)
}

/** POST /api/registrations/forms */
export function createForm(data: { name: string; fields: FieldDef[] }): Promise<RegistrationForm> {
  return request<RegistrationForm>('/api/registrations/forms', {
    method: 'POST',
    body: JSON.stringify(data),
  })
}

/** PUT /api/registrations/forms/{formId}（可只传 name 或 fields） */
export function updateForm(
  formId: number,
  data: { name?: string; fields?: FieldDef[] },
): Promise<RegistrationForm> {
  return request<RegistrationForm>(`/api/registrations/forms/${formId}`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/forms/{formId} */
export function deleteForm(formId: number): Promise<void> {
  return request<void>(`/api/registrations/forms/${formId}`, { method: 'DELETE' })
}

// ── 记录 ──────────────────────────────────────────────────

/** GET /api/registrations/forms/{formId}/records */
export function listRecords(formId: number): Promise<RegistrationRecord[]> {
  return request<RegistrationRecord[]>(`/api/registrations/forms/${formId}/records`)
}

/** GET /api/registrations/forms/{formId}/records/by-source/{source} */
export function listRecordsBySource(formId: number, source: string): Promise<RegistrationRecord[]> {
  return request<RegistrationRecord[]>(
    `/api/registrations/forms/${formId}/records/by-source/${encodeURIComponent(source)}`,
  )
}

/** POST /api/registrations/forms/{formId}/records */
export function createRecord(
  formId: number,
  data: { data: Record<string, unknown>; source?: string },
): Promise<RegistrationRecord> {
  return request<RegistrationRecord>(`/api/registrations/forms/${formId}/records`, {
    method: 'POST',
    body: JSON.stringify(data),
  })
}

/** PATCH /api/registrations/forms/{formId}/records/{recordId} */
export function updateRecord(
  formId: number,
  recordId: number,
  data: { data: Record<string, unknown> },
): Promise<RegistrationRecord> {
  return request<RegistrationRecord>(`/api/registrations/forms/${formId}/records/${recordId}`, {
    method: 'PATCH',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/forms/{formId}/records（批量，body: { ids }） */
export function deleteRecords(formId: number, ids: number[]): Promise<void> {
  return request<void>(`/api/registrations/forms/${formId}/records`, {
    method: 'DELETE',
    body: JSON.stringify({ ids }),
  })
}

// ── 来源 ──────────────────────────────────────────────────

/** DELETE /api/registrations/forms/{formId}/source/{source} */
export function deleteBySource(formId: number, source: string): Promise<RegistrationForm> {
  return request<RegistrationForm>(`/api/registrations/forms/${formId}/source/${encodeURIComponent(source)}`, {
    method: 'DELETE',
  })
}

/** PUT /api/registrations/forms/{formId}/source-group */
export function setSourceGroup(formId: number, data: { source: string; group: string }): Promise<RegistrationForm> {
  return request<RegistrationForm>(`/api/registrations/forms/${formId}/source-group`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

// ── 导入 / 导出 ───────────────────────────────────────────

/** POST /api/registrations/forms/{formId}/import（同一来源重复导入将替换旧数据） */
export function importRecords(
  formId: number,
  data: { source: string; records: Record<string, unknown>[] },
): Promise<BulkImportResult> {
  return request<BulkImportResult>(`/api/registrations/forms/${formId}/import`, {
    method: 'POST',
    body: JSON.stringify(data),
  })
}

/**
 * GET /api/registrations/forms/{formId}/export?source=...
 * 返回 xlsx 二进制流；直接触发浏览器下载。
 */
export async function downloadExport(formId: number, formName: string, source?: string): Promise<void> {
  const query = source ? `?source=${encodeURIComponent(source)}` : ''
  const res = await fetch(`/api/registrations/forms/${formId}/export${query}`, {
    credentials: 'same-origin',
  })
  if (!res.ok) {
    throw new Error(`导出失败（HTTP ${res.status}）`)
  }
  const blob = await res.blob()
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = source ? `${source}.xlsx` : `${formName}.xlsx`
  a.click()
  URL.revokeObjectURL(url)
}
