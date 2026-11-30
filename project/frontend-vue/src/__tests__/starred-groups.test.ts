import { afterEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'

import SourcesTab from '@/components/registration/SourcesTab.vue'
import MedalConfigPanel from '@/components/contests/scoreboard/MedalConfigPanel.vue'
import ScoreboardTable from '@/components/contests/scoreboard/ScoreboardTable.vue'
import type { RegistrationForm } from '@/types/registration'
import type { ScoreboardData } from '@/types/contest'

const { setGroupStarredMock } = vi.hoisted(() => ({
  setGroupStarredMock: vi.fn(),
}))

vi.mock('@/api/registration', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/registration')>()
  return {
    ...actual,
    setGroupStarred: setGroupStarredMock,
  }
})

afterEach(() => {
  setGroupStarredMock.mockReset()
})

const SAMPLE_FORM: RegistrationForm = {
  id: 1,
  name: '2026 校赛报名表',
  fields: [{ key: 'team_name', label: '队名', type: 'text', required: true }],
  source_groups: {
    校内报名: '正式组',
    外校邀请: '打星组',
    未分组导入: '',
  },
  starred_groups: ['打星组'],
  source_counts: { 校内报名: 20, 外校邀请: 6, 未分组导入: 2 },
  sources: ['校内报名', '外校邀请', '未分组导入'],
  record_count: 28,
  created_at: '2026-10-01T10:00:00',
  updated_at: '2026-10-01T10:00:00',
  frozen: false,
}

describe('组别打星设置与展示', () => {
  it('SourcesTab 按组别渲染打星开关并调用 setGroupStarred', async () => {
    const updated: RegistrationForm = { ...SAMPLE_FORM, starred_groups: ['打星组', '正式组'] }
    setGroupStarredMock.mockResolvedValueOnce(updated)

    const wrapper = mount(SourcesTab, {
      props: { form: SAMPLE_FORM, formId: 1 },
    })

    const buttons = wrapper.findAll('button[aria-pressed]')
    expect(buttons).toHaveLength(2)
    expect(buttons[0]!.text()).toContain('正式组')
    expect(buttons[0]!.attributes('aria-pressed')).toBe('false')
    expect(buttons[1]!.text()).toContain('打星组')
    expect(buttons[1]!.attributes('aria-pressed')).toBe('true')

    await buttons[0]!.trigger('click')
    await flushPromises()

    expect(setGroupStarredMock).toHaveBeenCalledWith(1, { group: '正式组', starred: true })
    expect(wrapper.emitted('updated')?.[0]).toEqual([updated])
  })

  it('SourcesTab 在表单冻结时禁用打星开关', () => {
    const wrapper = mount(SourcesTab, {
      props: { form: { ...SAMPLE_FORM, frozen: true }, formId: 1 },
    })
    const buttons = wrapper.findAll('button[aria-pressed]')
    expect(buttons.length).toBeGreaterThan(0)
    for (const btn of buttons) {
      expect(btn.attributes('disabled')).toBeDefined()
    }
  })

  it('ScoreboardTable 正确渲染打星队的 * 排名与 ★ 打星标记', () => {
    const sb: ScoreboardData = {
      contest_time: '5:00:00',
      state: {},
      medal_config: null,
      problems: [{ id: 'A', label: 'A', name: 'Prob A' }],
      rows: [
        {
          rank: null,
          team_id: 'T_STAR',
          team_name: '外校强队',
          organization: '清华大学',
          num_solved: 5,
          total_time: 210,
          problems: [],
          registration_data: {},
          medal: null,
          group: '打星组',
          starred: true,
        },
        {
          rank: 1,
          team_id: 'T_MAIN',
          team_name: '本校一队',
          organization: '东华大学',
          num_solved: 4,
          total_time: 320,
          problems: [],
          registration_data: {},
          medal: 'gold',
          group: '正式组',
          starred: false,
        },
      ],
    }

    const wrapper = mount(ScoreboardTable, { props: { scoreboard: sb } })
    const rows = wrapper.findAll('tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.find('td').text()).toBe('*')
    expect(rows[0]!.text()).toContain('★ 打星')
    expect(rows[0]!.text()).toContain('打星')
    expect(rows[1]!.find('td').text()).toBe('1')
    expect(rows[1]!.text()).toContain('金奖')
  })

  it('MedalConfigPanel 为打星组显示不可评奖提示而非奖牌配额输入框', () => {
    const wrapper = mount(MedalConfigPanel, {
      props: {
        medalConfig: { mode: 'percent', gold: 10, silver: 20, bronze: 30 },
        isSaving: false,
        medalStats: null,
        contestGroups: ['正式组', '打星组'],
        starredGroups: ['打星组'],
      },
    })

    const rows = wrapper.findAll('tbody tr')
    expect(rows).toHaveLength(2)
    expect(rows[0]!.findAll('input')).toHaveLength(6)
    expect(rows[1]!.findAll('input')).toHaveLength(0)
    expect(rows[1]!.text()).toContain('★ 打星组')
    expect(rows[1]!.text()).toContain('打星组不计正式排名与奖牌')
  })
})
