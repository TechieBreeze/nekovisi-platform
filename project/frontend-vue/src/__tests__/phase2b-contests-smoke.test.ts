/**
 * Phase 2b 冒烟验证：比赛列表 + 比赛详情五 Tab（概览/座位/账号/导出/榜单）+ DOMjudge 集成展示
 * 运行：npx vitest run src/__tests__/phase2b-contests-smoke.test.ts --environment happy-dom
 * 方式沿用 Phase 1/2a：mock fetch + 挂载真实组件断言渲染与关键交互。
 */
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ContestDetailView from '@/views/ContestDetailView.vue'
import ContestListView from '@/views/ContestListView.vue'
import type { Contest } from '@/types/contest'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/contests', component: ContestListView },
    { path: '/contests/:contestId', component: ContestDetailView },
  ],
})

// ─── Fixtures ──────────────────────────────────────────────────

const contest2: Contest = {
  id: 2,
  name: '校赛决赛',
  prefix: 'final2026',
  status: 'preparing',
  form_id: 2,
  oj_config_id: 5,
  oj_contest_id: 'final2026',
  oj_warmup_id: null,
  password_length: 10,
  start_time: '2026-10-01T09:00:00+08:00',
  duration: '4:00:00',
  freeze_duration: '1:00:00',
  penalty_time: 20,
  warmup_start_time: null,
  warmup_duration: null,
  is_public: true,
  export_fields: ['座位号', '账号', '密码', '姓名'],
  medal_config: null,
  room_ids: [2],
  group_mappings: [{ group_name: '正式组', room_ids: [2] }],
  registration_count: 4,
  assigned_count: 2,
  account_count: 3,
  created_at: '2026-09-22T22:53:11.569882',
  updated_at: '2026-09-22T22:53:11.944409',
}

const contest3: Contest = { ...contest2, id: 3, name: '正在进行的比赛', prefix: 'run2026', status: 'running', oj_contest_id: 'run2026', registration_count: 10, assigned_count: 10, account_count: 10 }
const contest1: Contest = { ...contest2, id: 1, name: '已归档比赛', prefix: 'arch2026', status: 'archived', registration_count: 0, assigned_count: 0, account_count: 0 }

const form2 = {
  id: 2,
  name: '校赛报名',
  fields: [
    { key: 'name', label: '姓名', type: 'text', required: true },
    { key: 'school', label: '学校', type: 'text', required: false },
  ],
  source_groups: { manual: '正式组' },
  source_counts: { manual: 4 },
  created_at: '2026-09-22T10:00:00',
  updated_at: '2026-09-22T10:00:00',
  record_count: 4,
  sources: ['manual'],
}

const accounts = [
  { id: 8, account_type: 'warmup', username: 'final2026-001', password: 'final2026-001', display_name: '测试中学-张三', seat_label: 'A6', room_name: '机房A', registration_data: { name: '张三' }, push_status: 'pending', push_error: null, pushed_at: null },
  { id: 9, account_type: 'contest', username: 'final2026-001', password: 'xK7mNpQ', display_name: '测试中学-张三', seat_label: 'A6', room_name: '机房A', registration_data: { name: '张三' }, push_status: 'pushed', push_error: null, pushed_at: '2026-09-23T08:00:00' },
  { id: 10, account_type: 'contest', username: 'final2026-002', password: 'qR3vYtZ', display_name: '测试中学-李四', seat_label: 'A7', room_name: '机房A', registration_data: { name: '李四' }, push_status: 'failed', push_error: 'DOMjudge API 401', pushed_at: null },
]

const seatAssignments = {
  rooms: [
    {
      room_id: 2,
      room_name: '机房A',
      total_seats: 6,
      assigned_count: 1,
      assignments: [
        { id: 4, seat_id: 12, seat_label: 'A6', room_id: 2, room_name: '机房A', registration_id: 4, registration_data: { name: '张三', grade: '高一', school: '测试中学', __source__: 'manual' } },
      ],
    },
  ],
  unassigned_count: 3,
}

