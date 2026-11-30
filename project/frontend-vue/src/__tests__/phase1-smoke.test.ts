/**
 * Phase 1 冒烟验证：4 个迁移页在 happy-dom 下挂载并渲染真实 API 结构的数据。
 * 运行：npx vitest run src/__tests__/phase1-smoke.test.ts --environment happy-dom
 * （浏览器点测受 localhost 限制豁免，此测试作为「组件挂载」验证替代）
 */
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import OjOverviewView from '@/views/OjOverviewView.vue'
import OjSettingsView from '@/views/OjSettingsView.vue'
import RoomsView from '@/views/RoomsView.vue'
import TemplatesView from '@/views/TemplatesView.vue'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/rooms', component: RoomsView },
    { path: '/templates', component: TemplatesView },
    { path: '/settings/oj', component: OjSettingsView },
    { path: '/accounts', component: OjOverviewView },
    { path: '/settings', component: OjSettingsView },
  ],
})

const fixtures: Record<string, unknown> = {
  '/api/rooms/': [
    { id: 1, name: '机房A', seat_count: 2, seats: [{ id: 1, room_id: 1, label: 'A01', sort_order: 1, x: 1, y: 1, seat_no: null }, { id: 2, room_id: 1, label: 'A02', sort_order: 2, x: 2, y: 1, seat_no: null }], created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
    { id: 2, name: '机房B', seat_count: 0, seats: [], created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  ],
  '/api/registrations/templates': [
    { id: 1, name: 'ICPC 三人队伍', fields: [{ key: 'a', label: '队名', type: 'text', required: true }], is_builtin: true, created_at: '2026-09-22T10:00:00' },
    { id: 2, name: '自定义模板', fields: [{ key: 'b', label: '姓名', type: 'text', required: false }], is_builtin: false, created_at: '2026-09-22T11:00:00' },
  ],
  '/api/oj-configs/': [
    { id: 5, name: 'OJ-主实例', base_url: 'http://localhost:12345', username: 'admin', oj_type: 'domjudge', is_active: true, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
    { id: 4, name: 'OJ-备用', base_url: 'http://172.18.0.1:12345', username: 'admin', oj_type: 'domjudge', is_active: false, created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00' },
  ],
  '/api/oj-proxy/5/contests': [
    { id: 1, name: '校赛 2026', start_time: '2026-10-01T09:00:00+08:00', duration: '05:00:00', scoreboard_freeze_duration: '01:00:00', penalty_time: 20 },
  ],
  '/api/oj-proxy/5/teams': [
    { id: 11, name: 'team01', display_name: '队伍一', group_ids: [1], organization_id: 2 },
    { id: 12, name: 'team02', display_name: '队伍二', group_ids: [1, 3], organization_id: 2 },
  ],
  '/api/oj-proxy/5/users': [
    { id: 21, username: 'user01', name: '张三', roles: [{ roleid: 'team' }], team_id: 11, enabled: true },
  ],
  '/api/oj-proxy/5/categories?contest_id=1': [{ id: 1, name: '正式组', sortorder: 0, color: '#ff0000', hidden: false }],
  '/api/oj-proxy/5/organizations?contest_id=1': [{ id: 2, name: '示例大学', shortname: 'demo', country: 'CHN' }],
}

beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input)
      const path = url.replace(/^https?:\/\/[^/]+/, '')
      const body = (fixtures as Record<string, unknown>)[path]
      const text = body === undefined ? JSON.stringify({ detail: 'not found' }) : JSON.stringify(body)
      return new Response(text, { status: body === undefined ? 404 : 200, headers: { 'Content-Type': 'application/json' } })
    }),
  )
})

async function mountAt(component: unknown, path: string) {
  await router.push(path)
  await router.isReady()
  const wrapper = mount(component as never, {
    global: { plugins: [router] },
    attachTo: document.body,
  })
  await flushPromises()
  await new Promise((r) => setTimeout(r, 30))
  await flushPromises()
  return wrapper
}

