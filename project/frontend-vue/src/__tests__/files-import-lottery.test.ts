import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount, type VueWrapper } from '@vue/test-utils'

import ImportDialog from '@/components/registration/ImportDialog.vue'
import LotteryView from '@/views/LotteryView.vue'
import {
  LOTTERY_STORAGE_KEY,
  rehydrateLotteryFromStorage,
  resetLotteryState,
  useLottery,
} from '@/composables/useLottery'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/', component: { template: '<div>home</div>' } },
    { path: '/lottery', component: LotteryView },
  ],
})

const mounted: VueWrapper[] = []

beforeEach(() => {
  resetLotteryState()
})

afterEach(() => {
  for (const w of mounted.splice(0)) w.unmount()
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
  resetLotteryState()
})

describe('报名表从资料管理导入表格', () => {
  it('切换「从资料管理导入」只列出表格文件，点击后解析并进入列映射预览', async () => {
    const csvText = '姓名,学校\n张三,东华大学\n李四,上海交通大学\n'
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input)
      if (url === '/api/files/tree') {
        return new Response(
          JSON.stringify([
            {
              name: '报名资料',
              path: '报名资料',
              is_dir: true,
              size: null,
              children: [
                { name: '外校名单.csv', path: '报名资料/外校名单.csv', is_dir: false, size: 128 },
                { name: '通知.pdf', path: '报名资料/通知.pdf', is_dir: false, size: 4096 },
              ],
            },
            { name: '校内汇总.xlsx', path: '校内汇总.xlsx', is_dir: false, size: 2048 },
          ]),
          { status: 200, headers: { 'Content-Type': 'application/json' } },
        )
      }
      if (url.startsWith('/api/files/download/')) {
        return new Response(csvText, {
          status: 200,
          headers: { 'Content-Type': 'text/csv; charset=utf-8' },
        })
      }
      return new Response('{}', { status: 404 })
    })
    vi.stubGlobal('fetch', fetchMock)

    const w = mount(ImportDialog, {
      props: {
        open: true,
        formId: 1,
        fields: [
          { key: 'name', label: '姓名', type: 'text', required: true },
          { key: 'school', label: '学校', type: 'text', required: false },
        ],
      },
      attachTo: document.body,
    })
    mounted.push(w)
    await flushPromises()

    const fromFilesBtn = [...document.body.querySelectorAll('button')].find((b) =>
      b.textContent?.includes('从资料管理导入'),
    )
    expect(fromFilesBtn).toBeTruthy()
    fromFilesBtn!.click()
    await flushPromises()

    const dialogText = document.body.textContent ?? ''
    expect(dialogText).toContain('外校名单.csv')
    expect(dialogText).toContain('校内汇总.xlsx')
    expect(dialogText).not.toContain('通知.pdf')

    const pickBtn = [...document.body.querySelectorAll('button')].find((b) =>
      b.textContent?.includes('外校名单.csv'),
    )
    expect(pickBtn).toBeTruthy()
    pickBtn!.click()
    await flushPromises()

    expect(document.body.textContent).toContain('列映射')
    expect(document.body.textContent).toContain('已匹配 2/2 个字段')
    expect(document.body.textContent).toContain('共 2 行数据待导入')
  })
})

describe('抽奖记录持久化与页面切换保留', () => {
  it('抽奖后切换页面再切回以及刷新页面，均保留历史记录与已抽名单', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn(async () => new Response(JSON.stringify([]), { status: 200, headers: { 'Content-Type': 'application/json' } })),
    )

    const lottery = useLottery()
    lottery.setSource('manual')
    lottery.setManualText('张三\n李四\n王五')
    lottery.setNames(['张三', '李四', '王五'])
    lottery.setPrizeLabel('一等奖')
    lottery.setDrawCount(1)
    lottery.startDraw()
    lottery.completeDraw()

    expect(lottery.state.results).toHaveLength(1)
    expect(lottery.state.results[0]!.prizeLabel).toBe('一等奖')
    const firstWinner = lottery.state.results[0]!.winners[0]!
    expect(lottery.availableNames.value).toHaveLength(2)

    // 确认已写入 localStorage
    const rawSaved = window.localStorage.getItem(LOTTERY_STORAGE_KEY)
    expect(rawSaved).toBeTruthy()
    expect(rawSaved).toContain(firstWinner)

    // 挂载 LotteryView，验证显示历史记录与定格中奖者
    await router.push('/lottery')
    await router.isReady()
    const w1 = mount(LotteryView, { global: { plugins: [router] }, attachTo: document.body })
    mounted.push(w1)
    await flushPromises()
    expect(w1.text()).toContain('第 1 轮')
    expect(w1.text()).toContain('一等奖')
    expect(w1.text()).toContain(firstWinner)

    // 模拟切走页面再切回（销毁组件 + 从 localStorage 模拟刷新水合 + 重新挂载）
    w1.unmount()
    rehydrateLotteryFromStorage()

    const w2 = mount(LotteryView, { global: { plugins: [router] }, attachTo: document.body })
    mounted.push(w2)
    await flushPromises()
    expect(w2.text()).toContain('第 1 轮')
    expect(w2.text()).toContain('一等奖')
    expect(w2.text()).toContain(firstWinner)
    expect(w2.text()).toContain('可抽 2 人')

    // 撤销上轮可将中奖者放回奖池
    lottery.undoLastRound()
    expect(lottery.state.results).toHaveLength(0)
    expect(lottery.availableNames.value).toHaveLength(3)
  })
})
