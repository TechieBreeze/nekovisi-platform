/**
 * 冻结表单页的 UI 禁用态（组件级）。
 *
 * 单独成文件而不是并进 registrationFreeze.test.ts：那边把 `@/api/http` 整个
 * mock 掉了（只测 api 层），挂组件时 data 加载路径要走真实的 fetch 形状，
 * 两套 mock 会互相干扰。
 *
 * 为什么必须测组件而不只测 EditableCell：
 * EditableCell 的 readonly 保护只在**父组件传对了 prop** 时才生效。
 * 只测 EditableCell 的话，把 SourceDetailView 里 `:readonly="frozen"` 删掉，
 * 整份测试仍然全绿 —— 组件级的传参接缝完全没网。
 */
import { flushPromises, mount } from '@vue/test-utils'
import { createMemoryHistory, createRouter } from 'vue-router'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const toastError = vi.fn()
vi.mock('vue-sonner', () => ({
  toast: { success: vi.fn(), error: (...a: unknown[]) => toastError(...a), warning: vi.fn(), info: vi.fn() },
}))

import AddRecordDialog from '@/components/registration/AddRecordDialog.vue'
import EditFieldsDialog from '@/components/registration/EditFieldsDialog.vue'
import ImportDialog from '@/components/registration/ImportDialog.vue'
import { markFormFrozen } from '@/api/registration'
import RegistrationTable from '@/components/registration/RegistrationTable.vue'
import SourceDetailView from '@/components/registration/SourceDetailView.vue'
import SourcesTab from '@/components/registration/SourcesTab.vue'
import RegistrationView from '@/views/RegistrationView.vue'
import type { RegistrationForm, RegistrationRecord } from '@/types/registration'
import type { FieldDef } from '@/types/templates'

const FIELDS: FieldDef[] = [
  { key: 'name', label: '姓名', type: 'text', required: true },
  { key: 'grade', label: '年级', type: 'select', required: false, options: ['高一', '高二'] },
]

const RECORDS: RegistrationRecord[] = [
  { id: 5, form_id: 1, source: 'manual', data: { name: '张三', grade: '高一' }, created_at: '', updated_at: '' },
  { id: 6, form_id: 1, source: 'manual', data: { name: '李四', grade: '高二' }, created_at: '', updated_at: '' },
]

function makeForm(frozen: boolean): RegistrationForm {
  return {
    id: 1,
    name: '冻结报名表',
    fields: FIELDS,
    source_groups: { manual: '正式组' },
    source_counts: { manual: 2 },
    created_at: '2026-10-01T10:00:00',
    updated_at: '2026-10-01T10:00:00',
    record_count: 2,
    sources: ['manual'],
    frozen,
  }
}

/** 按 method + 路径前缀匹配 fixture；写操作记下来用于断言「没发出去」 */
const calls: Array<{ method: string; path: string }> = []

function stubFetch() {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const path = String(input).replace(/^https?:\/\/[^/]+/, '')
      const method = (init?.method ?? 'GET').toUpperCase()
      calls.push({ method, path })
      const json = (body: unknown) =>
        new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } })
      if (path.endsWith('/records/by-source/manual')) return json(RECORDS)
      if (path.endsWith('/records')) return json(RECORDS)
      if (path === '/api/registrations/forms/1') return json(makeFormForFixture())
      if (path === '/api/registrations/forms') return json([makeFormForFixture()])
      return json({ ok: true })
    }),
  )
}

// 由调用方在 stub 之前设置，fixture 工厂需要读 frozen 值
let fixtureFrozen = false
function makeFormForFixture(): RegistrationForm {
  return { ...makeForm(fixtureFrozen), id: 1 }
}

/** 按可见文案找按钮 */
function buttonByText(w: ReturnType<typeof mount>, text: string) {
  return w.findAll('button').find((b) => b.text().includes(text))
}

/** 打开中的弹窗（reka 把已关闭的也留在 DOM，必须按 data-state=open 过滤） */
function openDedupeDialog() {
  return [...document.querySelectorAll('[role="dialog"][data-state="open"]')].find((d) =>
    (d.textContent ?? '').includes('数据去重'),
  )
}

