import { request } from './http'
import { toast } from 'vue-sonner'

import type { FieldDef } from '@/types/templates'
import type { BulkImportResult, RegistrationForm, RegistrationRecord } from '@/types/registration'

// ── 冻结守卫 ──────────────────────────────────────────────

/**
 * 已被归档比赛锁定的报名表：只能读 / 导出，任何写操作后端都会 400。
 *
 * <p>冻结状态缓存在模块级 Map：调用方不必为了调写接口先拉一遍表详情。
 * `markFormFrozen` 在读到表数据时调用，`isFormFrozen` 在写操作前查。
 *
 * <p>为什么放在 api 层而不是各个组件：写入口散落在 7 个组件里
 * （RegistrationView / RegistrationTable / EditFieldsDialog / AddRecordDialog /
 * SourceDetailView / SourcesTab / ImportDialog），逐个组件加判断容易漏，
 * 而且将来新增调用点同样会漏。api 层是唯一必经之路。
 *
 * <p>这是**体验优化**，不是安全边界 —— 后端 RegistrationFormGuard 才是真正
 * 的拦截点。这里只是让用户点了按钮就得到明确提示，而不是发一个必然失败的
 * 请求再在别处弹一个不知所谓的 400。
 */
const frozenForms = new Map<number, boolean>()

/** 记录表状态（从任何读到 RegistrationForm 的地方调用） */
export function markFormFrozen(form: { id: number; frozen?: boolean } | null | undefined): void {
  if (form && typeof form.id === 'number') {
    frozenForms.set(form.id, form.frozen === true)
  }
}

export function isFormFrozen(formId: number): boolean {
  return frozenForms.get(formId) === true
}

/**
 * 写操作前的冻结检查。冻结则提示并返回 false，调用方应直接 return。
 * @returns true = 可以继续发请求
 */
export function assertFormWritable(formId: number, action: string): boolean {
  if (!isFormFrozen(formId)) return true
  toast.error(`该报名表已被归档比赛冻结，无法${action}。如需修改请复制该表新建一张`)
  return false
}

/** 清缓存（删除报名表后调用，避免 id 复用时状态残留） */
export function forgetForm(formId: number): void {
  frozenForms.delete(formId)
}

// ── 报名表 ────────────────────────────────────────────────

/** GET /api/registrations/forms */
export async function listForms(): Promise<RegistrationForm[]> {
  const forms = await request<RegistrationForm[]>('/api/registrations/forms')
  // 顺便刷新冻结状态缓存：用户进页面时就能知道哪些表不能编辑
  forms.forEach(markFormFrozen)
  return forms
}

/** GET /api/registrations/forms/{formId} */
export async function getForm(formId: number): Promise<RegistrationForm> {
  const form = await request<RegistrationForm>(`/api/registrations/forms/${formId}`)
  markFormFrozen(form)
  return form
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
  if (!assertFormWritable(formId, '修改表结构')) return Promise.reject(new Error('表单已冻结'))
  return request<RegistrationForm>(`/api/registrations/forms/${formId}`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/forms/{formId} */
export function deleteForm(formId: number): Promise<void> {
  if (!assertFormWritable(formId, '删除报名表')) return Promise.reject(new Error('表单已冻结'))
  const p = request<void>(`/api/registrations/forms/${formId}`, { method: 'DELETE' })
  forgetForm(formId)
  return p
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
  if (!assertFormWritable(formId, '添加报名')) return Promise.reject(new Error('表单已冻结'))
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
  if (!assertFormWritable(formId, '修改报名')) return Promise.reject(new Error('表单已冻结'))
  return request<RegistrationRecord>(`/api/registrations/forms/${formId}/records/${recordId}`, {
    method: 'PATCH',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/forms/{formId}/records（批量，body: { ids }） */
export function deleteRecords(formId: number, ids: number[]): Promise<void> {
  if (!assertFormWritable(formId, '删除报名')) return Promise.reject(new Error('表单已冻结'))
  return request<void>(`/api/registrations/forms/${formId}/records`, {
    method: 'DELETE',
    body: JSON.stringify({ ids }),
  })
}

// ── 来源 ──────────────────────────────────────────────────

/** DELETE /api/registrations/forms/{formId}/source/{source} */
export function deleteBySource(formId: number, source: string): Promise<RegistrationForm> {
  if (!assertFormWritable(formId, '删除来源数据')) return Promise.reject(new Error('表单已冻结'))
  return request<RegistrationForm>(`/api/registrations/forms/${formId}/source/${encodeURIComponent(source)}`, {
    method: 'DELETE',
  })
}

/** PUT /api/registrations/forms/{formId}/source-group */
export function setSourceGroup(formId: number, data: { source: string; group: string }): Promise<RegistrationForm> {
  if (!assertFormWritable(formId, '修改来源组别')) return Promise.reject(new Error('表单已冻结'))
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
  if (!assertFormWritable(formId, '导入报名')) return Promise.reject(new Error('表单已冻结'))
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
