/**
 * Phase 2a 冒烟验证：报名管理（列表 + 详情 + 内联编辑 + 去重 + 导入 + 表单字段模板联动）
 * 运行：npx vitest run src/__tests__/phase2a-registration-smoke.test.ts --environment happy-dom
 * 方式沿用 Phase 1：mock fetch + 挂载真实组件断言渲染与关键交互（浏览器点测受 localhost 限制豁免）。
 */
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import * as XLSX from 'xlsx'

import RegistrationView from '@/views/RegistrationView.vue'
import { buildImportData, buildSampleCsv, matchColumns, parseFile } from '@/lib/import-parser'
import type { FieldDef } from '@/types/templates'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/registration', component: RegistrationView },
    { path: '/registration/:formId', component: RegistrationView },
  ],
})

const form3 = {
  id: 3,
  name: '校赛报名',
  fields: [
    { key: 'name', label: '姓名', type: 'text', required: true },
    { key: 'grade', label: '年级', type: 'select', required: false, options: ['高一', '高二', '高三'] },
  ],
  source_groups: { manual: '正式组' },
  source_counts: { manual: 4 },
  created_at: '2026-09-22T10:00:00',
  updated_at: '2026-09-22T10:00:00',
  record_count: 4,
  sources: ['manual'],
}