/**
 * 打开中且含指定标题的弹窗。
 *
 * <p>只对**没 stub teleport** 的挂载有效：那样 reka 的 DialogPortal 真的把内容
 * 挂到 document.body，wrapper.find() 抓不到。（本文件其余用例带 teleport stub，
 * 弹窗不会渲染，那条路径由 openDialogWithTextInWrapper 覆盖。）
 *
 * <p>必须按 data-state=open 过滤 —— reka 把已关闭的对话框也留在 DOM 里。
 */
function openDialogWithText(text: string): HTMLElement | undefined {
  return [...document.body.querySelectorAll('[role="dialog"][data-state="open"]')].find((d) =>
    (d.textContent ?? '').includes(text),
  )
}

beforeEach(() => {
  calls.length = 0
  toastError.mockReset()
  stubFetch()
})

describe('SourceDetailView 冻结时整页只读', () => {
  async function mountSource(frozen: boolean) {
    const w = mount(SourceDetailView, {
      props: { form: makeForm(frozen), formId: 1, source: 'manual' },
      global: { stubs: { teleport: true } },
    })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()
    return w
  }

  it('单元格只读：点击进不了编辑态，且没有 role=button', async () => {
    const w = await mountSource(true)
    // 两个字段 × 两条记录 = 4 个可点击区域，全部都点一遍
    const cells = w.findAll('div[title="该报名表已被归档比赛冻结"]')
    expect(cells.length).toBe(4)
    for (const cell of cells) {
      expect(cell.attributes('role')).toBeUndefined()
      await cell.trigger('click')
    }
    await flushPromises()
    expect(w.findAll('input[data-cell-input]').length).toBe(0)
    expect(calls.filter((c) => c.method !== 'GET')).toHaveLength(0)
  })

  it('未冻结时对照组：点击能进编辑态（证明上面的 0 不是环境问题）', async () => {
    const w = await mountSource(false)
    const cell = w.findAll('div[role="button"]').find((c) => c.text() === '张三')
    expect(cell).toBeTruthy()
    await cell!.trigger('click')
    await flushPromises()
    expect(w.findAll('input[data-cell-input]').length).toBe(1)
  })

  it('添加按钮 disabled', async () => {
    const w = await mountSource(true)
    const add = buttonByText(w, '添加')
    expect(add).toBeTruthy()
    expect(add!.attributes('disabled')).toBeDefined()
    expect(add!.attributes('title')).toContain('冻结')
    await add!.trigger('click')
    await flushPromises()
    // 点不动 → 不该出现行内新增输入行
    expect(w.text()).not.toContain('确认添加')
    expect(calls.filter((c) => c.method !== 'GET')).toHaveLength(0)
  })

  it('批量删除按钮 disabled（先选中记录让它出现）', async () => {
    const w = await mountSource(true)
    await w.findAll('input[type="checkbox"], button[role="checkbox"]')[1]?.trigger('click')
    await flushPromises()
    const del = buttonByText(w, '删除 (')
    expect(del).toBeTruthy()
    expect(del!.attributes('disabled')).toBeDefined()
    expect(del!.attributes('title')).toContain('冻结')
    await del!.trigger('click')
    await flushPromises()
    expect(calls.filter((c) => c.method === 'DELETE')).toHaveLength(0)
  })

  it('导出按钮仍可点（冻结表允许导出，不该一起禁掉）', async () => {
    const w = await mountSource(true)
    const exp = buttonByText(w, '导出')
    expect(exp).toBeTruthy()
    expect(exp!.attributes('disabled')).toBeUndefined()
  })
})