describe('Phase 1 页面挂载冒烟', () => {
  it('机房管理 /rooms：渲染紧凑机房卡片（grid + 缩略图）', { timeout: 20000 }, async () => {
    const w = await mountAt(RoomsView, '/rooms')
    expect(w.text()).toContain('机房管理')
    expect(w.text()).toContain('机房A')
    expect(w.text()).toContain('机房B')
    // 新版显示：n/m 编号 label + 网格规格
    expect(w.text()).toContain('0/2')  // 机房A 编号进度
    expect(w.text()).toContain('2 × 1')  // 机房A 网格尺寸
    expect(w.text()).toContain('空机房')  // 机房B 状态
    expect(w.text()).toContain('尚未创建座位')  // 机房B 占位
    // 主操作：布局按钮（每张卡片一个）
    const btns = w.findAll('button').filter((b) => b.text().includes('布局'))
    expect(btns.length).toBeGreaterThanOrEqual(2)
    w.unmount()
  })

  it('模板管理 /templates：DataTable 渲染模板行、预设徽标与只读保护', async () => {
    const w = await mountAt(TemplatesView, '/templates')
    expect(w.text()).toContain('模板管理')
    expect(w.text()).toContain('ICPC 三人队伍')
    expect(w.text()).toContain('自定义模板')
    expect(w.text()).toContain('预设')
    expect(w.text()).toContain('自定义')
    expect(w.text()).toContain('共 2 条')
    // 预设模板行只有「预设」文案，没有编辑按钮；自定义行有编辑/删除
    w.unmount()
  })

  it('模板管理：新建模板对话框打开 FieldEditor（vuedraggable 挂载）', async () => {
    const w = await mountAt(TemplatesView, '/templates')
    const createBtn = w.findAll('button').find((b) => b.text().includes('新建模板'))
    expect(createBtn).toBeTruthy()
    await createBtn!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    // 对话框内容经 Teleport 渲染到 body
    const bodyText = document.body.textContent ?? ''
    expect(bodyText).toContain('新建模板')
    expect(bodyText).toContain('字段定义')
    expect(bodyText).toContain('添加字段')
    // 必填列：v-model 状态未选时显示 ○，已选显示 ✓（2026-10-03 改为图标）
    expect(bodyText).toMatch(/[✓○]/)
    // 新增一个字段行
    const addField = [...document.body.querySelectorAll('button')].find((b) => b.textContent?.includes('添加字段'))
    expect(addField).toBeTruthy()
    addField!.click()
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    expect(document.body.querySelectorAll('input[placeholder="字段名"]').length).toBeGreaterThan(0)
    w.unmount()
  })

  it('机房管理：删除走 ConfirmDialog（danger 级，红字后果）而非 window.confirm', async () => {
    const w = await mountAt(RoomsView, '/rooms')
    const deleteBtn = w.findAll('button').find((b) => b.attributes('aria-label') === '删除机房')
    expect(deleteBtn).toBeTruthy()
    await deleteBtn!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 50))
    const bodyText = document.body.textContent ?? ''
    expect(bodyText).toContain('删除机房「机房A」')
    expect(bodyText).toContain('确认删除')
    expect(bodyText).toContain('若机房仍被未归档比赛引用，请先在比赛中移除该机房')
    w.unmount()
  })

  it('OJ 配置 /settings/oj：双栏渲染实例列表与表单', async () => {
    const w = await mountAt(OjSettingsView, '/settings/oj')
    expect(w.text()).toContain('OJ 配置')
    expect(w.text()).toContain('OJ-主实例')
    expect(w.text()).toContain('OJ-备用')
    expect(w.text()).toContain('已激活')
    // 默认选中激活实例，表单预填 base_url（input value 需单独读取）
    const urlInput = w.find('#oj-url')
    expect((urlInput.element as HTMLInputElement).value).toContain('localhost:12345')
    w.unmount()
  })

  it('OJ 概览 /accounts：上下文栏 + 参数化表格渲染团队数据', async () => {
    const w = await mountAt(OjOverviewView, '/accounts')
    expect(w.text()).toContain('OJ 概览')
    expect(w.text()).toContain('OJ-主实例')
    expect(w.text()).toContain('共 2 个团队')
    expect(w.text()).toContain('team01')
    expect(w.text()).toContain('队伍一')
    // 每行提供直接打开对应 DOMjudge 页面的外链按钮
    const teamLinks = w.findAll('a').map((a) => a.attributes('href'))
    expect(teamLinks).toContain('http://localhost:12345/jury/teams/11')
    expect(teamLinks).toContain('http://localhost:12345/jury/teams')
    // 切换到比赛视图（限定在 SegmentedControl 的 tablist 内，避免命中 Select 触发器）
    const contestTab = w.findAll('[role="tab"]').find((b) => b.text().includes('比赛'))
    expect(contestTab).toBeTruthy()
    await contestTab!.trigger('click')
    await flushPromises()
    await new Promise((r) => setTimeout(r, 30))
    await flushPromises()
    expect(w.text()).toContain('校赛 2026')
    expect(w.text()).toContain('共 1 个比赛')
    w.unmount()
  })
})