const records3 = [
  { id: 5, form_id: 3, source: 'manual', data: { name: '张三', grade: '高一' }, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  { id: 6, form_id: 3, source: 'manual', data: { name: '李四', grade: '高一' }, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  // 以下两条为重复数据（姓名相同），供去重测试
  { id: 7, form_id: 3, source: 'manual', data: { name: '王五', grade: '高二' }, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  { id: 8, form_id: 3, source: 'manual', data: { name: '王五', grade: '高一' }, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
]

const listForms = [
  form3,
  { ...form3, id: 1, name: '个人赛报名', record_count: 0, sources: [], source_counts: {} },
]

interface Call {
  method: string
  url: string
  body?: unknown
}

const calls: Call[] = []
const fixtures: Record<string, unknown> = {
  'GET /api/registrations/forms': listForms,
  'GET /api/registrations/forms/3': form3,
  'GET /api/registrations/forms/3/records': records3,
  'GET /api/registrations/forms/3/records/by-source/manual': records3,
  'GET /api/registrations/templates': [
    { id: 1, name: 'ICPC 三人队伍', fields: [{ key: 'team', label: '队名', type: 'text', required: true }], is_builtin: true, created_at: '2026-09-22T10:00:00' },
  ],
}

beforeEach(() => {
  calls.length = 0
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const path = url.replace(/^https?:\/\/[^/]+/, '')
      const method = (init?.method ?? 'GET').toUpperCase()
      calls.push({ method, url: path, body: init?.body ? JSON.parse(String(init.body)) : undefined })
      const key = `${method} ${path}`
      let body: unknown
      if (fixtures[key] !== undefined) {
        body = fixtures[key]
      } else if (method === 'POST' || method === 'PUT' || method === 'PATCH' || method === 'DELETE') {
        body = { ok: true }
      } else {
        body = { detail: 'not found' }
      }
      return new Response(JSON.stringify(body), {
        status: fixtures[key] !== undefined || method !== 'GET' ? 200 : 404,
        headers: { 'Content-Type': 'application/json' },
      })
    }),
  )
})

async function mountAt(path: string) {
  await router.push(path)
  await router.isReady()
  const wrapper = mount(RegistrationView, {
    global: { plugins: [router] },
    attachTo: document.body,
  })
  mounted.push(wrapper)
  await flushPromises()
  await new Promise((r) => setTimeout(r, 30))
  await flushPromises()
  return wrapper
}

/** 挂载追踪：即使断言失败也保证卸载，避免残留组件污染后续用例 */
const mounted: VueWrapper[] = []
afterEach(() => {
  for (const w of mounted.splice(0)) w.unmount()
  document.body.innerHTML = ''
})

/** 打开中的对话框里的「确认删除」按钮（reka 会把已关闭对话框保留在 DOM 中，必须按 data-state=open 过滤） */
function lastConfirmButtonInDialog() {
  const btns = [...document.body.querySelectorAll('button')].filter(
    (b) =>
      b.textContent?.trim() === '确认删除' &&
      b.closest('[role="dialog"][data-state="open"]'),
  )
  return btns.pop()
}

function clickButton(wrapper: ReturnType<typeof mount>, text: string) {
  const btn = wrapper.findAll('button').find((b) => b.text().includes(text))
  expect(btn, `按钮「${text}」应存在`).toBeTruthy()
  return btn!
}

describe('Phase 2a 报名列表 /registration', () => {
  it('渲染报名表卡片网格（名称/字段数/记录数/管理数据）', async () => {
    const w = await mountAt('/registration')
    expect(w.text()).toContain('报名管理')
    expect(w.text()).toContain('校赛报名')
    expect(w.text()).toContain('个人赛报名')
    expect(w.text()).toContain('2 个字段')
    expect(w.text()).toContain('4 条记录')
    const manageBtn = w.findAll('button').find((b) => b.text().includes('管理数据'))
    expect(manageBtn).toBeTruthy()
  })

  it('新建报名表对话框：模板联动加载字段 + 创建调用 POST', async () => {
    const w = await mountAt('/registration')
    await clickButton(w, '新建报名表').trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    const bodyText = document.body.textContent ?? ''
    expect(bodyText).toContain('新建报名表')
    expect(bodyText).toContain('字段定义')
    expect(bodyText).toContain('从模板加载')

    // 从模板加载 → 字段预填
    const tplSelect = [...document.body.querySelectorAll('select')].find((s) => s.textContent?.includes('ICPC 三人队伍'))
    expect(tplSelect).toBeTruthy()
    tplSelect!.value = '1'
    tplSelect!.dispatchEvent(new Event('change', { bubbles: true }))
    await flushPromises()

    const nameInput = [...document.body.querySelectorAll('input')].find((i) => i.id === 'form-name') as HTMLInputElement | undefined
    expect(nameInput).toBeTruthy()
    nameInput!.value = '校赛报名 2026'
    nameInput!.dispatchEvent(new Event('input', { bubbles: true }))
    await flushPromises()

    const createBtn = [...document.body.querySelectorAll('button')].find((b) => b.textContent?.trim() === '创建')
    expect(createBtn).toBeTruthy()
    createBtn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))

    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/registrations/forms')
    expect(post).toBeTruthy()
    expect((post!.body as { name: string }).name).toBe('校赛报名 2026')
  })
})

