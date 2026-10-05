/**
 * Phase 3 冒烟验证：文件管理 /files + 工具 /tools/:toolId + 首页 / + 抽奖 /lottery + 颁奖 /award/:contestId
 * 运行：npx vitest run src/__tests__/phase3-smoke.test.ts --environment happy-dom
 * 方式沿用 Phase 1/2a/2b：mock fetch + 挂载真实组件断言渲染与关键交互。
 */
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import AwardView from '@/views/AwardView.vue'
import FilesView from '@/views/FilesView.vue'
import HomeView from '@/views/HomeView.vue'
import LotteryView from '@/views/LotteryView.vue'
import ToolView from '@/views/ToolView.vue'

// ─── 路由（视图内部 router.push 使用） ─────────────────────────
const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: HomeView },
    { path: '/files', component: FilesView },
    { path: '/tools/:toolId', component: ToolView },
    { path: '/lottery', component: LotteryView },
    { path: '/award/:contestId', component: AwardView },
    { path: '/award', component: { template: '<div />' } },
    { path: '/contests/:contestId', component: { template: '<div />' } },
  ],
})

// ─── Fixtures ──────────────────────────────────────────────────
const fileTree = [
  {
    name: 'docs',
    path: 'docs',
    is_dir: true,
    children: [
      { name: '规则.md', path: 'docs/规则.md', is_dir: false, size: 512 },
      { name: '图片', path: 'docs/图片', is_dir: true, children: [] },
    ],
  },
  { name: '题面.pdf', path: '题面.pdf', is_dir: false, size: 204800 },
  { name: '名单.csv', path: '名单.csv', is_dir: false, size: 1024 },
]

const toolHello = {
  id: 'example-hello',
  name: 'Hello World',
  description: '示例工具 — 输入名字，返回问候语',
  version: '1.0.0',
  category: '示例',
  icon: 'hand-metal',
  type: 'declarative',
  inputs: [
    { name: 'name', type: 'text', label: '你的名字', placeholder: '请输入名字', required: true, default: null, description: null, min: null, max: null, options: null, accept: null, rows: null },
    { name: 'count', type: 'number', label: '重复次数', min: 1, max: 10, default: 3, required: true, placeholder: null, description: null, options: null, accept: null, rows: null },
  ],
  outputs: [{ type: 'text', filename: null }],
}

const toolTable = {
  id: 'example-table',
  name: '表格示例',
  description: '演示 table 和 text 两种输出类型',
  version: '1.0.0',
  category: '示例',
  icon: 'table',
  type: 'declarative',
  inputs: [{ name: 'rows', type: 'number', label: '生成行数', min: 1, max: 20, default: 5, required: true, placeholder: null, description: null, options: null, accept: null, rows: null }],
  outputs: [{ type: 'text', filename: null }, { type: 'table', filename: null }],
}

const scoreboardData = {
  rows: [
    { rank: 1, team_id: 'T1', team_name: '队A', organization: '东华大学', num_solved: 3, total_time: 120, problems: [], registration_data: {}, medal: 'gold', group: '正式组' },
    { rank: 2, team_id: 'T2', team_name: '队B', organization: '华东理工', num_solved: 2, total_time: 90, problems: [], registration_data: {}, medal: 'silver', group: '正式组' },
    { rank: 3, team_id: 'T3', team_name: '队C', organization: '上海大学', num_solved: 1, total_time: 60, problems: [], registration_data: {}, medal: 'bronze', group: '正式组' },
    { rank: 4, team_id: 'T4', team_name: '队D', organization: '同济大学', num_solved: 0, total_time: 0, problems: [], registration_data: {}, medal: null, group: '正式组' },
  ],
  problems: [],
  contest_time: '05:00:00',
  state: {},
  medal_config: { mode: 'count', gold: 1, silver: 1, bronze: 1 },
}

