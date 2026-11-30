import { request } from './http'
import { toast } from 'vue-sonner'

import type { FieldDef } from '@/types/templates'
import type { BulkImportResult, RegistrationForm, RegistrationRecord } from '@/types/registration'

import { forgetForm, isFormFrozen, markFormFrozen } from './formFreezeStore'

// ── 冻结守卫 ──────────────────────────────────────────────

export { clearFrozenForms, forgetForm, isFormFrozen, markFormFrozen } from './formFreezeStore'

/**
 * 已被归档比赛锁定的报名表：只能读 / 导出，任何写操作后端都会 400。
 *
 * <p>为什么守卫放在 api 层而不是各个组件：写入口散落在 7 个组件里
 * （RegistrationView / RegistrationTable / EditFieldsDialog / AddRecordDialog /
 * SourceDetailView / SourcesTab / ImportDialog），逐个组件加判断容易漏，
 * 而且将来新增调用点同样会漏。api 层是唯一必经之路。
 *
 * <p>这是**体验优化**，不是安全边界 —— 后端 RegistrationFormGuard 才是真正
 * 的拦截点。这里只是让用户点了按钮就得到明确提示，而不是发一个必然失败的
 * 请求再在别处弹一个不知所谓的 400。
 *
 * <p>冻结状态本身的存取在 formFreezeStore（登出时要能独立清理，见那里的说明）。
 */

/**
 * 哨兵错误的 name。**判别一律用它，不用 instanceof**（见 lib/frozenError.ts）。
 *
 * <p>必须是字符串字面量常量：HMR 重新求值模块时 class 身份会变，但字符串值不变。
 */
export const FROZEN_ERROR_NAME = 'FrozenFormError'

/**
 * 写操作被冻结表拦截时 reject 的哨兵错误。
 *
 * <p>守卫已经弹过 toast 了，所以调用方的 catch **必须**识别它并跳过自己的
 * toast.error —— 否则同一个操作弹两次，第二次还是一句裸的内部文案。
 *
 * <p>反过来，非哨兵错误（真正的网络错误 / 后端 400）继续走调用方的 catch，
 * 正常展示后端返回的 detail 文本。
 *
 * <p>构造函数里显式写 `this.name = FROZEN_ERROR_NAME`：Error 的 name 默认来自
 * 静态原型属性，压缩/转译/子类化都可能改变它的可见值，写死实例字段最稳。
 */
export class FrozenFormError extends Error {
  constructor(action: string) {
    super(`表单已冻结，无法${action}`)
    this.name = FROZEN_ERROR_NAME
  }
}

/** 冻结拦截统一的 reject 出口：所有写函数共用，保证 error 一定是哨兵类型 */
function rejectFrozen(action: string): Promise<never> {
  return Promise.reject(new FrozenFormError(action))
}

/**
 * 写操作前的冻结检查。冻结则弹一次 toast 并返回 false，调用方应直接 return。
 * @returns true = 可以继续发请求
 */
export function assertFormWritable(formId: number, action: string): boolean {
  if (!isFormFrozen(formId)) return true
  toast.error(`该报名表已被归档比赛冻结，无法${action}。如需修改请复制该表新建一张`)
  return false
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
  if (!assertFormWritable(formId, '修改表结构')) return rejectFrozen('修改表结构')
  return request<RegistrationForm>(`/api/registrations/forms/${formId}`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/forms/{formId} */
export function deleteForm(formId: number): Promise<void> {
  if (!assertFormWritable(formId, '删除报名表')) return rejectFrozen('删除报名表')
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
  if (!assertFormWritable(formId, '添加报名')) return rejectFrozen('添加报名')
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
  if (!assertFormWritable(formId, '修改报名')) return rejectFrozen('修改报名')
  return request<RegistrationRecord>(`/api/registrations/forms/${formId}/records/${recordId}`, {
    method: 'PATCH',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/registrations/forms/{formId}/records（批量，body: { ids }） */
export function deleteRecords(formId: number, ids: number[]): Promise<void> {
  if (!assertFormWritable(formId, '删除报名')) return rejectFrozen('删除报名')
  return request<void>(`/api/registrations/forms/${formId}/records`, {
    method: 'DELETE',
    body: JSON.stringify({ ids }),
  })
}

// ── 来源 ──────────────────────────────────────────────────

/** DELETE /api/registrations/forms/{formId}/source/{source} */
export function deleteBySource(formId: number, source: string): Promise<RegistrationForm> {
  if (!assertFormWritable(formId, '删除来源数据')) return rejectFrozen('删除来源数据')
  return request<RegistrationForm>(`/api/registrations/forms/${formId}/source/${encodeURIComponent(source)}`, {
    method: 'DELETE',
  })
}

/** PUT /api/registrations/forms/{formId}/source-group */
export function setSourceGroup(formId: number, data: { source: string; group: string }): Promise<RegistrationForm> {
  if (!assertFormWritable(formId, '修改来源组别')) return rejectFrozen('修改来源组别')
  return request<RegistrationForm>(`/api/registrations/forms/${formId}/source-group`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

/** PUT /api/registrations/forms/{formId}/group-starred */
export function setGroupStarred(formId: number, data: { group: string; starred: boolean }): Promise<RegistrationForm> {
  if (!assertFormWritable(formId, '修改组别打星设置')) return rejectFrozen('修改组别打星设置')
  return request<RegistrationForm>(`/api/registrations/forms/${formId}/group-starred`, {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

// ── 导入 / 导出 ───────────────────────────────────────────

/** POST /api/registrations/forms/{formId}/import（显式追加或替换来源） */
export function importRecords(
  formId: number,
  data: { source: string; records: Record<string, unknown>[]; mode?: 'append' | 'replace' },
): Promise<BulkImportResult> {
  if (!assertFormWritable(formId, '导入报名')) return rejectFrozen('导入报名')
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