describe('Phase 2a 报名详情 /registration/:formId', () => {
  it('渲染 DataTable：来源/组别/字段列 + 共 N 条', async () => {
    const w = await mountAt('/registration/3')
    expect(w.text()).toContain('校赛报名')
    expect(w.text()).toContain('4 条记录')
    expect(w.text()).toContain('汇总表')
    expect(w.text()).toContain('数据来源 (1)')
    expect(w.text()).toContain('张三')
    expect(w.text()).toContain('李四')
    expect(w.text()).toContain('正式组')
    expect(w.text()).toContain('共 4 条')
  })

  it('EditableCell 内联编辑：点击 → 输入 → Enter 保存 → PATCH', async () => {
    const w = await mountAt('/registration/3')
    // 找到「张三」单元格并点击进入编辑
    const cell = [...w.findAll('[role="button"]')].find((el) => el.text() === '张三')
    expect(cell).toBeTruthy()
    await cell!.trigger('click')
    await flushPromises()
    // 编辑态输入框带 data-cell-input 标记（避免命中工具栏搜索框）
    const input = w.find('input[data-cell-input]')
    expect(input.exists()).toBe(true)
    await input.setValue('张三改')
    await input.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))

    const patch = calls.find((c) => c.method === 'PATCH' && c.url === '/api/registrations/forms/3/records/5')
    expect(patch).toBeTruthy()
    const data = (patch!.body as { data: Record<string, unknown> }).data
    expect(data.name).toBe('张三改')
  })

  it('行选择 → BulkActionBar → ConfirmDialog danger → 批量删除 DELETE', async () => {
    const w = await mountAt('/registration/3')
    const checkbox = w.find('[aria-label="选择行 5"]')
    expect(checkbox.exists()).toBe(true)
    await checkbox.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('已选 1 项')

    await clickButton(w, '删除').trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    const bodyText = document.body.textContent ?? ''
    expect(bodyText).toContain('删除选中的 1 条记录')
    // 确认按钮（ConfirmDialog 内，取最新对话框）
    const confirmBtn = lastConfirmButtonInDialog()
    expect(confirmBtn).toBeTruthy()
    confirmBtn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))

    const del = calls.find((c) => c.method === 'DELETE' && c.url === '/api/registrations/forms/3/records')
    expect(del).toBeTruthy()
    expect((del!.body as { ids: number[] }).ids).toEqual([5])
  })

  it('去重 Dialog：字段 chips → 查找重复 → 结果表 → 确认删除（保留每组最新一条）', async () => {
    const w = await mountAt('/registration/3')
    await clickButton(w, '去重').trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    expect(document.body.textContent ?? '').toContain('数据去重')

    /** 打开中的「数据去重」对话框（reka 会把已关闭对话框保留在 DOM，故限定 data-state=open） */
    const dedupeDialog = () =>
      [...document.body.querySelectorAll('[role="dialog"][data-state="open"]')].find(
        (d) => (d.textContent ?? '').includes('数据去重'),
      )!

    // 选中「姓名」字段 chip
    const chip = [...dedupeDialog().querySelectorAll('button')].find((b) => b.textContent?.trim() === '姓名')
    expect(chip).toBeTruthy()
    chip!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    const findBtn = [...dedupeDialog().querySelectorAll('button')].find((b) => b.textContent?.includes('查找重复'))
    expect(findBtn).toBeTruthy()
    findBtn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))

    const bodyText2 = dedupeDialog().textContent ?? ''
    expect(bodyText2).toContain('1 组重复')
    expect(bodyText2).toContain('1 条将被删除')
    expect(bodyText2).toContain('王五')

    const delBtn = [...dedupeDialog().querySelectorAll('button')].find((b) => b.textContent?.includes('确认删除 1 条'))
    expect(delBtn).toBeTruthy()
    delBtn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))

    // 嵌套 ConfirmDialog（danger 级）确认删除
    const confirmBtn = lastConfirmButtonInDialog()
    expect(confirmBtn).toBeTruthy()
    confirmBtn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))

    const del = calls.find((c) => c.method === 'DELETE' && c.url === '/api/registrations/forms/3/records')
    expect(del).toBeTruthy()
    // 保留 id 8（最新），删除 id 7
    expect((del!.body as { ids: number[] }).ids).toEqual([7])
  })

  it('导入 Dialog：页头入口打开上传步骤', async () => {
    const w = await mountAt('/registration/3')
    await clickButton(w, '导入').trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    const bodyText = document.body.textContent ?? ''
    expect(bodyText).toContain('导入数据')
    expect(bodyText).toContain('支持 .xlsx, .xls, .csv 格式')
  })

  it('添加选手 Dialog：单条录入 → POST records', async () => {
    const w = await mountAt('/registration/3')
    await clickButton(w, '添加选手').trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    expect(document.body.textContent).toContain('添加选手')

    // 选择来源 manual
    const sourceSelect = [...document.body.querySelectorAll('select')].find((s) =>
      s.textContent?.includes('manual'),
    )
    expect(sourceSelect).toBeTruthy()
    sourceSelect!.value = 'manual'
    sourceSelect!.dispatchEvent(new Event('change', { bubbles: true }))
    await flushPromises()

    // 填写姓名（单条模式第一个字段输入）
    const nameInput = [...document.body.querySelectorAll('input')].find(
      (i) => i.placeholder === '姓名',
    ) as HTMLInputElement | undefined
    expect(nameInput).toBeTruthy()
    nameInput!.value = '赵六'
    nameInput!.dispatchEvent(new Event('input', { bubbles: true }))
    await flushPromises()

    const addBtn = [...document.body.querySelectorAll('button')].find((b) => b.textContent?.trim() === '添加')
    expect(addBtn).toBeTruthy()
    addBtn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))

    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/registrations/forms/3/records')
    expect(post).toBeTruthy()
    expect((post!.body as { source: string }).source).toBe('manual')
    expect(((post!.body as { data: Record<string, unknown> }).data).name).toBe('赵六')
  })

  it('数据来源 Tab：来源列表 + 组别 + 明细视图', async () => {
    const w = await mountAt('/registration/3')
    await clickButton(w, '数据来源').trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    expect(w.text()).toContain('manual')
    expect(w.text()).toContain('正式组')
    // 点击来源行进入明细（限定在「来源名称」表内，避免命中汇总表的行）
    const sourcesTable = w.findAll('table').find((t) => t.text().includes('来源名称'))
    expect(sourcesTable).toBeTruthy()
    const row = sourcesTable!.findAll('tr').find((tr) => tr.text().includes('manual'))
    expect(row).toBeTruthy()
    await row!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    expect(w.text()).toContain('(4 条记录)')
    expect(w.text()).toContain('导出')
  })
})