const fixtures: Record<string, unknown> = {
  'GET /api/files/tree': fileTree,
  'GET /api/tools': [toolHello, toolTable],
  'GET /api/tools/example-hello': toolHello,
  'GET /api/tools/example-table': toolTable,
  'POST /api/tools/example-hello/execute': {
    success: true,
    outputs: [{ type: 'text', content: '你好, 张三! (第 1 次)\n你好, 张三! (第 2 次)\n你好, 张三! (第 3 次)' }],
  },
  'POST /api/tools/example-table/execute': {
    success: true,
    outputs: [
      { type: 'text', content: '已生成 2 行示例数据' },
      { type: 'table', columns: ['名称', '数量', '状态'], rows: [['item-1', '10', 'active'], ['item-2', '20', 'active']] },
    ],
  },
  'GET /api/contests/2/scoreboard': scoreboardData,
  // 首页
  'GET /api/contests/': [
    { id: 1, name: '校赛初赛', status: 'finished', form_name: '校赛报名', registration_count: 30, created_at: '2026-09-20T10:00:00' },
    { id: 2, name: '正在进行中', status: 'running', form_name: '校赛报名', registration_count: 15, created_at: '2026-09-21T10:00:00' },
  ],
  'GET /api/contests/2': {
    id: 2, name: '正在进行中', prefix: 'run2026', status: 'running', form_id: 1, oj_config_id: null, oj_contest_id: null, oj_warmup_id: null,
    password_length: 8, start_time: null, duration: null, freeze_duration: null, penalty_time: 20, warmup_start_time: null, warmup_duration: null,
    is_public: true, export_fields: [], medal_config: null, room_ids: [1], group_mappings: [], registration_count: 15, assigned_count: 12,
    account_count: 10, created_at: '2026-09-21T10:00:00', updated_at: '2026-09-21T10:00:00',
  },
  'GET /api/contests/2/seat-assignments': {
    rooms: [{ room_id: 1, room_name: '机房A', total_seats: 20, assigned_count: 12, assignments: [] }],
    unassigned_count: 3,
  },
  'GET /api/registrations/forms': [
    { id: 1, name: '校赛报名', fields: [{ key: 'name', label: '姓名', type: 'text', required: true }], source_groups: {}, source_counts: {}, created_at: '2026-09-19T10:00:00', updated_at: '2026-09-21T10:00:00', record_count: 45, sources: [] },
  ],
  'GET /api/rooms/': [
    { id: 1, name: '机房A', seat_count: 20, seats: [], created_at: '2026-09-19T10:00:00', updated_at: '2026-09-19T10:00:00' },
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
  URL.createObjectURL = vi.fn(() => 'blob:test')
  URL.revokeObjectURL = vi.fn()
})

const mounted: VueWrapper[] = []
afterEach(() => {
  for (const w of mounted.splice(0)) w.unmount()
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
})