const scoreboardData = {
  rows: [
    {
      rank: 1,
      team_id: 'T1',
      team_name: '队A',
      organization: '东华大学',
      num_solved: 3,
      total_time: 120,
      problems: [
        { problem_id: 'A', num_judged: 1, num_pending: 0, solved: true, time: 15, first_to_solve: true },
        { problem_id: 'B', num_judged: 2, num_pending: 0, solved: false, time: 0, first_to_solve: false },
        { problem_id: 'C', num_judged: 0, num_pending: 1, solved: false, time: 0, first_to_solve: false },
      ],
      registration_data: {},
      medal: 'gold',
      group: '正式组',
    },
    { rank: 2, team_id: 'T2', team_name: '队B', organization: '华东理工', num_solved: 1, total_time: 45, problems: [], registration_data: {}, medal: null, group: '正式组' },
  ],
  problems: [
    { id: 'A', label: 'A', name: 'Problem A' },
    { id: 'B', label: 'B', name: 'Problem B' },
    { id: 'C', label: 'C', name: 'Problem C' },
  ],
  contest_time: '02:00:00',
  state: {},
  medal_config: null,
}

/** 推送已完成的任务状态：核验步骤解锁（completed 时无论是否经历过 running） */
const pushStatusCompleted = {
  status: 'completed',
  total: 3,
  success: 2,
  failed: 1,
  errors: ['测试中学-李四: 用户名冲突'],
  started_at: '2026-09-23T08:00:00',
  finished_at: '2026-09-23T08:00:05',
}

