/**
 * ExportConfigPanel：导出列配置的空数组下限 + 保存失败不静默。
 *
 * <p>背景（F-4）：后端 `ExportFieldsUpdateRequest.fields` 带 `@NotEmpty`，
 * PUT `{"fields": []}` 会被 400 拒。面板原来两处都敞着：
 *   1. `removeField` 没有下限，用户可以把所有列删光
 *   2. 防抖 watcher 的 `.catch(() => {})` 把失败静默吞掉，用户什么都看不到
 * 而且面板上「请至少添加一个字段」的空状态说明这个状态本不该可达。
 *
 * <p>修法两条都做：最后一个字段不能删（与那段文案一致）+ 保存失败给 toast。
 *
 * <p>防抖 400ms 用真实定时器推进（vi.useFakeTimers + advanceTimersByTime），
 * 不用固定 sleep —— sleep 版会偶发（CI 负载高时 400ms 还没到）。
 */
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const toastError = vi.fn()
vi.mock('vue-sonner', () => ({
  toast: {
    success: vi.fn(),
    error: (...a: unknown[]) => toastError(...a),
    warning: vi.fn(),
    info: vi.fn(),
  },
}))

import ExportConfigPanel from '@/components/contests/ExportConfigPanel.vue'

interface PutCall {
  body: { fields: string[] }
}

const puts: PutCall[] = []
/** 设为 false 时 PUT 一律 400（模拟后端 @NotEmpty 拒绝空数组 / 其他失败） */
let putShouldFail = false