describe('RegistrationTable 冻结时工具栏禁用', () => {
  async function mountTable(frozen: boolean) {
    const w = mount(RegistrationTable, { props: { form: makeForm(frozen) } })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()
    return w
  }

  it('去重按钮 disabled（打开弹窗会让用户在确认时才发现被拒）', async () => {
    const w = await mountTable(true)
    const dedupe = buttonByText(w, '去重')
    expect(dedupe).toBeTruthy()
    expect(dedupe!.attributes('disabled')).toBeDefined()
    expect(dedupe!.attributes('title')).toContain('冻结')
    await dedupe!.trigger('click')
    await flushPromises()
    // 弹窗没打开。注意：reka 会把已关闭对话框保留在 DOM 里，所以必须按
    // data-state=open 过滤，直接查 textContent 会恒真命中。
    expect(openDedupeDialog()).toBeUndefined()
  })

  it('未冻结时去重按钮可点且弹窗能打开（对照组，保证上面那条不是恒真）', async () => {
    const w = await mountTable(false)
    const dedupe = buttonByText(w, '去重')
    expect(dedupe!.attributes('disabled')).toBeUndefined()
    await dedupe!.trigger('click')
    await flushPromises()
    expect(openDedupeDialog()).toBeTruthy()
  })

  it('去重按钮存在性依赖字段数，不能用「找不到按钮」冒充 disabled 断言', async () => {
    const w = await mountTable(true)
    // 明确锁定检索方式：找的是这个 toolbar 里带「去重」文案的按钮
    expect(w.findAll('button').filter((b) => b.text().includes('去重'))).toHaveLength(1)
  })
})

describe('RegistrationView 详情页冻结态：横幅 + 按钮禁用 + title', () => {
  // RegistrationView 依赖 useRoute/useRouter，必须挂真 router
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/registration', component: RegistrationView },
      { path: '/registration/:formId', component: RegistrationView },
    ],
  })

  async function mountView(frozen: boolean) {
    fixtureFrozen = frozen
    await router.push(frozen ? '/registration/1' : '/registration')
    await router.isReady()
    const w = mount(RegistrationView, { global: { plugins: [router], stubs: { teleport: true } } })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    return w
  }

  it('冻结横幅出现（role=alert，说明为什么不能改）', async () => {
    const w = await mountView(true)
    const alert = w.find('[role="alert"]')
    expect(alert.exists()).toBe(true)
    expect(alert.text()).toContain('已被归档比赛冻结')
  })

  it('未冻结时不显示横幅（对照组）', async () => {
    const w = await mountView(false)
    expect(w.find('[role="alert"]').exists()).toBe(false)
  })

  it('详情页三个编辑入口 disabled 且都有冻结 title', async () => {
    const w = await mountView(true)
    for (const label of ['编辑字段', '导入', '添加选手']) {
      const btn = buttonByText(w, label)
      expect(btn, `按钮「${label}」应存在`).toBeTruthy()
      expect(btn!.attributes('disabled'), `${label} 应 disabled`).toBeDefined()
      // disabled 的按钮收不到 hover，键盘/读屏用户全靠 title 才知道原因
      expect(btn!.attributes('title'), `${label} 应有 title`).toContain('冻结')
    }
  })

  it('列表卡片删除按钮 disabled 且有 title（列表页）', async () => {
    fixtureFrozen = true
    await router.push('/registration')
    await router.isReady()
    const w = mount(RegistrationView, { global: { plugins: [router], stubs: { teleport: true } } })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    const del = w.find('[aria-label="删除报名表"]')
    expect(del.exists()).toBe(true)
    expect(del.attributes('disabled')).toBeDefined()
    expect(del.attributes('title')).toContain('冻结')
  })

  it('未冻结时列表卡片删除按钮可点（对照组，保证上面那条不是恒真）', async () => {
    fixtureFrozen = false
    await router.push('/registration')
    await router.isReady()
    const w = mount(RegistrationView, { global: { plugins: [router], stubs: { teleport: true } } })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    const del = w.find('[aria-label="删除报名表"]')
    expect(del.exists()).toBe(true)
    expect(del.attributes('disabled')).toBeUndefined()
    expect(del.attributes('title')).toBeUndefined()
  })
})

describe('SourcesTab 把 form 传给明细视图（冻结态能一路传下去）', () => {
  it('冻结表点进明细后单元格仍是只读', async () => {
    const w = mount(SourcesTab, { props: { form: makeForm(true), formId: 1 } })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    const row = w.findAll('tr').find((tr) => tr.text().includes('manual'))
    expect(row).toBeTruthy()
    await row!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()
    expect(w.findAll('div[title="该报名表已被归档比赛冻结"]').length).toBe(4)
  })

  it('组别单元格点击不进编辑态', async () => {
    const w = mount(SourcesTab, { props: { form: makeForm(true), formId: 1 } })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    const groupSpan = w.findAll('span').find((s) => s.text() === '正式组')
    expect(groupSpan).toBeTruthy()
    await groupSpan!.trigger('click')
    await flushPromises()
    expect(w.findAll('input').length).toBe(0)
    expect(calls.filter((c) => c.method !== 'GET')).toHaveLength(0)
  })
})

