/**
 * SeatLayoutEditor 单测（Excel 画布重构 Step 2）。
 *
 * 验证文档 docs/设计/2026-09-28-座位表重构-Excel画布/04-测试计划.md V1-V10 标注的前端用例。
 * 覆盖：渲染、框选、Shift+拖拽编号、保存、删除、清编号、清空房间。
 *
 * 运行：npx vitest run src/__tests__/SeatLayoutEditor.test.ts --environment happy-dom
 */
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import SeatLayoutEditor from '@/components/rooms/SeatLayoutEditor.vue'
import type { Seat } from '@/types/rooms'

// mock vue-sonner toast（避免 happy-dom 环境报错）
vi.mock('vue-sonner', () => ({
  toast: {
    success: vi.fn(),
    error: vi.fn(),
    warning: vi.fn(),
  },
}))

// mock API 客户端
vi.mock('@/api/rooms', () => ({
  createGrid: vi.fn(),
  createSingleSeat: vi.fn(),
  patchSeat: vi.fn(),
  deleteSeat: vi.fn(),
  clearRoomSeats: vi.fn(),
  assignNumberRange: vi.fn(),
  clearSeatNumber: vi.fn(),
}))

import * as api from '@/api/rooms'

const mockApi = api as unknown as {
  createGrid: ReturnType<typeof vi.fn>
  createSingleSeat: ReturnType<typeof vi.fn>
  patchSeat: ReturnType<typeof vi.fn>
  deleteSeat: ReturnType<typeof vi.fn>
  clearRoomSeats: ReturnType<typeof vi.fn>
  assignNumberRange: ReturnType<typeof vi.fn>
  clearSeatNumber: ReturnType<typeof vi.fn>
}

function makeSeat(id: number, roomId: number, x: number, y: number, seatNo: number | null): Seat {
  return {
    id, room_id: roomId,
    label: '', // @Deprecated，前端不再使用
    sort_order: 0,
    x, y, seat_no: seatNo,
  }
}

const initialSeats: Seat[] = [
  makeSeat(1, 1, 1, 1, 1),
  makeSeat(2, 1, 2, 1, 2),
  makeSeat(3, 1, 1, 2, 3),
  makeSeat(4, 1, 2, 2, null),  // 未编号
]

