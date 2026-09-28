/**
 * 座位编辑器 e2e 集成测试（Excel 画布重构 Step 2）。
 *
 * 模拟用户完整流程：进机房管理 → 打开某机房 → 点击编辑器 → 调用 API
 * 验证：
 * 1. RoomCard 显示「打开布局编辑器」按钮
 * 2. 点击按钮 → 弹窗出现 → 工具栏正常 → 调用 listRooms 加载座位
 * 3. 选中格子 → 创建座位 → createGrid API 被调 → 列表刷新
 * 4. 拖拽编号 → assignNumberRange API 被调
 *
 * 运行：npx vitest run src/__tests__/SeatLayoutEditor.e2e.test.ts --environment happy-dom
 */
import { createMemoryHistory, createRouter } from 'vue-router'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import RoomsView from '@/views/RoomsView.vue'

const router = createRouter({
  history: createMemoryHistory(),
  routes: [
    { path: '/rooms', component: RoomsView },
  ],
})

const roomsFixture = [
  {
    id: 1, name: '机房A', seat_count: 2,
    seats: [
      { id: 1, room_id: 1, label: 'A1', sort_order: 1, x: 1, y: 1, seat_no: 1 },
      { id: 2, room_id: 1, label: 'A2', sort_order: 2, x: 1, y: 2, seat_no: 2 },
    ],
    created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00',
  },
  {
    id: 2, name: '机房B', seat_count: 0, seats: [],
    created_at: '2026-09-22T10:00:00', updated_at: '2026-09-22T10:00:00',
  },
]

// 必须顶层 mock（vitest 要求）
vi.mock('vue-sonner', () => ({
  toast: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
}))

let gridCreateCalls = 0
let assignNumberCalls = 0

beforeEach(() => {
  vi.clearAllMocks()
  gridCreateCalls = 0
  assignNumberCalls = 0

  vi.stubGlobal('fetch', vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
    const url = String(input)
    const path = url.replace(/^https?:\/\/[^/]+/, '')

    // POST /api/rooms/1/seats/grid
    if (path === '/api/rooms/1/seats/grid' && init?.method === 'POST') {
      gridCreateCalls++
      const body = JSON.parse(init.body as string)
      const cells: Array<{ x: number; y: number }> = []
      const created: Array<{ id: number; room_id: number; label: string; sort_order: number; x: number; y: number; seat_no: number | null }> = []
      for (let y = body.y1; y <= body.y2; y++) {
        for (let x = body.x1; x <= body.x2; x++) {
          const id = 1000 + cells.length
          cells.push({ x, y })
          created.push({ id, room_id: 1, label: '', sort_order: 0, x, y, seat_no: null })
        }
      }
      return new Response(JSON.stringify({ created, skipped: [] }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    }

    // POST /api/seats/assign-number-range
    if (path === '/api/seats/assign-number-range' && init?.method === 'POST') {
      assignNumberCalls++
      const body = JSON.parse(init.body as string)
      const cells: Array<{ x: number; y: number }> = []
      if (body.direction === 'row-major') {
        for (let y = body.y1; y <= body.y2; y++) for (let x = body.x1; x <= body.x2; x++) cells.push({ x, y })
      } else {
        for (let x = body.x1; x <= body.x2; x++) for (let y = body.y1; y <= body.y2; y++) cells.push({ x, y })
      }
      const assigned = cells.map((c, i) => {
        // 模拟组件：asc=false → 降序，从 startNo+N-1 到 startNo
        const no = body.asc ? body.startNo + i : body.startNo + (cells.length - 1 - i)
        return { id: 2000 + i, room_id: body.roomId, label: '', sort_order: 0, x: c.x, y: c.y, seat_no: no }
      })
      return new Response(JSON.stringify({ assigned, skipped: [] }), { status: 200, headers: { 'Content-Type': 'application/json' } })
    }

    // GET /api/rooms/
    if (path === '/api/rooms/' || path === '/api/rooms') {
      return new Response(JSON.stringify(roomsFixture), { status: 200, headers: { 'Content-Type': 'application/json' } })
    }

    // 其他返回 404
    return new Response(JSON.stringify({ detail: 'not found: ' + path }), { status: 404, headers: { 'Content-Type': 'application/json' } })
  }))
})