/**
 * F-1：弹窗**打开期间**表单被冻结。
 *
 * <p>复现的就是审查探针 F1 的真实路径（原实现下这几条必红）：
 *   1. 未冻结时加载详情 → 点「添加选手」（按钮可用，弹窗打开）
 *   2. 服务端把表冻结
 *   3. loadDetail() 刷新到 frozen=true
 *   4. 那个已经打开的弹窗不该继续存在 —— 按钮变 disabled 拦不住它
 *
 * <p>原实现里没有任何地方在 frozen 变化时关弹窗，所以第 4 步仍可提交 →
 * 守卫弹一次友好提示 + 组件 catch 再弹一次裸内部串「表单已冻结，无法添加报名」。
 *
 * <p>本块**不** stub teleport：那样 reka 的 DialogPortal 才真的把内容挂到
 * document.body，wrapper.find() 抓不到（实测 teleport-stub 渲染成空标签）。
 * 必须 attachTo: document.body 并在 body 上查 `[role="dialog"][data-state="open"]`。
 *
 * <p>fixture 是活的：stubFetch 每次请求都读当前 fixtureFrozen，翻转它就等于
 * 「服务端冻结 + 页面刷新」。loadDetail 从 setupState 拿，走真实重新拉取路径。
 */
describe('RegistrationView：弹窗打开期间表单被冻结 → 已打开的弹窗自动关闭', () => {
  const router = createRouter({
    history: createMemoryHistory(),
    routes: [
      { path: '/registration', component: RegistrationView },
      { path: '/registration/:formId', component: RegistrationView },
    ],
  })

  /** 挂详情页（未冻结）并等数据到位。不 stub teleport，否则弹窗不渲染 */
  async function mountDetail() {
    fixtureFrozen = false
    await router.push('/registration/1')
    await router.isReady()
    const w = mount(RegistrationView, { global: { plugins: [router] }, attachTo: document.body })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    return w
  }

  /** 点页头按钮打开弹窗（走真实用户路径，不是直接 setProps） */
  async function openDialogViaHeader(w: ReturnType<typeof mount>, label: string) {
    const btn = buttonByText(w, label)
    expect(btn, `按钮「${label}」应存在`).toBeTruthy()
    expect(btn!.attributes('disabled'), `未冻结时「${label}」不该 disabled`).toBeUndefined()
    await btn!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
  }

  /** 模拟「服务端冻结 + 页面刷新」 */
  async function freezeAndReload(w: ReturnType<typeof mount>) {
    fixtureFrozen = true
    // loadDetail 走真实重新拉取（探针实测 w.vm.loadDetail 可用）
    await (w.vm as unknown as { loadDetail: () => Promise<void> }).loadDetail()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
  }

  afterEach(() => {
    document.body.innerHTML = ''
  })

  it('对照组：未冻结时三个弹窗都能打开（证明下面三条不是恒真）', async () => {
    for (const [label, title] of [
      ['添加选手', '添加选手'],
      ['编辑字段', '编辑字段'],
      ['导入', '导入数据'],
    ] as const) {
      const w = await mountDetail()
      await openDialogViaHeader(w, label)
      expect(openDialogWithText(title), `「${label}」弹窗应打开`).toBeTruthy()
      w.unmount()
    }
  })

  it('「添加选手」弹窗：冻结后被自动关掉（按钮 disabled 拦不住已打开的弹窗）', async () => {
    const w = await mountDetail()
    await openDialogViaHeader(w, '添加选手')
    expect(openDialogWithText('添加选手'), '前置：弹窗确实打开了').toBeTruthy()

    await freezeAndReload(w)

    expect(openDialogWithText('添加选手'), '冻结后已打开的弹窗应被关掉').toBeUndefined()
    // 双保险：按钮同时变 disabled
    expect(buttonByText(w, '添加选手')!.attributes('disabled')).toBeDefined()
    w.unmount()
  })

  it('「编辑字段」弹窗：冻结后被自动关掉', async () => {
    const w = await mountDetail()
    await openDialogViaHeader(w, '编辑字段')
    expect(openDialogWithText('编辑字段'), '前置：弹窗确实打开了').toBeTruthy()

    await freezeAndReload(w)

    expect(openDialogWithText('编辑字段')).toBeUndefined()
    w.unmount()
  })

  it('「导入」弹窗：冻结后被自动关掉', async () => {
    const w = await mountDetail()
    await openDialogViaHeader(w, '导入')
    expect(openDialogWithText('导入数据'), '前置：弹窗确实打开了').toBeTruthy()

    await freezeAndReload(w)

    expect(openDialogWithText('导入数据')).toBeUndefined()
    w.unmount()
  })

  it('冻结过程中不发出任何写请求（关弹窗不是「发一个必然失败的请求」）', async () => {
    const w = await mountDetail()
    await openDialogViaHeader(w, '添加选手')
    await freezeAndReload(w)
    expect(calls.filter((c) => c.method !== 'GET')).toHaveLength(0)
    w.unmount()
  })

  it('对照组：未冻结时反复刷新仍是 0 写请求（防上条恒真）', async () => {
    const w = await mountDetail()
    await (w.vm as unknown as { loadDetail: () => Promise<void> }).loadDetail()
    await flushPromises()
    expect(calls.filter((c) => c.method !== 'GET')).toHaveLength(0)
    w.unmount()
  })
})

