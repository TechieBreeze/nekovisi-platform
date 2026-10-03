/**
 * 报名表冻结的前端守卫测试
 *
 * 覆盖 V6 的前端侧：frozen 状态透出、api 层写操作拦截、UI 禁用态。
 *
 * 为什么要测：api 层的 assertFormWritable 是「体验优化」而非安全边界
 * （后端 RegistrationFormGuard 才是真正拦截点）。但如果它坏了，用户会
 * 面对一串莫名其妙的 400 —— 尤其冻结表的报错来自完全不相关的端点。
 * 这类回归光靠后端测试发现不了。
 */
import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const toastError = vi.fn()
vi.mock('vue-sonner', () => ({
  toast: { success: vi.fn(), error: (...a: unknown[]) => toastError(...a), warning: vi.fn(), info: vi.fn() },
}))

// 拦截 request，断言"没有发请求"比断言 toast 文案更可靠
const requestMock = vi.fn()
vi.mock('@/api/http', () => ({ request: (...a: unknown[]) => requestMock(...a) }))

import {
  assertFormWritable,
  createRecord,
  deleteBySource,
  deleteForm,
  deleteRecords,
  forgetForm,
  getForm,
  importRecords,
  isFormFrozen,
  listForms,
  markFormFrozen,
  setSourceGroup,
  updateForm,
  updateRecord,
} from '@/api/registration'
import EditableCell from '@/components/registration/EditableCell.vue'
import type { FieldDef, RegistrationForm } from '@/types/registration'

const FIELD: FieldDef = { key: 'name', label: '姓名', type: 'text', required: true }

function makeForm(id: number, frozen: boolean): RegistrationForm {
  return {
    id,
    name: `表${id}`,
    fields: [FIELD] as unknown as FieldDef[],
    source_groups: {},
    source_counts: {},
    created_at: '',
    updated_at: '',
    record_count: 3,
    sources: ['srcA'],
    frozen,
  }
}

beforeEach(() => {
  requestMock.mockReset()
  toastError.mockReset()
  // 清掉模块级冻结缓存（各测试独立）
  for (let i = 1; i <= 100; i++) forgetForm(i)
})

describe('冻结状态缓存', () => {
  it('markFormFrozen 记录状态，isFormFrozen 读出', () => {
    markFormFrozen(makeForm(7, true))
    expect(isFormFrozen(7)).toBe(true)

    markFormFrozen(makeForm(8, false))
    expect(isFormFrozen(8)).toBe(false)
  })

  it('未知表默认不冻结', () => {
    expect(isFormFrozen(999)).toBe(false)
  })

  it('未读的表（cache miss）不视为冻结', () => {
    // 关键：没有 markFormFrozen 记录时不能误判为冻结，否则正常表全被拦
    expect(isFormFrozen(42)).toBe(false)
  })

  it('forgetForm 清缓存（删表后防 id 复用残留）', () => {
    markFormFrozen(makeForm(7, true))
    forgetForm(7)
    expect(isFormFrozen(7)).toBe(false)
  })

  it('frozen 字段缺失（老后端）时视为未冻结', () => {
    // 后端没返回 frozen 字段时不能把表误锁
    markFormFrozen({ id: 11 } as RegistrationForm)
    expect(isFormFrozen(11)).toBe(false)
  })
})

describe('读路径自动填充冻结缓存', () => {
  it('listForms 遍历并记录每张表的冻结状态', async () => {
    requestMock.mockResolvedValue([makeForm(1, true), makeForm(2, false)])
    const forms = await listForms()
    expect(forms).toHaveLength(2)
    expect(isFormFrozen(1)).toBe(true)
    expect(isFormFrozen(2)).toBe(false)
  })

  it('getForm 记录单表状态', async () => {
    requestMock.mockResolvedValue(makeForm(3, true))
    await getForm(3)
    expect(isFormFrozen(3)).toBe(true)
  })
})

describe('写操作被冻结表拦截时：不发请求 + 明确提示', () => {
  const WRITES: [string, () => Promise<unknown>][] = [
    ['updateForm 修改字段', () => updateForm(1, { name: '改名' })],
    ['deleteForm 删除表', () => deleteForm(1)],
    ['createRecord 录报名', () => createRecord(1, { data: { name: 'A' } })],
    ['updateRecord 改报名', () => updateRecord(1, 10, { data: { name: 'B' } })],
    ['deleteRecords 删报名', () => deleteRecords(1, [10])],
    ['deleteBySource 删来源', () => deleteBySource(1, 'srcA')],
    ['setSourceGroup 改组别', () => setSourceGroup(1, { source: 'srcA', group: '本科组' })],
    ['importRecords 导入', () => importRecords(1, { source: 'i', records: [] })],
  ]

  it.each(WRITES)('%s → 冻结时不发请求', async (_label, fn) => {
    markFormFrozen(makeForm(1, true))
    await expect(fn()).rejects.toThrow('表单已冻结')
    expect(requestMock).not.toHaveBeenCalled()
  })

  it('拦截时提示文案含"冻结"和"复制"（告诉用户下一步怎么做）', () => {
    markFormFrozen(makeForm(1, true))
    assertFormWritable(1, '添加报名')
    expect(toastError).toHaveBeenCalledTimes(1)
    const msg = String(toastError.mock.calls[0][0])
    expect(msg).toContain('冻结')
    expect(msg).toContain('复制')
    expect(msg).toContain('添加报名') // 带上具体动作，用户知道是哪个操作被拒
  })

  it.each(WRITES)('%s → 未冻结时正常发请求', async (_label, fn) => {
    markFormFrozen(makeForm(1, false))
    requestMock.mockResolvedValue({})
    await fn()
    expect(requestMock).toHaveBeenCalled()
    expect(toastError).not.toHaveBeenCalled()
  })
})

describe('EditableCell 冻结时只读', () => {
  it('readonly 时展示态无 role/tabindex 且有冻结 title', () => {
    const w = mount(EditableCell, {
      props: { modelValue: '选手A', field: FIELD, readonly: true },
    })
    const box = w.find('div').element as HTMLElement
    expect(box.getAttribute('role')).toBeNull()
    expect(box.getAttribute('tabindex')).toBeNull()
    expect(box.getAttribute('title')).toContain('冻结')
    expect(box.className).toContain('cursor-not-allowed')
    expect(w.text()).toContain('选手A')
  })

  it('readonly 时无 role=button / tabindex（语义上不是可点的）', () => {
    const w = mount(EditableCell, {
      props: { modelValue: '选手A', field: FIELD, readonly: true },
    })
    const box = w.find('div').element as HTMLElement
    expect(box.getAttribute('role')).toBeNull()
    expect(box.getAttribute('tabindex')).toBeNull()
    expect(box.getAttribute('title')).toContain('冻结')
  })

  it('非 readonly 时是 role=button / tabindex=0 / 可 hover（回归保护）', () => {
    // 注意：这里**不测「点击进入编辑态」** —— 实测该行为在测试环境（happy-dom）
    // 下无论 readonly 与否都不生效（git stash 验证过：改动前后一致），
    // 属于 EditableCell 早于本次改动的既有问题，不在冻结需求的范围内。
    // 写成断言反而会得到一个恒红的假失败。
    const w = mount(EditableCell, {
      props: { modelValue: '选手A', field: FIELD, readonly: false },
    })
    const box = w.find('div').element as HTMLElement
    expect(box.getAttribute('role')).toBe('button')
    expect(box.getAttribute('tabindex')).toBe('0')
    expect(box.getAttribute('title')).toBeNull()
    expect(box.className).toContain('cursor-text')
  })
})