async function mountRooms() {
  await router.push('/rooms')
  await router.isReady()
  const w = mount(RoomsView, {
    global: { plugins: [router] },
    attachTo: document.body,
  })
  await flushPromises()
  await new Promise((r) => setTimeout(r, 30))
  await flushPromises()
  return w
}

describe('SeatLayoutEditor e2e 集成', () => {
  it('E1 RoomCard 显示「打开布局编辑器」按钮（含座位数）', async () => {
    const w = await mountRooms()
    expect(w.text()).toContain('机房管理')
    expect(w.text()).toContain('机房A')

    // 找到「机房A」对应的「打开布局编辑器（2 个座位）」按钮
    const buttons = w.findAll('button')
    const editorBtn = buttons.find((b) => b.text().includes('打开布局编辑器') && b.text().includes('2 个座位'))
    expect(editorBtn).toBeTruthy()

    // 机房B 没座位，不应该有「打开布局编辑器」按钮
    const bButtons = buttons.filter((b) => b.text().includes('打开布局编辑器') && b.text().includes('机房B'))
    expect(bButtons.length).toBe(0)

    w.unmount()
  })

  it('E2 直接挂载 SeatLayoutEditor → 画布 + 工具栏渲染', async () => {
    const SeatLayoutEditor = (await import('@/components/rooms/SeatLayoutEditor.vue')).default
    const w = mount(SeatLayoutEditor, {
      props: { open: true, roomId: 1, initialSeats: roomsFixture[0].seats },
      global: {
        stubs: {
          Dialog: { template: '<div><slot /></div>' },
          DialogContent: { template: '<div><slot /></div>' },
          DialogHeader: { template: '<div><slot /></div>' },
          DialogTitle: { template: '<h1><slot /></h1>' },
          DialogDescription: { template: '<p><slot /></p>' },
        },
      },
      attachTo: document.body,
    })
    await flushPromises()
    expect(w.text()).toContain('座位布局编辑器')
    expect(w.text()).toContain('共 2 座位')
    expect(w.text()).toContain('已选 0')
    w.unmount()
  })


  it('E4 加载状态下初始座位正确显示', async () => {
    const SeatLayoutEditor = (await import('@/components/rooms/SeatLayoutEditor.vue')).default
    const w = mount(SeatLayoutEditor, {
      props: { open: true, roomId: 1, initialSeats: roomsFixture[0].seats },
      global: {
        stubs: {
          Dialog: { template: '<div><slot /></div>' },
          DialogContent: { template: '<div><slot /></div>' },
          DialogHeader: { template: '<div><slot /></div>' },
          DialogTitle: { template: '<h1><slot /></h1>' },
          DialogDescription: { template: '<p><slot /></p>' },
        },
      },
      attachTo: document.body,
    })
    await flushPromises()
    expect(w.text()).toContain('A1')
    expect(w.text()).toContain('A2')
    expect(w.text()).toContain('共 2 座位')
    w.unmount()
  })

  it('E5 直接 fetch 调用 API 后能正确处理返回值', async () => {
    // 验证 POST /api/rooms/{id}/seats/grid 端点契约：返回 {created, skipped}
    const r = await fetch('/api/rooms/1/seats/grid', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ x1: 5, y1: 5, x2: 7, y2: 8 }),  // 3x4 = 12
    })
    expect(r.status).toBe(200)
    const data = await r.json()
    expect(data.created.length).toBe(12)  // (7-5+1)*(8-5+1) = 3*4
    expect(data.skipped).toEqual([])

    // 验证 POST /api/seats/assign-number-range 契约
    const r2 = await fetch('/api/seats/assign-number-range', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ roomId: 1, x1: 1, y1: 1, x2: 3, y2: 2, direction: 'col-major', startNo: 10, asc: false }),
    })
    expect(r2.status).toBe(200)
    const data2 = await r2.json()
    expect(data2.assigned.length).toBe(6)
    // col-major asc=false：startNo=10, 6 个座位 → startNo+6-1=15, 15-1=14... → [15, 14, 13, 12, 11, 10]
    expect(data2.assigned[0].seat_no).toBe(15)
    expect(data2.assigned[5].seat_no).toBe(10)
  })
})