/** 在 document.body 的打开中弹窗里按精确文案找按钮（弹窗内容被 teleport 出 wrapper） */
function dialogButtonByExactText(text: string): HTMLButtonElement | undefined {
  const dialog = document.body.querySelector('[role="dialog"][data-state="open"]')
  if (!dialog) return undefined
  return [...dialog.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)
}

/**
 * F-1 兜底层：已打开的弹窗里提交被冻结表单时，**只弹一次** toast。
 *
 * <p>上面的「自动关闭」是体验层修法；万一它没生效（HMR、别的入口直接挂组件、
 * 关闭动画期间用户手快），catch 这一层必须独立站得住。三个弹窗各测一次，
 * 断「toast.error 总共只被调 1 次，且那一次是守卫的友好提示（不含裸内部串）」。
 *
 * <p>每个弹窗单独挂（不走 RegistrationView），这样**不依赖**上面的自动关闭修复 ——
 * 否则自动关闭一生效，弹窗就被父组件收走，catch 路径根本走不到，
 * 迁移 catch 就成了不可测的改动（实测：把 catch 改回 toast.error 变异存活）。
 */
/**
 * F-1 兜底层：已打开的弹窗里提交被冻结表单时，**只弹一次** toast。
 *
 * <p>上面的「自动关闭」是体验层修法；万一它没生效（HMR、别的入口直接挂组件、
 * 关闭动画期间用户手快），catch 这一层必须独立站得住。三个弹窗各测一次，
 * 断「toast.error 总共只被调 1 次，且那一次是守卫的友好提示（不含裸内部串）」。
 *
 * <p>每个弹窗单独挂（不走 RegistrationView），这样**不依赖**上面的自动关闭修复 ——
 * 否则自动关闭一生效弹窗就被父组件收走，catch 路径根本走不到，迁移 catch 就成了
 * 不可测的改动（实测：把 catch 改回 toast.error 三个变异全部存活）。
 *
 * <p>不 stub teleport 且 attachTo: document.body：弹窗内容被 portal 出 wrapper，
 * w.findAll('button') 抓不到。beforeEach 清 document.body 是必须的 ——
 * 上一个用例 teleport 出去的弹窗还留在 body 里，不清会点到别人的按钮。
 */