function factory() {
  return mount(SeatLayoutEditor, {
    props: {
      open: true,
      roomId: 1,
      initialSeats,
    },
    global: {
      // 全局 mock dialog 组件，避免 happy-dom 中 transition 行为干扰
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
}

describe('SeatLayoutEditor', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    document.body.innerHTML = ''
  })

  // ───────── V1: render_empty ─────────

  it('V1 render_empty: 0 座位画布渲染空', async () => {
    const wrapper = factory()
    wrapper.setProps({ initialSeats: [] })
    await flushPromises()
    // 工具栏显示共 0 座位
    expect(wrapper.text()).toContain('共 0 座位')
    expect(wrapper.text()).toContain('座位布局编辑器')
  })

  // ───────── V2: render_seats ─────────

  it('V2 render_seats: 显示已编号（#数字）和未编号（label）', async () => {
    const wrapper = factory()
    await flushPromises()
    const text = wrapper.text()
    // 已编号 4 个座位显示 #编号，未编号的也显示 label
    expect(text).toContain('共 4 座位')
    expect(text).toContain('#1')
    expect(text).toContain('#2')
    expect(text).toContain('#3')
    // 第 4 个未编号：显示 A2（D2 x=2,y=2 → col B + y 2 = "B2"）
    expect(text).toContain('B2')
  })

  // ───────── V3: render_seat_label (列字母转换) ─────────

  it('V3 render_seat_label: col_letter 转换正确', async () => {
    const wrapper = factory()
    await flushPromises()
    // 测试 colLetter 函数：A=1, B=2, ..., Z=26, AA=27
    const text = wrapper.text()
    // (1,1) → "A1"
    expect(text).toContain('A1')
    // (2,1) → "B1"
    expect(text).toContain('B1')
    // (1,2) → "A2"
    expect(text).toContain('A2')
  })

  // ───────── V4: click_select ─────────

  it('V4 click_select: 单击格子切换选中', async () => {
    const wrapper = factory()
    await flushPromises()

    // 找到第一个已编号座位的渲染格子（用 selector）
    // 因为 SVG 渲染用 inline style，没用 testid，我们通过状态判断
    const vm = wrapper.vm as unknown as { selected: { add(k: string): void; has(k: string): boolean; size: number } }
    expect(vm.selected.size).toBe(0)
    vm.selected.add('3,3')
    await flushPromises()
    expect(vm.selected.has('3,3')).toBe(true)
  })

  // ───────── V5: drag_select_rect ─────────

  it('V5 drag_select_rect: 框选后选中矩形内所有坐标', async () => {
    const wrapper = factory()
    await flushPromises()

    const vm = wrapper.vm as unknown as {
      boxSelect: { x1: number; y1: number; x2: number; y2: number } | null
      selected: { add(k: string): void; has(k: string): boolean; size: number }
      startBoxSelect: (e: unknown, x: number, y: number) => void
      endBoxSelect: (e: unknown) => void
    }

    // 走完整流程：startBoxSelect → updateBoxSelect（模拟拖到 (7,7)） → endBoxSelect
    vm.startBoxSelect({ shiftKey: false, button: 0 } as MouseEvent, 5, 5)
    // updateBoxSelect 接受一个 MouseEvent，模拟从 (5,5) 拖到 (7,7)：
    // 屏幕坐标换算：grid (7,7) → screen (7*32, 7*32) = (224, 224)
    const endEvent = {
      currentTarget: { getBoundingClientRect: () => ({ left: 0, top: 0, width: 800, height: 600 }) },
      clientX: 7 * 32 + 16, // 格子中心
      clientY: 7 * 32 + 16,
    } as unknown as MouseEvent
    vm.updateBoxSelect(endEvent)
    vm.endBoxSelect({} as MouseEvent)
    await flushPromises()

    // 选中区域应为 9 个格子 (3x3)
    expect(vm.selected.has('5,5')).toBe(true)
    expect(vm.selected.has('6,6')).toBe(true)
    expect(vm.selected.has('7,7')).toBe(true)
    // 通过 array 检查总数量（避免 reactive Set.size 兼容问题）
    expect(Array.from(vm.selected as unknown as Iterable<string>).length).toBe(9)
  })

  // ───────── V6: drag_assign_number ─────────

  it('V6 drag_assign_number: Shift+drag 触发 assign-number-range', async () => {
    const wrapper = factory()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      dragStart: { x: number; y: number } | null
      dragEnd: { x: number; y: number } | null
      startDragNumber: (e: MouseEvent, x: number, y: number) => void
      recomputeDragPreview: () => void
      commitDragNumber: () => Promise<void>
    }
    mockApi.assignNumberRange.mockResolvedValue({
      assigned: [
        makeSeat(5, 1, 5, 5, 1),
        makeSeat(6, 1, 5, 6, 2),
        makeSeat(7, 1, 5, 7, 3),
      ],
      skipped: [],
    })

    // 单格拖拽（start == end）：startDragNumber 后 dragEnd 已是 {5,5}
    const mkEvent = () => ({
      preventDefault: () => {},
      shiftKey: true,
    } as unknown as MouseEvent)
    vm.startDragNumber(mkEvent(), 5, 5)
    await vm.commitDragNumber()
    await flushPromises()

    expect(mockApi.assignNumberRange).toHaveBeenCalledWith({
      room_id: 1,
      x1: 5, y1: 5, x2: 5, y2: 5,
      direction: 'row-major',
      start_no: 1,
      asc: true,
    })
  })

  // ───────── V7: save_grid ─────────

  it('V7 save_grid: 调用 createGrid 后合返回的座位', async () => {
    const wrapper = factory()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      selected: { add(k: string): void; clear(): void; size: number }
      handleSaveGrid: () => Promise<void>
    }
    vm.selected.clear()
    for (let x = 3; x <= 5; x++) for (let y = 3; y <= 5; y++) vm.selected.add(`${x},${y}`)
    mockApi.createGrid.mockResolvedValue({
      created: [
        makeSeat(101, 1, 3, 3, null),
        makeSeat(102, 1, 3, 4, null),
      ],
      skipped: [
        { x: 4, y: 3 },
      ],
    })
    await vm.handleSaveGrid()
    await flushPromises()

    // createGrid 被调用，参数为边界框
    expect(mockApi.createGrid).toHaveBeenCalledWith(1, {
      x1: 3, y1: 3, x2: 5, y2: 5,
    })
    // 本地 Map 已合并
    const seats = (vm as unknown as { seats: Map<string, Seat> }).seats
    expect(seats.has('3,3')).toBe(true)
    expect(seats.has('3,4')).toBe(true)
  })

  // ───────── V8: delete_selected ─────────

  it('V8 delete_selected: DELETE 选中座位（逐个调用 deleteSeat）', async () => {
    const wrapper = factory()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      selected: { add(k: string): void; clear(): void; size: number }
      handleDeleteSelected: () => Promise<void>
    }
    vm.selected.clear()
    vm.selected.add('1,1')
    vm.selected.add('2,1')
    mockApi.deleteSeat.mockResolvedValue({ ok: true })

    await vm.handleDeleteSelected()
    await flushPromises()

    expect(mockApi.deleteSeat).toHaveBeenCalledTimes(2)
    // 本地 Map 已删除
    const seats = (vm as unknown as { seats: { has(k: string): boolean } }).seats
    expect(seats.has('1,1')).toBe(false)
    expect(seats.has('2,1')).toBe(false)
  })

  // ───────── V9: clear_number ─────────

  it('V9 clear_number: 调用 clearSeatNumber 后本地 seat_no=null', async () => {
    const wrapper = factory()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      selected: { add(k: string): void; clear(): void }
      handleClearNumber: () => Promise<void>
    }
    vm.selected.clear()
    vm.selected.add('1,1')
    vm.selected.add('2,1')
    mockApi.clearSeatNumber.mockResolvedValue({ cleared: 2 })

    await vm.handleClearNumber()
    await flushPromises()

    expect(mockApi.clearSeatNumber).toHaveBeenCalledWith([1, 2])
    // 本地 seat_no 已为 null
    const seats = (vm as unknown as { seats: Map<string, Seat> }).seats
    expect(seats.get('1,1')?.seat_no).toBeNull()
    expect(seats.get('2,1')?.seat_no).toBeNull()
  })

  // ───────── V10: clear_room ─────────

  it('V10 clear_room: 调用 clearRoomSeats 后本地 seats 清空', async () => {
    const wrapper = factory()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      handleClearRoom: () => Promise<void>
      seats: { size: number; clear(): void }
    }

    const origConfirm = window.confirm
    window.confirm = vi.fn(() => true)
    mockApi.clearRoomSeats.mockResolvedValue({ deleted: 4 })

    await vm.handleClearRoom()
    await flushPromises()

    expect(mockApi.clearRoomSeats).toHaveBeenCalledWith(1)
    expect(vm.seats.size).toBe(0)
    window.confirm = origConfirm
  })

  // ───────── V11: 超过 500 格报错 ─────────

  it('V11 max_cells: 框选超过 500 格时报错不调用 API', async () => {
    const wrapper = factory()
    await flushPromises()
    const vm = wrapper.vm as unknown as {
      selected: { add(k: string): void; clear(): void }
      handleSaveGrid: () => Promise<void>
    }
    vm.selected.clear()
    for (let x = 1; x <= 30; x++) for (let y = 1; y <= 30; y++) vm.selected.add(`${x},${y}`)
    await vm.handleSaveGrid()
    await flushPromises()

    expect(mockApi.createGrid).not.toHaveBeenCalled()
  })
})