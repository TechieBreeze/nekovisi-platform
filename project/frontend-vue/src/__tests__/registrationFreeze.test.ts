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
import { flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const toastError = vi.fn()
vi.mock('vue-sonner', () => ({
  toast: { success: vi.fn(), error: (...a: unknown[]) => toastError(...a), warning: vi.fn(), info: vi.fn() },
}))

// 拦截 request，断言"没有发请求"比断言 toast 文案更可靠
const requestMock = vi.fn()
// ApiError 必须原样透出：非冻结错误（后端 400）的上报路径要靠它走通
vi.mock('@/api/http', () => ({
  request: (...a: unknown[]) => requestMock(...a),
  ApiError: class ApiError extends Error {
    status: number
    detail?: string
    constructor(status: number, detail?: string) {
      super(detail || `请求失败（HTTP ${status}）`)
      this.name = 'ApiError'
      this.status = status
      this.detail = detail
    }
  },
  setUnauthorizedHandler: vi.fn(),
}))

import { ApiError } from '@/api/http'
import {
  assertFormWritable,
  clearFrozenForms,
  createRecord,
  deleteBySource,
  deleteForm,
  deleteRecords,
  forgetForm,
  FROZEN_ERROR_NAME,
  FrozenFormError,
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
import { isFrozenFormError, toastErrorUnlessFrozen } from '@/lib/frozenError'
import type { RegistrationForm } from '@/types/registration'
import type { FieldDef } from '@/types/templates'

const FIELD: FieldDef = { key: 'name', label: '姓名', type: 'text', required: true }

function makeForm(id: number, frozen: boolean): RegistrationForm {
  return {
    id,
    name: `表${id}`,
    fields: [FIELD],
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
  setActivePinia(createPinia())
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
    await expect(fn()).rejects.toThrow('表单已冻结，无法')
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
  it('readonly 时展示态无 role/tabindex、有冻结 title、光标 not-allowed', () => {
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

  it('非 readonly 时是 role=button / tabindex=0 / 可 hover（回归保护）', () => {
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

describe('EditableCell 点击进入编辑态（本次改动的核心保护）', () => {
  // 元素选择的坑：w.trigger('click') 打在组件根节点上，而根节点是注释
  // <!-- 展示态 -->，事件挂上去什么都不触发 → 假阴性。必须 find('div') 打到真正的元素。
  // 下面两条正是用来防止「readonly 保护被删掉但测试仍然全绿」这种情况。

  it('readonly=true：点击进不了编辑态（不渲染输入框）', async () => {
    const w = mount(EditableCell, {
      props: { modelValue: '选手A', field: FIELD, readonly: true },
    })
    await w.find('div').trigger('click')
    await flushPromises()
    expect(w.findAll('input').length).toBe(0)
    expect(w.find('input[data-cell-input]').exists()).toBe(false)
    // 值仍然只读展示，没有回退到编辑态
    expect(w.text()).toContain('选手A')
  })

  it('readonly=false：点击能进编辑态（渲染输入框）', async () => {
    const w = mount(EditableCell, {
      props: { modelValue: '选手A', field: FIELD, readonly: false },
    })
    expect(w.findAll('input').length).toBe(0)
    await w.find('div').trigger('click')
    await flushPromises()
    expect(w.findAll('input').length).toBe(1)
    expect(w.find('input[data-cell-input]').exists()).toBe(true)
    // 编辑态承载原值
    expect((w.find('input[data-cell-input]').element as HTMLInputElement).value).toBe('选手A')
  })

  it('readonly 从 true 变 false 后点击仍能进编辑态（prop 响应式，不是初始化快照）', async () => {
    const w = mount(EditableCell, {
      props: { modelValue: '选手A', field: FIELD, readonly: true },
    })
    await w.find('div').trigger('click')
    expect(w.findAll('input').length).toBe(0)
    await w.setProps({ readonly: false })
    await w.find('div').trigger('click')
    await flushPromises()
    expect(w.findAll('input').length).toBe(1)
  })
})

describe('冻结拦截的 toast 只有一条（不是两次）', () => {
  // 回归点：守卫 reject 的是内部串「表单已冻结」，冒泡到组件 catch 后会再弹一次 toast，
  // 用户看到两条提示、第二条是裸英文，比只显示后端文案更糟。
  it('守卫 + 组件 catch 串联后 toast.error 只调用一次', async () => {
    markFormFrozen(makeForm(1, true))
    // 模拟组件 catch 的处理方式（RegistrationTable / SourceDetailView 等全部用这个 helper）
    try {
      await createRecord(1, { data: { name: 'A' } })
      expect.unreachable('冻结表必须 reject')
    } catch (err) {
      expect(err).toBeInstanceOf(FrozenFormError)
      toastErrorUnlessFrozen(err, '添加失败，请重试')
    }
    expect(toastError).toHaveBeenCalledTimes(1)
    expect(String(toastError.mock.calls[0][0])).toContain('冻结')
  })

  it('非冻结错误仍然照常上报（后端 400 的 detail 不能被吞掉）', () => {
    const backendErr = new ApiError(400, '字段 name 不能为空')
    toastErrorUnlessFrozen(backendErr, '添加失败，请重试')
    expect(toastError).toHaveBeenCalledTimes(1)
    expect(String(toastError.mock.calls[0][0])).toBe('字段 name 不能为空')
  })

  it('所有写入口拦截时 reject 的都是 FrozenFormError 实例', async () => {
    markFormFrozen(makeForm(1, true))
    const WRITES: [string, () => Promise<unknown>][] = [
      ['updateForm', () => updateForm(1, { name: 'x' })],
      ['deleteForm', () => deleteForm(1)],
      ['createRecord', () => createRecord(1, { data: {} })],
      ['updateRecord', () => updateRecord(1, 10, { data: {} })],
      ['deleteRecords', () => deleteRecords(1, [10])],
      ['deleteBySource', () => deleteBySource(1, 's')],
      ['setSourceGroup', () => setSourceGroup(1, { source: 's', group: 'g' })],
      ['importRecords', () => importRecords(1, { source: 's', records: [] })],
    ]
    for (const [label, fn] of WRITES) {
      await expect(fn(), label).rejects.toBeInstanceOf(FrozenFormError)
    }
    // 8 个入口只弹一次提示，不随调用次数累加
    expect(toastError).toHaveBeenCalledTimes(8)
  })
})

/**
 * 冻结哨兵的判别机制：按 name 而非 instanceof。
 *
 * <p>背景：HMR 热更新 api/registration.ts 时该模块被重新求值，产出**新的** class
 * 对象。lib/frozenError.ts 若没同步重载，它引用的仍是旧 class → instanceof
 * 静默返回 false → 双 toast 回来且没有任何报错。
 *
 * <p>复现方式（与探针 A1/A2 同一手法）：手工造一个「结构完全相同、原型不同」
 * 的 error —— 它 `instanceof Error` 为真但 `instanceof FrozenFormError` 为假。
 * 新判别必须仍然认出它。
 */
describe('冻结哨兵按 name 判别（instanceof 在 HMR 下会失效）', () => {
  /**
   * 造一个「来自重新求值过的模块」的等价 FrozenFormError：
   * - 继承 Error（所以 instanceof Error 为真）
   * - name 与 message 都与真哨兵一致
   * - 但原型链上**没有** FrozenFormError.prototype
   */
  function reevaluatedModuleError(action = '添加报名'): Error {
    class ReloadedFrozenFormError extends Error {
      constructor(a: string) {
        super(`表单已冻结，无法${a}`)
        this.name = FROZEN_ERROR_NAME
      }
    }
    return new ReloadedFrozenFormError(action)
  }

  it('前置：原型不同的等价 error 确实通不过 instanceof（否则下面的断言是恒真）', () => {
    const err = reevaluatedModuleError()
    expect(err).toBeInstanceOf(Error)
    // 这就是原来那条 bug 的形态：instanceof 判别在这里静默失效
    expect(err).not.toBeInstanceOf(FrozenFormError)
    // 而 name 匹配 —— 所以 name 才是跨模块求值稳定的身份
    expect(err.name).toBe(FROZEN_ERROR_NAME)
  })

  it('isFrozenFormError 认得原型不同但 name 相同的 error', () => {
    expect(isFrozenFormError(reevaluatedModuleError())).toBe(true)
  })

  it('toastErrorUnlessFrozen 对原型不同的冻结 error 不补第二条 toast', () => {
    // 模拟组件 catch 收到一个「来自重新求值过的模块」的守卫 reject。
    // 守卫在 reject 前已经弹过一次 toast；catch 这条路径不能再弹。
    toastError.mockReset()
    try {
      throw reevaluatedModuleError()
    } catch (err) {
      toastErrorUnlessFrozen(err, '添加失败，请重试')
    }
    expect(toastError).not.toHaveBeenCalled()
  })

  it('对照组：同样形态但 name 不匹配的 error 仍会补 toast（证明上面不是恒真吞异常）', () => {
    toastError.mockReset()
    const other = new Error('别的错误')
    toastErrorUnlessFrozen(other, '添加失败，请重试')
    expect(toastError).toHaveBeenCalledTimes(1)
    expect(String(toastError.mock.calls[0][0])).toBe('别的错误')
  })

  it('真哨兵仍然被认得（回归：换判别方式不能把真的也放过）', () => {
    // 判别函数认它
    expect(isFrozenFormError(new FrozenFormError('添加报名'))).toBe(true)
    // 真哨兵本身仍然是 FrozenFormError 实例（name 判别没有污染构造）
    expect(new FrozenFormError('添加报名')).toBeInstanceOf(FrozenFormError)
    expect(new FrozenFormError('添加报名').name).toBe(FROZEN_ERROR_NAME)
    // 真哨兵走 catch 不补 toast
    toastError.mockReset()
    toastErrorUnlessFrozen(new FrozenFormError('添加报名'), '添加失败，请重试')
    expect(toastError).not.toHaveBeenCalled()
  })

  it('守卫 reject 的 error 全部满足 name 判别', async () => {
    markFormFrozen(makeForm(1, true))
    const WRITES: [string, () => Promise<unknown>][] = [
      ['updateForm', () => updateForm(1, { name: 'x' })],
      ['createRecord', () => createRecord(1, { data: {} })],
      ['importRecords', () => importRecords(1, { source: 's', records: [] })],
    ]
    for (const [label, fn] of WRITES) {
      try {
        await fn()
        expect.unreachable(`${label} 必须 reject`)
      } catch (err) {
        expect(isFrozenFormError(err), `${label} 的 reject 应被 name 判别认出`).toBe(true)
      }
    }
  })

  it('非冻结错误不被误判（ApiError / 原生 Error / 普通对象 / null 都照常上报）', () => {
    expect(isFrozenFormError(new ApiError(400, '字段 name 不能为空'))).toBe(false)
    expect(isFrozenFormError(new Error('网络错误'))).toBe(false)
    expect(isFrozenFormError({ name: 'SomethingElse' })).toBe(false)
    expect(isFrozenFormError(null)).toBe(false)
    expect(isFrozenFormError(undefined)).toBe(false)
    expect(isFrozenFormError('字符串错误')).toBe(false)
  })

  it('ApiError 仍然照常上报 detail（防判别过宽把真错误也吞掉）', () => {
    const backendErr = new ApiError(400, '字段 name 不能为空')
    toastErrorUnlessFrozen(backendErr, '添加失败，请重试')
    expect(toastError).toHaveBeenCalledTimes(1)
    expect(String(toastError.mock.calls[0][0])).toBe('字段 name 不能为空')
  })
})

describe('登出清理冻结缓存（防止跨会话残留）', () => {
  it('clearFrozenForms 清空全部缓存', () => {
    markFormFrozen(makeForm(21, true))
    markFormFrozen(makeForm(22, false))
    expect(isFormFrozen(21)).toBe(true)
    clearFrozenForms()
    expect(isFormFrozen(21)).toBe(false)
    expect(isFormFrozen(22)).toBe(false)
  })

  it('auth.clearSession() 会清掉冻结缓存', async () => {
    // 登出后不整页刷新，换账号登入时冻结状态会跨会话残留
    const { useAuthStore } = await import('@/stores/auth')
    const auth = useAuthStore()
    markFormFrozen(makeForm(21, true))
    expect(isFormFrozen(21)).toBe(true)
    auth.clearSession()
    expect(isFormFrozen(21)).toBe(false)
  })
})