describe('F-1 兜底：已打开的弹窗提交冻结表单 → toast 只弹一次（守卫那句），不含裸内部串', () => {
  /** 收集本次流程里所有 toast.error 文案 */
  function toasts(): string[] {
    return toastError.mock.calls.map((c) => String(c[0]))
  }

  const DIALOG_FIELDS: FieldDef[] = [{ key: 'name', label: '姓名', type: 'text', required: true }]

  beforeEach(() => {
    // 把这张表标成冻结：api 层守卫会弹友好提示 + reject 哨兵
    document.body.innerHTML = ''
    toastError.mockReset()
    markFormFrozen(makeForm(true))
  })

  /** 在当前 body 里唯一的打开中弹窗中按精确文案找按钮 */
  function dialogButtonByExactText(text: string): HTMLButtonElement | undefined {
    const dialog = document.body.querySelector('[role="dialog"][data-state="open"]')
    if (!dialog) return undefined
    return [...dialog.querySelectorAll('button')].find((b) => b.textContent?.trim() === text)
  }

  it('AddRecordDialog：单条添加 → 守卫提示 1 次，无「表单已冻结，无法添加报名」', async () => {
    const w = mount(AddRecordDialog, {
      props: { open: true, formId: 1, fields: DIALOG_FIELDS, sources: ['manual'], defaultSource: 'manual' },
      attachTo: document.body,
    })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    const submit = dialogButtonByExactText('添加')
    expect(submit, '提交按钮应存在').toBeTruthy()
    // 重新标记冻结：前面的用例走真实 loadDetail 会把 form 1 的缓存刷成未冻结
    markFormFrozen(makeForm(true))
    submit!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()

    // 关键：整个流程只弹一次，且那一次是守卫的友好提示
    expect(toasts()).toHaveLength(1)
    expect(toasts()[0]).toContain('冻结')
    expect(toasts()[0]).toContain('复制该表新建一张')
    // 不能出现第二那条裸内部串
    expect(toasts()).not.toContain('表单已冻结，无法添加报名')
    w.unmount()
  })

  it('EditFieldsDialog：保存 → 守卫提示 1 次，无「表单已冻结，无法修改表结构」', async () => {
    const w = mount(EditFieldsDialog, {
      props: { open: true, formId: 1, formName: '表1', fields: DIALOG_FIELDS },
      attachTo: document.body,
    })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    const save = dialogButtonByExactText('保存')
    expect(save, '保存按钮应存在').toBeTruthy()
    markFormFrozen(makeForm(true))
    save!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()

    expect(toasts()).toHaveLength(1)
    expect(toasts()[0]).toContain('复制该表新建一张')
    expect(toasts()).not.toContain('表单已冻结，无法修改表结构')
    w.unmount()
  })

  it('ImportDialog：解析文件后点确认导入 → 守卫提示 1 次（CSV 全链路）', async () => {
    const w = mount(ImportDialog, {
      props: { open: true, formId: 1, fields: [{ key: 'name', label: 'name', type: 'text', required: true }], defaultSource: 'manual' },
      attachTo: document.body,
    })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))

    // happy-dom 的 File.arrayBuffer() 会把非 ASCII 当 latin1，所以表头用 ASCII。
    // 目的是走通「上传 → 映射 → 确认导入」再被守卫拦的完整路径。
    const csv = 'name\nalice\n'
    const file = new File([csv], 'list.csv', { type: 'text/csv' })
    const input = document.body.querySelector('input[type="file"]') as HTMLInputElement
    expect(input, '文件输入框应存在').toBeTruthy()
    Object.defineProperty(input, 'files', { value: [file], configurable: true })
    input.dispatchEvent(new Event('change', { bubbles: true }))
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()

    const doImport = dialogButtonByExactText('确认导入 1 行数据')
    expect(doImport, '解析后应出现确认导入按钮').toBeTruthy()
    markFormFrozen(makeForm(true))
    doImport!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()

    expect(toasts()).toHaveLength(1)
    expect(toasts()[0]).toContain('冻结')
    expect(toasts()).not.toContain('表单已冻结，无法导入报名')
    w.unmount()
  })

  it('对照组：非冻结表单提交正常发请求、零 toast（证明上面三条不是恒真吞错误）', async () => {
    markFormFrozen(makeForm(false))
    const w = mount(AddRecordDialog, {
      props: { open: true, formId: 2, fields: DIALOG_FIELDS, sources: ['manual'], defaultSource: 'manual' },
      attachTo: document.body,
    })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    const submit = dialogButtonByExactText('添加')
    expect(submit).toBeTruthy()
    submit!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 20))
    await flushPromises()

    expect(toasts()).toHaveLength(0)
    expect(calls.filter((c) => c.method === 'POST')).not.toHaveLength(0)
    w.unmount()
  })
})