describe('Phase 2a import-parser（xlsx 解析/映射/转换）', () => {
  it('parseFile 解析 xlsx 表头与行数据', async () => {
    const wb = XLSX.utils.book_new()
    const ws = XLSX.utils.json_to_sheet([
      { 姓名: '张三', 年级: '高一', 分数: '90' },
      { 姓名: '李四', 年级: '高二', 分数: '85' },
    ])
    XLSX.utils.book_append_sheet(wb, ws, 'Sheet1')
    const buf = XLSX.write(wb, { type: 'array', bookType: 'xlsx' })
    const file = new File([buf as unknown as BlobPart], '选手.xlsx')
    const result = await parseFile(file)
    expect(result.headers).toEqual(['姓名', '年级', '分数'])
    expect(result.totalRows).toBe(2)
    expect(result.rows[0]['姓名']).toBe('张三')
  })

  it('matchColumns 按 label 精确匹配（trim 后）', () => {
    const fields: FieldDef[] = [
      { key: 'name', label: '姓名', type: 'text', required: true },
      { key: 'score', label: '分数', type: 'number', required: false },
    ]
    const matches = matchColumns([' 姓名 ', '分数'], fields)
    expect(matches[0].matchedHeader).toBe(' 姓名 ')
    expect(matches[1].matchedHeader).toBe('分数')
  })

  it('buildImportData 类型转换（number/multiselect/date）', () => {
    const fields: FieldDef[] = [
      { key: 'name', label: '姓名', type: 'text', required: false },
      { key: 'score', label: '分数', type: 'number', required: false },
      { key: 'tags', label: '标签', type: 'multiselect', required: false },
    ]
    const matches = matchColumns(['姓名', '分数', '标签'], fields)
    const data = buildImportData(
      [{ 姓名: '张三', 分数: '90', 标签: 'A, B' }],
      matches,
    )
    expect(data[0].name).toBe('张三')
    expect(data[0].score).toBe(90)
    expect(data[0].tags).toEqual(['A', 'B'])
  })

  it('buildSampleCsv 生成表头行', () => {
    const csv = buildSampleCsv([
      { key: 'name', label: '姓名', type: 'text', required: true },
      { key: 'school', label: '学校,名称', type: 'text', required: false },
    ])
    expect(csv).toBe('姓名,"学校,名称"\n')
  })
})