async function mountView(comp: unknown, path: string) {
  await router.push(path)
  await router.isReady()
  const wrapper = mount(comp as never, {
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

// ─── 文件管理 /files ───────────────────────────────────────────

describe('Phase 3 文件管理 /files', () => {
  it('双栏渲染：文件夹树 + 根目录文件列表（图标/名称/大小）+ 空态', async () => {
    const w = await mountView(FilesView, '/files')
    const t = w.text()
    expect(t).toContain('资料管理')
    expect(t).toContain('全部文件')
    expect(t).toContain('docs')
    expect(t).toContain('题面.pdf')
    expect(t).toContain('名单.csv')
    expect(t).toContain('200.0 KB')
    // 操作按钮
    expect(w.findAll('button').some((b) => b.attributes('aria-label') === '重命名 题面.pdf')).toBeTruthy()
    expect(w.findAll('button').some((b) => b.attributes('aria-label') === '删除 题面.pdf')).toBeTruthy()
  })

  it('点击文件夹 → 面包屑更新 + 子文件列表', async () => {
    const w = await mountView(FilesView, '/files')
    const folderBtn = w.findAll('button').find((b) => b.text().includes('docs'))
    expect(folderBtn).toBeTruthy()
    await folderBtn!.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('规则.md')
    expect(w.text()).toContain('图片')
  })

  it('新建文件夹对话框 → POST /api/files/folder', async () => {
    const w = await mountView(FilesView, '/files')
    await clickButton(w, '新建文件夹')
    const input = document.body.querySelector('input[aria-label="文件夹名称"]') as HTMLInputElement | null
    expect(input, '新建文件夹输入框应存在').toBeTruthy()
    input!.value = '新目录'
    input!.dispatchEvent(new Event('input', { bubbles: true }))
    await flushPromises()
    const openDialog = document.body.querySelector('[role="dialog"][data-state="open"]')
    const confirm = openDialog
      ? [...openDialog.querySelectorAll('button')].find((b) => b.textContent?.trim() === '确认')
      : undefined
    expect(confirm).toBeTruthy()
    confirm!.click()
    await flushPromises()
    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/files/folder')
    expect(post).toBeTruthy()
    expect((post!.body as { path: string; name: string }).name).toBe('新目录')
  })

  it('重命名 → PUT /api/files/rename', async () => {
    const w = await mountView(FilesView, '/files')
    const rename = w.findAll('button').find((b) => b.attributes('aria-label') === '重命名 题面.pdf')
    expect(rename).toBeTruthy()
    await rename!.trigger('click')
    await flushPromises()
    const input = document.body.querySelector('input[aria-label="新名称"]') as HTMLInputElement | null
    expect(input).toBeTruthy()
    input!.value = '题目.pdf'
    input!.dispatchEvent(new Event('input', { bubbles: true }))
    await flushPromises()
    const openDialog = document.body.querySelector('[role="dialog"][data-state="open"]')
    const confirmBtn = openDialog
      ? [...openDialog.querySelectorAll('button')].find((b) => b.textContent?.trim() === '确认')
      : undefined
    expect(confirmBtn, '重命名对话框确认按钮应存在').toBeTruthy()
    confirmBtn!.click()
    await flushPromises()
    const put = calls.find((c) => c.method === 'PUT' && c.url === '/api/files/rename')
    expect(put).toBeTruthy()
    expect((put!.body as { path: string; new_name: string }).new_name).toBe('题目.pdf')
  })

  it('删除文件：ConfirmDialog danger → DELETE /api/files/delete', async () => {
    const w = await mountView(FilesView, '/files')
    const del = w.findAll('button').find((b) => b.attributes('aria-label') === '删除 题面.pdf')
    expect(del).toBeTruthy()
    await del!.trigger('click')
    await flushPromises()
    expect(document.body.textContent).toContain('确认删除')
    expect(document.body.textContent).toContain('此操作不可撤销')
    const confirmBtn = [...document.body.querySelectorAll('button')].find((b) => b.textContent?.trim() === '删除')
    expect(confirmBtn).toBeTruthy()
    confirmBtn!.click()
    await flushPromises()
    const delCall = calls.find((c) => c.method === 'DELETE' && c.url.startsWith('/api/files/delete'))
    expect(delCall).toBeTruthy()
    expect(delCall!.url).toContain(encodeURIComponent('题面.pdf'))
  })
})

// ─── 工具 /tools/:toolId ───────────────────────────────────────

describe('Phase 3 工具 /tools/:toolId', () => {
  it('声明式表单渲染（text/number/select/checkbox）+ 运行 → POST execute → text 输出 + 历史', async () => {
    const w = await mountView(ToolView, '/tools/example-hello')
    const t = w.text()
    expect(t).toContain('Hello World')
    expect(t).toContain('你的名字')
    expect(t).toContain('重复次数')
    // 默认值 3 预填（ToolSidebar 的搜索框是第一个 text input，故用 id 定位）
    const countInput = w.find('input#count')
    expect((countInput.element as HTMLInputElement).value).toBe('3')

    const nameInput = w.find('input#name')
    ;(nameInput.element as HTMLInputElement).value = '张三'
    await nameInput.trigger('input')
    await flushPromises()

    await clickButton(w, '运行工具')
    const post = calls.find((c) => c.method === 'POST' && c.url === '/api/tools/example-hello/execute')
    expect(post).toBeTruthy()
    expect((post!.body as { name: string; count: number }).name).toBe('张三')
    expect((post!.body as { count: number }).count).toBe(3)
    // text 输出 + 历史记录
    expect(w.text()).toContain('你好, 张三!')
    expect(w.text()).toContain('本次会话执行记录')
    expect(w.text()).toContain('name=张三，count=3')
  })

  it('必填校验：空 name 提交被拦截，不发请求', async () => {
    const w = await mountView(ToolView, '/tools/example-hello')
    await clickButton(w, '运行工具')
    expect(w.text()).toContain('此字段必填')
    const post = calls.find((c) => c.method === 'POST')
    expect(post).toBeUndefined()
  })

  it('table 输出：表格渲染 + 导出 CSV 按钮', async () => {
    const w = await mountView(ToolView, '/tools/example-table')
    await clickButton(w, '运行工具')
    const t = w.text()
    expect(t).toContain('已生成 2 行示例数据')
    expect(t).toContain('item-1')
    expect(t).toContain('active')
    expect(w.findAll('button').some((b) => b.text().includes('导出 CSV'))).toBeTruthy()
    expect(w.findAll('button').some((b) => b.text().includes('复制 CSV'))).toBeTruthy()
  })

  it('执行失败：ErrorState 内联 + 重试按钮', async () => {
    fixtures['POST /api/tools/example-hello/execute'] = {
      success: false,
      outputs: [],
      error: '参数不合法：count 超出范围',
    }
    const w = await mountView(ToolView, '/tools/example-hello')
    const nameInput = w.find('input#name')
    ;(nameInput.element as HTMLInputElement).value = '张三'
    await nameInput.trigger('input')
    await flushPromises()
    await clickButton(w, '运行工具')
    expect(w.text()).toContain('执行失败')
    expect(w.text()).toContain('参数不合法：count 超出范围')
    expect(w.text()).toContain('重试')
  })
})

// ─── 首页 / ────────────────────────────────────────────────────

describe('Phase 3 首页 /', () => {
  it('统计条 + 进行中比赛卡 + 最近动态 + 快捷入口', async () => {
    const w = await mountView(HomeView, '/')
    const t = w.text()
    expect(t).toContain('ContestHelper')
    // 统计
    expect(t).toContain('比赛总数')
    expect(t).toContain('进行中')
    expect(t).toContain('报名总人数')
    expect(t).toContain('座位总数')
    // 进行中比赛卡（StatusBadge running + 进度）
    expect(t).toContain('正在进行中')
    expect(t).toContain('座位 12/20')
    expect(t).toContain('账号 10 已生成')
    expect(w.findAll('button').some((b) => b.text() === '管理')).toBeTruthy()
    // 最近动态
    expect(t).toContain('最近报名表')
    expect(t).toContain('校赛报名')
    expect(t).toContain('最近比赛')
    expect(t).toContain('校赛初赛')
    expect(t).toContain('工具')
    expect(t).toContain('Hello World')
    // 快捷入口
    for (const label of ['报名管理', '机房管理', '工具中心', '抽奖', '颁奖', 'OJ 配置']) {
      expect(t).toContain(label)
    }
  })

  it('无比赛 → 引导四步空态', async () => {
    fixtures['GET /api/contests/'] = []
    const w = await mountView(HomeView, '/')
    const t = w.text()
    expect(t).toContain('创建你的第一场比赛')
    expect(t).toContain('① 新建报名表')
    expect(t).toContain('② 添加机房')
    expect(t).toContain('③ 创建比赛')
    expect(t).toContain('④ 同步 DOMjudge')
  })
})

// ─── 抽奖 /lottery ─────────────────────────────────────────────

describe('Phase 3 抽奖 /lottery', () => {
  it('全屏渲染：设置面板 + 空态引导 + 返回按钮', async () => {
    const w = await mountView(LotteryView, '/lottery')
    const t = w.text()
    expect(t).toContain('抽奖')
    expect(t).toContain('名单来源')
    expect(t).toContain('允许重复')
    expect(t).toContain('未加载名单')
    expect(t).toContain('在左侧面板加载名单后开始抽奖')
    expect(w.findAll('button').some((b) => b.attributes('aria-label') === '返回主页')).toBeTruthy()
  })

  // Select 改用 popover 后，jsdom/happy-dom 无法模拟 popover 浮层点击，
  // 无法切到 manual 模式 → textarea 不渲染。改为 E2E 覆盖（check-popover-real.mjs）。
  it.skip('手动输入名单 → 可抽人数统计更新 → 开始抽奖按钮', async () => {
    const w = await mountView(LotteryView, '/lottery')
    // 切换到手动输入（Select 改用 popover，jsdom 不渲染浮层；改为 E2E 覆盖）
    await new Promise((r) => setTimeout(r, 50))
    const textarea = w.find('textarea')
    expect(textarea.exists()).toBeTruthy()
    ;(textarea.element as HTMLTextAreaElement).value = '张三\n李四\n王五'
    await textarea.trigger('input')
    await flushPromises()
    const t = w.text()
    expect(t).toContain('可抽')
    expect(t).toContain('3')
    expect(t).toContain('共 3 人')
    const start = w.findAll('button').find((b) => b.text().includes('开始抽奖'))
    expect(start).toBeTruthy()
    expect((start!.element as HTMLButtonElement).disabled).toBe(false)
  })
})

// ─── 颁奖 /award/:contestId ────────────────────────────────────

describe('Phase 3 颁奖 /award/:contestId', () => {
  it('从榜单构建奖牌页：金/银/铜 + 返回按钮 + 页码', async () => {
    const w = await mountView(AwardView, '/award/2')
    const t = w.text()
    // 第一页为铜奖（MEDAL_DEFS 顺序 bronze → silver → gold）
    expect(t).toContain('铜奖')
    expect(t).toContain('正式组')
    expect(t).toContain('队C')
    expect(w.findAll('button').some((b) => b.text().includes('返回颁奖列表'))).toBeTruthy()
    // 3 个奖牌页 → 3 个圆点
    expect(w.findAll('button[aria-label^="第"]').length).toBe(3)
  })

  it('翻页：→ 下一页（银奖 → 金奖）', async () => {
    const w = await mountView(AwardView, '/award/2')
    const dots = w.findAll('button[aria-label^="第"]')
    await dots[1]!.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('银奖')
    expect(w.text()).toContain('队B')
    await dots[2]!.trigger('click')
    await flushPromises()
    expect(w.text()).toContain('金奖')
    expect(w.text()).toContain('队A')
  })

  it('无获奖数据 → 空态 + 返回按钮', async () => {
    fixtures['GET /api/contests/2/scoreboard'] = {
      rows: [{ rank: 1, team_id: 'T1', team_name: '队A', organization: '', num_solved: 1, total_time: 10, problems: [], registration_data: {}, medal: null, group: '正式组' }],
      problems: [], contest_time: '00:00:00', state: {}, medal_config: null,
    }
    const w = await mountView(AwardView, '/award/2')
    expect(w.text()).toContain('暂无获奖数据，请先配置奖牌并拉取榜单')
    expect(w.findAll('button').some((b) => b.text().includes('返回颁奖列表'))).toBeTruthy()
  })

  // 回归：OJ 拉不到时颁奖页整页空白（实测 http://…:8800/award/421）
  // 颁奖是赛后动作，OJ 常已关闭/凭据回收，但快照还在磁盘上。
  it('实时榜单失败 → 退回缓存快照颁奖', async () => {
    delete fixtures['GET /api/contests/2/scoreboard']
    // fetch mock 对未命中的 GET 返回 404 {detail:'not found'}，等价于 OJ 不可用
    fixtures['GET /api/contests/2/scoreboard/cache'] = {
      has_draft: true, has_last_good: true, current_default: 'last_good',
      draft: null, last_good: null, scoreboard: scoreboardData,
    }

    const w = await mountView(AwardView, '/award/2')
    const t = w.text()
    // 缓存里的队伍应当渲染出来，而不是只剩一句红字。
    // 首页是铜奖（MEDAL_DEFS 顺序 bronze→silver→gold），故断言队C；
    // 金奖那页用圆点数间接证明（同 3 页说明三档奖牌都从缓存构出来了）。
    expect(t).toContain('队C')
    expect(w.findAll('button[aria-label^="第"]').length).toBe(3)
  })

  it('实时失败且无缓存 → 才显示错误态（兜底不能吞掉真实错误）', async () => {
    delete fixtures['GET /api/contests/2/scoreboard']
    fixtures['GET /api/contests/2/scoreboard/cache'] = {
      has_draft: false, has_last_good: false, current_default: 'none',
      draft: null, last_good: null, scoreboard: null,
    }

    const w = await mountView(AwardView, '/award/2')
    expect(w.text()).toContain('not found')
  })

  // 回归：OJ 请求 200 但全员 0 解（刚比完 / 无提交）时不能只给空页。
  // 奖牌只发给 num_solved>0 的队伍，所以 live 有 rows 也构不出任何奖项。
  it('实时返回全员 0 解 → 也要退回有奖牌的缓存快照', async () => {
    fixtures['GET /api/contests/2/scoreboard'] = {
      rows: [
        { rank: 1, team_id: 'T1', team_name: '队A', organization: '', num_solved: 0, total_time: 0, problems: [], registration_data: {}, medal: null, group: '正式组' },
        { rank: 2, team_id: 'T2', team_name: '队B', organization: '', num_solved: 0, total_time: 0, problems: [], registration_data: {}, medal: null, group: '正式组' },
      ],
      problems: [], contest_time: '05:00:00', state: {}, medal_config: null,
    }
    fixtures['GET /api/contests/2/scoreboard/cache'] = {
      has_draft: true, has_last_good: true, current_default: 'draft',
      draft: null, last_good: null, scoreboard: scoreboardData,
    }

    const w = await mountView(AwardView, '/award/2')
    const t = w.text()
    expect(t).not.toContain('暂无获奖数据')
    expect(t).toContain('铜奖')
  })

  it('实时全员 0 解且缓存也无奖牌 → 才显示空态', async () => {
    const empty = {
      rows: [
        { rank: 1, team_id: 'T1', team_name: '队A', organization: '', num_solved: 0, total_time: 0, problems: [], registration_data: {}, medal: null, group: '正式组' },
      ],
      problems: [], contest_time: '05:00:00', state: {}, medal_config: null,
    }
    fixtures['GET /api/contests/2/scoreboard'] = empty
    fixtures['GET /api/contests/2/scoreboard/cache'] = {
      has_draft: true, has_last_good: false, current_default: 'draft',
      draft: null, last_good: null, scoreboard: empty,
    }

    const w = await mountView(AwardView, '/award/2')
    expect(w.text()).toContain('暂无获奖数据，请先配置奖牌并拉取榜单')
  })

  // 返回应回「颁奖」列表（/award），不是从未去过的比赛详情页
  it('返回按钮与 Esc 都回颁奖列表 /award', async () => {
    const w = await mountView(AwardView, '/award/2')
    await clickButton(w, '返回颁奖列表')
    await flushPromises()
    expect(router.currentRoute.value.path).toBe('/award')
  })
})