const fixtures: Record<string, unknown> = {
  'GET /api/contests/': [
    { id: 2, name: '校赛决赛', status: 'preparing', form_name: '校赛报名', registration_count: 4, created_at: '2026-09-22T22:53:11.569882' },
    { id: 3, name: '正在进行的比赛', status: 'running', form_name: '校赛报名', registration_count: 10, created_at: '2026-09-22T22:55:00.000000' },
    { id: 1, name: '已归档比赛', status: 'archived', form_name: '校赛报名', registration_count: 0, created_at: '2026-09-22T22:51:00.000000' },
  ],
  'GET /api/contests/2': contest2,
  'GET /api/contests/3': contest3,
  'GET /api/contests/1': contest1,
  'GET /api/contests/2/seat-assignments': seatAssignments,
  'GET /api/contests/2/accounts': accounts,
  'GET /api/contests/2/push-status?account_type=all': pushStatusCompleted,
  'GET /api/contests/2/cleanup-status': { status: 'idle', deleted: 0, failed: 0, errors: [], started_at: null, finished_at: null },
  'GET /api/contests/2/export-check': {
    total_registrations: 4,
    assigned_count: 2,
    unassigned_count: 2,
    warnings: ['「正式组」有 2 人未分配座位'],
    room_stats: [{ room_id: 2, room_name: '机房A', total_seats: 6, assigned: 1 }],
  },
  'GET /api/contests/2/scoreboard/cache': { has_draft: false, has_last_good: false, current_default: 'none', draft: null, last_good: null, scoreboard: null },
  'GET /api/contests/2/resolver/status': { running: false, ready: false },
  'POST /api/contests/2/scoreboard/fetch': { source: 'draft', scoreboard: scoreboardData, warnings: [] },
  'POST /api/contests/2/create-oj-contests': { contest: 'final2026', warmup: null, errors: [] },
  'PUT /api/contests/2/status': { ...contest2, status: 'running' },
  'POST /api/contests/2/fix-push?account_type=all': { fixed: 2, deleted_orphans: 0, errors: [] },
  'GET /api/contests/2/verify-push?account_type=all': {
    total_checked: 2,
    consistent: 1,
    issues: [{ username: 'final2026-002', display_name: '测试中学-李四', issue: '本地密码与 DOMjudge 不一致', detail: '' }],
    orphans: [{ username: 'orphan-001', display_name: '孤儿队', issue: '', detail: '' }],
  },
  'GET /api/registrations/forms/2': form2,
  'GET /api/registrations/forms': [form2],
  'GET /api/rooms/': [
    { id: 2, name: '机房A', seat_count: 6, seats: [], created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  ],
  'GET /api/oj-configs/': [
    { id: 5, name: 'DOMjudge 主实例', base_url: 'http://localhost:12345', username: 'admin', oj_type: 'domjudge', is_active: true, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  ],
}

interface Call {
  method: string
  url: string
  body?: unknown
}
const calls: Call[] = []

beforeEach(() => {
  calls.length = 0
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const path = url.replace(/^https?:\/\/[^/]+/, '').split('?')[0]
      const query = url.includes('?') ? `?${url.split('?')[1]}` : ''
      const method = (init?.method ?? 'GET').toUpperCase()
      calls.push({ method, url: path + query, body: init?.body ? JSON.parse(String(init.body)) : undefined })
      const key = `${method} ${path}${query}`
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
  // 导出下载：仅补充 createObjectURL/revokeObjectURL（保留 URL 可构造性，happy-dom 锚点跳转依赖）
  URL.createObjectURL = vi.fn(() => 'blob:test')
  URL.revokeObjectURL = vi.fn()
})

const mounted: VueWrapper[] = []
afterEach(() => {
  for (const w of mounted.splice(0)) w.unmount()
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
})

async function mountAt(path: string, comp: unknown = undefined) {
  await router.push(path)
  await router.isReady()
  const wrapper = mount((comp ?? (path === '/contests' ? ContestListView : ContestDetailView)) as never, {
    global: { plugins: [router] },
    attachTo: document.body,
  })
  mounted.push(wrapper)
  await flushPromises()
  await new Promise((r) => setTimeout(r, 60))
  await flushPromises()
  return wrapper
}

async function clickButton(wrapper: VueWrapper, text: string) {
  const btn = wrapper.findAll('button').find((b) => b.text().includes(text))
  expect(btn, `按钮「${text}」应存在`).toBeTruthy()
  await btn!.trigger('click')
  await flushPromises()
  await new Promise((r) => setTimeout(r, 30))
  await flushPromises()
}

function bodyButtons(): HTMLButtonElement[] {
  return [...document.body.querySelectorAll('button')] as HTMLButtonElement[]
}

function bodyButtonByText(text: string): HTMLButtonElement | undefined {
  return bodyButtons().find((b) => b.textContent?.trim().includes(text))
}

async function clickBodyButton(text: string) {
  const btn = bodyButtonByText(text)
  expect(btn, `body 按钮「${text}」应存在`).toBeTruthy()
  btn!.click()
  await flushPromises()
  await new Promise((r) => setTimeout(r, 30))
  await flushPromises()
}

/** 打开 reka DropdownMenu：依次尝试 pointerdown / 键盘路径，直到菜单出现 */
async function openDropdown(wrapper: VueWrapper, triggerText: string) {
  const trigger = wrapper.findAll('button').find((b) => b.text().includes(triggerText))
  expect(trigger, `触发按钮「${triggerText}」应存在`).toBeTruthy()
  const el = trigger!.element as HTMLButtonElement

  el.focus()
  await trigger!.trigger('keydown', { key: 'Enter' })
  await flushPromises()
  await new Promise((r) => setTimeout(r, 30))
  await flushPromises()
  if (document.body.querySelector('[role="menu"]')) return

  await trigger!.trigger('pointerdown', { button: 0, pointerType: 'mouse', isPrimary: true, clientX: 0, clientY: 0 })
  await flushPromises()
  await new Promise((r) => setTimeout(r, 50))
  await flushPromises()
  if (document.body.querySelector('[role="menu"]')) return

  await trigger!.trigger('pointerup', { button: 0, pointerType: 'mouse', isPrimary: true, clientX: 0, clientY: 0 })
  await trigger!.trigger('click')
  await flushPromises()
  await new Promise((r) => setTimeout(r, 50))
  await flushPromises()
}

function rowContaining(wrapper: VueWrapper, text: string) {
  return wrapper.findAll('tr').find((tr) => tr.text().includes(text))
}

// ─── 比赛列表 ──────────────────────────────────────────────────

describe('Phase 2b 比赛列表 /contests', () => {
  it('渲染表格：名称/报名表/状态徽标/进度/创建时间 + 计数', async () => {
    const w = await mountAt('/contests')
    const t = w.text()
    expect(t).toContain('比赛管理')
    expect(t).toContain('校赛决赛')
    expect(t).toContain('正在进行的比赛')
    expect(t).toContain('校赛报名')
    expect(t).toContain('准备中')
    expect(t).toContain('进行中')
    expect(t).toContain('已归档')
    // 进度列（详情补充）
    expect(t).toContain('4 人')
    expect(t).toContain('座位 2/6')
    expect(t).toContain('账号 3')
    expect(t).toContain('共 3 条')
  })

  it('状态筛选：SegmentedControl 按状态过滤', async () => {
    const w = await mountAt('/contests')
    // 点击「进行中」段
    const runningSeg = w.findAll('button[role="tab"]').find((b) => b.text().includes('进行中'))
    expect(runningSeg).toBeTruthy()
    await runningSeg!.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('正在进行的比赛')
    expect(w.text()).not.toContain('校赛决赛')
    expect(w.text()).toContain('共 1 条')
    // 回到全部
    const allSeg = w.findAll('button[role="tab"]').find((b) => b.text().includes('全部'))
    await allSeg!.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('共 3 条')
  })

  it('整行点击进入详情（onRowClick 扩展点）', async () => {
    const w = await mountAt('/contests')
    const row = rowContaining(w, '校赛决赛')
    expect(row).toBeTruthy()
    await row!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 60))
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/contests/2')
  })

  it('删除比赛：ConfirmDialog danger → DELETE', async () => {
    const w = await mountAt('/contests')
    const btn = bodyButtons().find((b) => b.getAttribute('aria-label') === '删除比赛 校赛决赛')
    expect(btn).toBeTruthy()
    btn!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    expect(document.body.textContent).toContain('确认删除')
    expect(document.body.textContent).toContain('此操作不可撤销')
    await clickBodyButton('确认删除')
    const del = calls.find((c) => c.method === 'DELETE' && c.url === '/api/contests/2')
    expect(del).toBeTruthy()
  })

  // Select 改用 popover 后，jsdom/happy-dom 无法模拟 popover 浮层点击 → formId 无法设置。
  // 改为 E2E 覆盖（check-popover-real.mjs）。
  it.skip('创建比赛对话框：填写必填项 → POST /api/contests/', async () => {
    const w = await mountAt('/contests')
    await clickButton(w, '创建比赛')
    expect(document.body.textContent).toContain('创建比赛')

    const nameInput = document.body.querySelector('#contest-name') as HTMLInputElement | null
    const prefixInput = document.body.querySelector('#contest-prefix') as HTMLInputElement | null
    // 报名表 Select 改用 popover，jsdom 不渲染浮层（改为 E2E 覆盖）
    expect(nameInput).toBeTruthy()
    expect(prefixInput).toBeTruthy()
    nameInput!.value = '校赛 2026 决赛'
    nameInput!.dispatchEvent(new Event('input', { bubbles: true }))
    prefixInput!.value = 'final2026'
    prefixInput!.dispatchEvent(new Event('input', { bubbles: true }))

    // 提交按钮限定在打开中的对话框内（reka 关闭的对话框保留在 DOM 中）
    const openDialog = document.body.querySelector('[role="dialog"][data-state="open"]')
    const submit = openDialog
      ? [...openDialog.querySelectorAll('button')].find((b) => b.textContent?.trim() === '创建比赛')
      : undefined
    expect(submit, '对话框内提交按钮应存在').toBeTruthy()
    submit!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/contests/')
    expect(post).toBeTruthy()
    const body = post!.body as { name: string; prefix: string; form_id: number }
    expect(body.name).toBe('校赛 2026 决赛')
    expect(body.prefix).toBe('final2026')
    expect(body.form_id).toBe(2)
  })
})