beforeEach(() => {
  puts.length = 0
  putShouldFail = false
  toastError.mockReset()
  vi.stubGlobal(
    'fetch',
    vi.fn(async (_input: RequestInfo | URL, init?: RequestInit) => {
      const method = (init?.method ?? 'GET').toUpperCase()
      if (method === 'PUT') {
        puts.push({ body: JSON.parse(String(init!.body)) })
        if (putShouldFail) {
          return new Response(JSON.stringify({ detail: 'fields 不能为空数组' }), {
            status: 400,
            headers: { 'Content-Type': 'application/json' },
          })
        }
      }
      return new Response(JSON.stringify({ ok: true }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    }),
  )
  vi.useFakeTimers()
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
  document.body.innerHTML = ''
})

const FORM_FIELDS = [
  { key: 'name', label: '姓名' },
  { key: 'school', label: '学校' },
]
const ROOMS = [{ id: 1, name: '机房A', hasAssignments: true }]

function mountPanel(savedFields: string[] = ['姓名', '学校']) {
  return mount(ExportConfigPanel, {
    props: {
      formFields: FORM_FIELDS,
      savedFields,
      contestId: 7,
      rooms: ROOMS,
      isExporting: false,
    },
  })
}

/** 推进防抖定时器并等 fetch 落地 */
async function flushSave() {
  await vi.advanceTimersByTimeAsync(500)
  await flushPromises()
}

/** 找到某列的 × 移除按钮（aria-label 是「移除 <列名>」，用 startsWith 匹配） */
function removeButton(w: ReturnType<typeof mount>, label: string) {
  return w
    .findAll('button[aria-label]')
    .find((b) => b.attributes('aria-label') === `移除 ${label}`)
}

/**
 * 「已选字段」列表里的列名。
 *
 * <p>不能断 `w.text()` 不含某列 —— 删掉后该列会移到左侧「可添加」列表，
 * 整页文本里照样出现。要断的是**移除按钮还在不在**：有 × 才能删，也还在列表里。
 */
function selectedLabels(w: ReturnType<typeof mount>): string[] {
  return w
    .findAll('button[aria-label]')
    .map((b) => b.attributes('aria-label') ?? '')
    .filter((a) => a.startsWith('移除 '))
    .map((a) => a.replace('移除 ', ''))
}

describe('ExportConfigPanel：最后一个导出列不能删（后端 @NotEmpty）', () => {
  it('两列时删一列可以（对照组：不是把功能整个禁死）', async () => {
    const w = mountPanel(['姓名', '学校'])
    const btn = removeButton(w, '学校')
    expect(btn).toBeTruthy()
    expect(btn!.attributes('disabled')).toBeUndefined()
    await btn!.trigger('click')
    await flushPromises()
    expect(selectedLabels(w)).toEqual(['姓名'])
    w.unmount()
  })

  it('只剩一列时移除按钮 disabled（不发请求、不改状态）', async () => {
    const w = mountPanel(['姓名'])
    const btn = removeButton(w, '姓名')
    expect(btn).toBeTruthy()
    expect(btn!.attributes('disabled')).toBeDefined()
    expect(btn!.attributes('title')).toContain('至少保留一个')
    await btn!.trigger('click')
    await flushPromises()
    // 状态没变，列还在
    expect(selectedLabels(w)).toEqual(['姓名'])
    expect(toastError).not.toHaveBeenCalled()
    w.unmount()
  })

  /**
   * 绕过按钮 disabled 直接调 removeField。
   *
   * <p>为什么必须这么测：模板上的 `:disabled="activeFields.length <= 1"` 只是
   * **表现层**护栏，浏览器的 disabled 按钮根本不派发 click —— 所以点按钮永远走不到
   * removeField 里的判断。只测按钮的话，把 removeField 的守卫整段删掉测试仍然全绿
   * （实测变异存活）。这条直接打真正的防线。
   */
  it('绕过 disabled 直接调 removeField：最后一列删不掉（真防线，变异可杀）', async () => {
    const w = mountPanel(['姓名'])
    // 表现层：按钮确实是 disabled
    expect(removeButton(w, '姓名')!.attributes('disabled')).toBeDefined()
    // 行为层：程序化调用同样删不掉
    ;(w.vm as unknown as { removeField: (l: string) => void }).removeField('姓名')
    await nextTick()
    expect(selectedLabels(w)).toEqual(['姓名'])
    expect(toastError).toHaveBeenCalledTimes(1)
    expect(String(toastError.mock.calls[0][0])).toContain('至少保留一个导出列')
    w.unmount()
  })

  it('绕过 disabled 直接调 removeField：还有两列时能删掉一列（对照组，防恒真）', async () => {
    const w = mountPanel(['姓名', '学校'])
    ;(w.vm as unknown as { removeField: (l: string) => void }).removeField('学校')
    await nextTick()
    expect(selectedLabels(w)).toEqual(['姓名'])
    expect(toastError).not.toHaveBeenCalled()
    w.unmount()
  })

  it('绕过 disabled 直接调 removeField：删空后不会发出空数组的 PUT（后端 @NotEmpty 会 400）', async () => {
    const w = mountPanel(['姓名', '学校'])
    const vm = w.vm as unknown as { removeField: (l: string) => void }
    vm.removeField('学校')
    vm.removeField('姓名')
    await flushPromises()
    await flushSave()
    expect(selectedLabels(w)).toEqual(['姓名'])
    // 唯一一次 PUT 是删掉「学校」时的那次，fields 仍非空
    for (const p of puts) {
      expect(Array.isArray(p.body.fields)).toBe(true)
      expect(p.body.fields.length).toBeGreaterThan(0)
    }
    w.unmount()
  })

  it('逐列删到只剩一列后停住：面板不会进入「请至少添加一个字段」的空状态', async () => {
    const w = mountPanel(['姓名', '学校'])
    await removeButton(w, '学校')!.trigger('click')
    await flushPromises()
    // 第二列：disabled + 点了也不动
    const last = removeButton(w, '姓名')
    expect(last!.attributes('disabled')).toBeDefined()
    await last!.trigger('click')
    await flushPromises()
    expect(w.text()).not.toContain('请至少添加一个字段')
    expect(selectedLabels(w)).toEqual(['姓名'])
    w.unmount()
  })

  it('删到一列后不发出空数组的 PUT（后端会 400）', async () => {
    const w = mountPanel(['姓名', '学校'])
    await removeButton(w, '学校')!.trigger('click')
    await removeButton(w, '姓名')!.trigger('click')
    await flushPromises()
    await flushSave()
    // 唯一一次 PUT 是删掉「学校」时的那次，fields 仍非空
    for (const p of puts) {
      expect(Array.isArray(p.body.fields)).toBe(true)
      expect(p.body.fields.length).toBeGreaterThan(0)
    }
    w.unmount()
  })
})

describe('ExportConfigPanel：保存失败不再被静默吞掉', () => {
  it('PUT 失败时弹 toast 并带上后端 detail', async () => {
    putShouldFail = true
    const w = mountPanel(['姓名', '学校'])
    await removeButton(w, '学校')!.trigger('click')
    await flushPromises()
    await flushSave()
    expect(puts.length).toBeGreaterThan(0)
    expect(toastError).toHaveBeenCalledTimes(1)
    const msg = String(toastError.mock.calls[0][0])
    expect(msg).toContain('导出列配置保存失败')
    // 后端 detail 拼进去了，用户知道是被什么拒的
    expect(msg).toContain('fields 不能为空数组')
    w.unmount()
  })

  it('对照组：PUT 成功时没有 toast（防上一条恒真报错）', async () => {
    const w = mountPanel(['姓名', '学校'])
    await removeButton(w, '学校')!.trigger('click')
    await flushPromises()
    await flushSave()
    expect(puts.length).toBeGreaterThan(0)
    expect(toastError).not.toHaveBeenCalled()
    w.unmount()
  })

  it('PUT 失败但不抛未捕获异常（面板仍可继续操作）', async () => {
    putShouldFail = true
    const w = mountPanel(['姓名', '学校'])
    await removeButton(w, '学校')!.trigger('click')
    await flushPromises()
    await flushSave()
    // 面板没崩：删掉的那列回到了「可添加」列表，还能加回来
    expect(selectedLabels(w)).toEqual(['姓名'])
    const addBack = w.findAll('button').find((b) => b.text().trim() === '学校')
    expect(addBack, '被删的列应回到可添加列表').toBeTruthy()
    w.unmount()
  })

  it('正常增删时 PUT 的 body 是 wrapper 契约 { fields: [...] }', async () => {
    const w = mountPanel(['姓名', '学校'])
    await removeButton(w, '学校')!.trigger('click')
    await flushPromises()
    await flushSave()
    expect(puts).toHaveLength(1)
    // 这里同时钉住 F-3 的契约：组件侧发出去的必须是 wrapper，不能是裸数组
    expect(Object.keys(puts[0].body)).toEqual(['fields'])
    expect(puts[0].body.fields).toEqual(['姓名'])
    w.unmount()
  })
})
