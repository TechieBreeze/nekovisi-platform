/**
 * 比赛全生命周期前端审计修复回归测试。
 */
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ContestListView from '@/views/ContestListView.vue'
import MedalConfigPanel from '@/components/contests/scoreboard/MedalConfigPanel.vue'
import ScoreboardTab from '@/components/contests/scoreboard/ScoreboardTab.vue'
import type { Contest } from '@/types/contest'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/contests', component: ContestListView },
    { path: '/contests/:contestId', component: { template: '<div />' } },
    { path: '/award/:contestId', component: { template: '<div />' } },
  ],
})

function makeContest(overrides: Partial<Contest> = {}): Contest {
  return {
    id: 10,
    name: '2026 生命周期测试赛',
    prefix: 'lc2026',
    status: 'archived',
    form_id: 1,
    oj_config_id: null,
    oj_contest_id: null,
    oj_warmup_id: null,
    password_length: 8,
    start_time: '2026-10-01T09:00:00+08:00',
    duration: '5:00:00',
    freeze_duration: '1:00:00',
    penalty_time: 0,
    warmup_start_time: null,
    warmup_duration: null,
    is_public: true,
    export_fields: [],
    medal_config: { mode: 'count', gold: 1, silver: 1, bronze: 1 },
    room_ids: [],
    group_mappings: [],
    registration_count: 10,
    assigned_count: 10,
    account_count: 20,
    contest_account_count: 10,
    created_at: '2026-10-01T08:00:00+08:00',
    updated_at: '2026-10-01T15:00:00+08:00',
    ...overrides,
  }
}

beforeEach(() => {
  vi.stubGlobal(
    'fetch',
    vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url.startsWith('/api/contests/10/scoreboard')) {
        return new Response(JSON.stringify({
          rows: [
            {
              rank: 1, team_id: 'T1', team_name: '锦绣队', organization: '东华大学',
              num_solved: 3, total_time: 120, problems: [], registration_data: {},
              medal: 'gold', group: '正式组',
            },
          ],
          problems: [{ id: 'A', label: 'A', name: 'Alpha', color: '#e11d48' }],
          contest_time: '5:00:00',
          state: { finalized: '2026-10-01T14:00:00+08:00' },
          medal_config: { mode: 'count', gold: 1, silver: 1, bronze: 1 },
          groups: ['正式组'],
          source: 'archived',
        }), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.startsWith('/api/rollcall/slots')) {
        return new Response(JSON.stringify([
          { slot: 1, occupied: false, contest_id: null, contest_name: null, saved_at: null, team_count: 0, problem_count: 0, pending_count: 0, freeze_enabled: false },
        ]), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.startsWith('/api/contests/')) {
        return new Response(JSON.stringify([
          { id: 10, name: '2026 归档赛', status: 'archived', form_name: '测试报名', registration_count: 5, created_at: '2026-10-01T08:00:00' },
          { id: 11, name: '2026 归档中赛', status: 'archiving', form_name: '测试报名', registration_count: 5, created_at: '2026-10-01T09:00:00' },
        ]), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      if (url.startsWith('/api/registrations/forms')) {
        return new Response(JSON.stringify([]), { status: 200, headers: { 'Content-Type': 'application/json' } })
      }
      return new Response(JSON.stringify({}), { status: 200, headers: { 'Content-Type': 'application/json' } })
    }),
  )
})

afterEach(() => {
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
})

describe('生命周期前端审计修复回归', () => {
  it('ContestListView 删除确认弹窗正确插值比赛名称（不再出现字面量 {{ deleteTarget?.name }}），且筛选条含归档中', async () => {
    await router.push('/contests')
    await router.isReady()
    const w = mount(ContestListView, { global: { plugins: [router] }, attachTo: document.body })
    await flushPromises()

    expect(w.text()).toContain('归档中')
    const delBtn = w.findAll('button').find((b) => b.attributes('aria-label')?.includes('2026 归档赛'))
    expect(delBtn).toBeTruthy()
    await delBtn!.trigger('click')
    await flushPromises()

    const bodyText = document.body.textContent || ''
    expect(bodyText).toContain('删除比赛「2026 归档赛」？')
    expect(bodyText).not.toContain('{{ deleteTarget')
    w.unmount()
  })

  it('MedalConfigPanel 的 hasGroups 对异步传入的 contestGroups 保持响应式', async () => {
    const w = mount(MedalConfigPanel, {
      props: {
        medalConfig: { mode: 'count', gold: 1, silver: 2, bronze: 3 },
        isSaving: false,
        medalStats: null,
        contestGroups: [],
      },
    })
    expect(w.text()).toContain('金奖 (人)')
    expect(w.text()).not.toContain('正式组')

    await w.setProps({ contestGroups: ['正式组', '新生组'] })
    await flushPromises()
    expect(w.text()).toContain('正式组')
    expect(w.text()).toContain('新生组')
    w.unmount()
  })

  it('ScoreboardTab 对已归档比赛自动拉取归档终榜并展示队伍与分组标签', async () => {
    await router.push('/contests/10')
    await router.isReady()
    const w = mount(ScoreboardTab, {
      props: { contestId: 10, contest: makeContest({ status: 'archived' }) },
      global: { plugins: [router] },
      attachTo: document.body,
    })
    await flushPromises()

    const t = w.text()
    expect(t).toContain('已归档终榜（离线档案）')
    expect(t).toContain('已归档，奖牌配置只读')
    expect(t).toContain('锦绣队')
    expect(t).toContain('正式组')
    expect(t).toContain('滚榜快照')
    w.unmount()
  })
})