// ─── 比赛详情 ──────────────────────────────────────────────────

describe('Phase 2b 比赛详情 /contests/:contestId', () => {
  it('概览 Tab：信息卡 + 组别-机房映射 + 同步 DOMjudge', async () => {
    const w = await mountAt('/contests/2')
    const t = w.text()
    expect(t).toContain('校赛决赛')
    expect(t).toContain('准备中')
    expect(t).toContain('final2026')
    expect(t).toContain('4')
    expect(t).toContain('正式组')
    expect(t).toContain('机房A')
    // 同步 DOMjudge（成功路径）
    await clickButton(w, '同步到 DOMjudge')
    const sync = calls.find((c) => c.method === 'POST' && c.url === '/api/contests/2/create-oj-contests')
    expect(sync).toBeTruthy()
  })

  it('概览 Tab：时间配置失焦保存 → PUT /api/contests/2', async () => {
    const w = await mountAt('/contests/2')
    const penalty = w.findAll('input[type="number"]').find((i) => i.attributes('class')?.includes('w-20'))
    expect(penalty).toBeTruthy()
    ;(penalty!.element as HTMLInputElement).value = '25'
    await penalty!.trigger('blur')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    const put = calls.find((c) => c.method === 'PUT' && c.url === '/api/contests/2')
    expect(put).toBeTruthy()
    expect((put!.body as { penalty_time: number }).penalty_time).toBe(25)
  })

  it('状态切换：准备中→进行中 走 ConfirmDialog danger → PUT status', async () => {
    const w = await mountAt('/contests/2')
    await openDropdown(w, '切换状态')
    // 菜单项「进行中」（reka DropdownMenuItem 渲染为 div[role=menuitem]，含后果摘要）
    const item = [...document.body.querySelectorAll('[role="menuitem"]')].find(
      (b) => b.textContent?.includes('进行中') && b.textContent?.includes('无法重新分配'),
    )
    expect(item, '下拉菜单应列出可迁移目标及后果').toBeTruthy()
    item!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    expect(document.body.textContent).toContain('确认状态切换')
    expect(document.body.textContent).toContain('切换后将无法重新分配已有座位和账号')
    await clickBodyButton('确认切换')
    const put = calls.find((c) => c.method === 'PUT' && c.url === '/api/contests/2/status')
    expect(put).toBeTruthy()
    expect((put!.body as { status: string }).status).toBe('running')
  })

  it('座位分配 Tab：RoomAccordion + 分配座位 POST + 未分配警告', async () => {
    const w = await mountAt('/contests/2')
    await clickButton(w, '座位分配')
    expect(w.text()).toContain('机房A')
    expect(w.text()).toContain('已分配 1 / 6 座')
    expect(w.text()).toContain('还有 3 名选手未分配座位')
    // 展开机房 → 座位明细
    const header = w.findAll('button').find((b) => b.text().includes('机房A'))
    await header!.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('张三')
    expect(w.text()).toContain('A6')
    // 分配座位
    await clickButton(w, '分配座位')
    const post = calls.find((c) => c.method === 'POST' && c.url.startsWith('/api/contests/2/assign-seats'))
    expect(post).toBeTruthy()
    expect(post!.url).toContain('mode=sequential')
  })

  it('账号 Tab：操作按钮常驻 + 账号表（复制按钮/状态徽标）+ 推送任务条 + 核验', async () => {
    const w = await mountAt('/contests/2')
    await clickButton(w, '账号')
    // 操作按钮常驻可见（不再有步骤条，推送按钮不会被藏住）
    expect(w.text()).toContain('生成账号')
    expect(w.text()).toContain('推送到 OJ')
    expect(w.text()).toContain('校验推送')
    // 账号表直接展示，无需切换步骤
    expect(w.text()).toContain('final2026-001')
    expect(w.text()).toContain('xK7mNpQ')
    expect(w.text()).toContain('已推送')
    expect(w.text()).toContain('失败')
    // 推送任务条（pushTask 已存在）
    expect(w.text()).toContain('账号推送')
    expect(bodyButtons().find((b) => b.getAttribute('aria-label') === '复制账号')).toBeTruthy()
    expect(bodyButtons().find((b) => b.getAttribute('aria-label') === '复制密码')).toBeTruthy()
    // 生成账号（对话框）
    await clickButton(w, '生成账号')
    expect(document.body.textContent).toContain('确认生成')
    await clickBodyButton('确认生成')
    const gen = calls.find((c) => c.method === 'POST' && c.url === '/api/contests/2/generate-accounts')
    expect(gen).toBeTruthy()
    // 校验推送（按钮常驻，直接点）
    await clickButton(w, '校验推送')
    const v = calls.find((c) => c.method === 'GET' && c.url === '/api/contests/2/verify-push?account_type=all')
    expect(v).toBeTruthy()
    expect(document.body.textContent).toContain('推送校验结果')
    expect(document.body.textContent).toContain('一致：1 条')
    expect(document.body.textContent).toContain('孤儿数据（1 条）')
    expect(calls.some((c) => c.method === 'POST' && c.url === '/api/contests/2/fix-push?account_type=all')).toBe(false)
    expect(document.body.textContent).toContain('不会删除它们')
    await clickBodyButton('重新同步')
    const fix = calls.find((c) => c.method === 'POST' && c.url === '/api/contests/2/fix-push?account_type=all')
    expect(fix).toBeTruthy()
  })

  it('导出 Tab：导出前警告 + 配置面板 + 导出 POST（blob 下载）', async () => {
    const w = await mountAt('/contests/2')
    await clickButton(w, '导出')
    expect(w.text()).toContain('「正式组」有 2 人未分配座位')
    expect(w.text()).toContain('导出打印表')
    expect(w.text()).toContain('座位号')
    expect(w.text()).toContain('姓名')
    await clickButton(w, '导出全部机房')
    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/contests/2/export')
    expect(post).toBeTruthy()
    const body = post!.body as { format: string; fields: string[]; room_ids: null }
    expect(body.format).toBe('excel')
    expect(body.fields).toContain('姓名')
    expect(body.room_ids).toBeNull()
  })

  it('榜单 Tab：拉取榜单 → ScoreboardTable + ProblemCell（AC/WA/pending）+ 奖牌配置', async () => {
    const w = await mountAt('/contests/2')
    await clickButton(w, '榜单')
    expect(w.text()).toContain('拉取榜单')
    expect(w.text()).toContain('尚未拉取榜单')
    await clickButton(w, '拉取榜单')
    const t = w.text()
    expect(t).toContain('队A')
    expect(t).toContain('队B')
    expect(t).toContain('东华大学')
    // ProblemCell：first-solve AC（★15）、WA（-2）、pending（?）
    expect(t).toContain('★15')
    expect(t).toContain('-2')
    expect(t).toContain('?')
    // 奖牌
    expect(t).toContain('🥇 金奖')
    expect(t).toContain('金奖 1 人')
    // 保存奖牌配置
    await clickButton(w, '保存配置')
    const put = calls.find((c) => c.method === 'PUT' && c.url === '/api/contests/2/medal-config')
    expect(put).toBeTruthy()
    expect((put!.body as { mode: string }).mode).toBe('percent')
  })
})
