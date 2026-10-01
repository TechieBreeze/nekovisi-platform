<script setup lang="ts">
/**
 * SeatLayoutEditor.vue — 最小可用版
 *
 * 核心功能（只保留用户要求的）：
 * 1. 无限画布：拖动平移，随时框选任意位置的空白格创建座位
 * 2. 框选：左键拖动框选矩形 → 松手即创建座位（batch-upsert）
 * 3. 显示已有座位（已编号/未编号）
 *
 * 坐标模型（最简）：
 * - 格子坐标 (gx, gy)：整数，可为负（后端已支持 -9999..9999）
 * - viewX/viewY：画布内容相对容器左上角的像素偏移
 * - 格子屏幕位置 = gx * CELL - viewX
 * - 只渲染视口内的格子（视口 = 容器尺寸 / CELL + margin）
 */
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { toast } from 'vue-sonner'

import { batchUpsertSeats, deleteSeat } from '@/api/rooms'
import type { Seat } from '@/types/rooms'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'

const props = defineProps<{
  open: boolean
  roomId: number
  initialSeats: Seat[]
}>()

const emit = defineEmits<{
  'update:open': [v: boolean]
  changed: []
}>()

// ───────── 状态 ─────────

/** 所有座位：Map<"gx,gy", Seat> */
const seats = reactive(new Map<string, Seat>())
/** 当前框选的格子：Set<"gx,gy"> */
const selected = ref<Set<string>>(new Set())
/** 画布偏移（像素）：内容相对容器左上角 */
const viewX = ref(0)
const viewY = ref(0)
/** 格子基准尺寸 */
const CELL = 32

/** 单点编辑：正在编辑的座位 */
const editingCell = ref<{ x: number; y: number; seatNo: number | null } | null>(null)
const editInput = ref('')
/** 按下位置（区分单击/拖拽） */
const mouseDownPos = ref<{ px: number; py: number } | null>(null)

const saving = ref(false)
const canvasEl = ref<HTMLElement | null>(null)
const canvasSize = ref({ width: 800, height: 500 })

// 框选状态
const boxStart = ref<{ x: number; y: number } | null>(null)
const boxEnd = ref<{ x: number; y: number } | null>(null)
const panning = ref<{ sx: number; sy: number; vx: number; vy: number } | null>(null)

// ───────── 初始化 ─────────

onMounted(() => {
  for (const s of props.initialSeats) seats.set(keyOf(s.x, s.y), s)
  // 有座位时初始偏移，让所有座位 bbox 居中在画布
  if (seats.size > 0) {
    let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity
    for (const s of seats.values()) {
      if (s.x < minX) minX = s.x
      if (s.y < minY) minY = s.y
      if (s.x > maxX) maxX = s.x
      if (s.y > maxY) maxY = s.y
    }
    const cx = (minX + maxX) / 2
    const cy = (minY + maxY) / 2
    viewX.value = cx * CELL - canvasSize.value.width / 2
    viewY.value = cy * CELL - canvasSize.value.height / 2
  }
})

// 画布尺寸观察（只在 mounted 时挂载一次，避免 :ref 回调反复触发）
let ro: ResizeObserver | null = null
function setupCanvasObserver(el: HTMLElement | null) {
  canvasEl.value = el
  if (ro) ro.disconnect()
  ro = null
  if (el) {
    const update = () => {
      const r = el.getBoundingClientRect()
      canvasSize.value = { width: r.width, height: r.height }
    }
    update()
    ro = new ResizeObserver(update)
    ro.observe(el)
  }
}
onMounted(() => {
  setupCanvasObserver(canvasEl.value)
})
onUnmounted(() => { if (ro) ro.disconnect() })

// ───────── 工具 ─────────

const keyOf = (x: number, y: number) => `${x},${y}`
const parseKey = (k: string): [number, number] => k.split(',').map(Number) as [number, number]

/**
 * 视口内的格子范围。
 * 屏幕像素 p → 格子坐标 g = floor((p + view) / CELL)
 * 视口 = 容器 0..w → 格子 x ∈ [floor(view/CELL), floor((view+w)/CELL)]
 */
const viewportCells = computed(() => {
  const x1 = Math.floor(viewX.value / CELL) - 2
  const y1 = Math.floor(viewY.value / CELL) - 2
  const x2 = Math.floor((viewX.value + canvasSize.value.width) / CELL) + 2
  const y2 = Math.floor((viewY.value + canvasSize.value.height) / CELL) + 2
  return { x1, y1, x2, y2 }
})

/** 渲染所有格子（视口内 + 有座位的） */
const cellsToRender = computed(() => {
  const out: Array<{ x: number; y: number; key: string; seat: Seat | null }> = []
  const { x1, y1, x2, y2 } = viewportCells.value
  const seatKeys = new Set(seats.keys())
  for (let y = y1; y <= y2; y++) {
    for (let x = x1; x <= x2; x++) {
      const k = keyOf(x, y)
      out.push({ x, y, key: k, seat: seatKeys.has(k) ? (seats.get(k) ?? null) : null })
    }
  }
  return out
})

/** 格子 → 屏幕像素（相对容器） */
const gridToScreen = (gx: number, gy: number) => ({
  px: gx * CELL - viewX.value,
  py: gy * CELL - viewY.value,
})

/** 屏幕像素（相对容器）→ 格子 */
const screenToGrid = (px: number, py: number) => ({
  x: Math.floor((px + viewX.value) / CELL),
  y: Math.floor((py + viewY.value) / CELL),
})

// ───────── 交互 ─────────

function onMouseDown(e: MouseEvent) {
  const rect = (canvasEl.value as HTMLElement).getBoundingClientRect()
  const px = e.clientX - rect.left
  const py = e.clientY - rect.top
  if (e.button === 1 || e.button === 2) {
    // 中/右键：平移
    panning.value = { sx: e.clientX, sy: e.clientY, vx: viewX.value, vy: viewY.value }
    e.preventDefault()
    return
  }
  if (e.button === 0) {
    // 左键：框选（记录按下位置，用于区分单击/拖拽）
    const g = screenToGrid(px, py)
    boxStart.value = g
    boxEnd.value = g
    mouseDownPos.value = { px, py }
  }
}

function onMouseMove(e: MouseEvent) {
  if (panning.value) {
    viewX.value = panning.value.vx - (e.clientX - panning.value.sx)
    viewY.value = panning.value.vy - (e.clientY - panning.value.sy)
    return
  }
  if (boxStart.value) {
    const rect = (canvasEl.value as HTMLElement).getBoundingClientRect()
    const g = screenToGrid(e.clientX - rect.left, e.clientY - rect.top)
    boxEnd.value = g
  }
}

function onMouseUp(e: MouseEvent) {
  if (panning.value) {
    panning.value = null
    return
  }
  // 单击（位移 < 4px）：如果是座位则打开编辑，否则清空选区
  if (mouseDownPos.value) {
    const rect = (canvasEl.value as HTMLElement).getBoundingClientRect()
    const dx = e.clientX - rect.left - mouseDownPos.value.px
    const dy = e.clientY - rect.top - mouseDownPos.value.py
    const moved = Math.sqrt(dx * dx + dy * dy)
    mouseDownPos.value = null
    if (moved < 4) {
      // 点在哪个格子
      const g = screenToGrid(e.clientX - rect.left, e.clientY - rect.top)
      boxStart.value = null
      boxEnd.value = null
      const seat = seats.get(keyOf(g.x, g.y))
      if (seat) {
        startEditCell(g.x, g.y)
      } else {
        selected.value = new Set()
      }
      return
    }
  }
  if (boxStart.value && boxEnd.value) {
    // 框选完成：只选中矩形内格子（不自动创建）
    const xa = Math.min(boxStart.value.x, boxEnd.value.x)
    const xb = Math.max(boxStart.value.x, boxEnd.value.x)
    const ya = Math.min(boxStart.value.y, boxEnd.value.y)
    const yb = Math.max(boxStart.value.y, boxEnd.value.y)
    const sel = new Set<string>()
    for (let y = ya; y <= yb; y++) {
      for (let x = xa; x <= xb; x++) {
        sel.add(keyOf(x, y))
      }
    }
    selected.value = sel
  }
  boxStart.value = null
  boxEnd.value = null
}

// ───────── 工具栏操作 ─────────

/** 把选中的空格变成座位 */
async function createSelected() {
  const items: Array<{ x: number; y: number; seat_no: null }> = []
  for (const k of selected.value) {
    if (!seats.has(k)) {
      const [x, y] = parseKey(k)
      items.push({ x, y, seat_no: null })
    }
  }
  if (items.length === 0) {
    toast.info('选中区域没有空格')
    return
  }
  if (items.length > 500) {
    toast.error(`单次最多创建 500 个座位（当前 ${items.length}）`)
    return
  }
  saving.value = true
  try {
    const res = await batchUpsertSeats(props.roomId, { items })
    for (const s of res.created) seats.set(keyOf(s.x, s.y), s)
    toast.success(`已创建 ${res.created.length} 个座位${res.skipped.length ? `（${res.skipped.length} 个跳过）` : ''}`)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '创建失败')
  } finally {
    saving.value = false
  }
}

/** 删除选中的座位（变回空格） */
async function deleteSelected() {
  const ids: number[] = []
  for (const k of selected.value) {
    const seat = seats.get(k)
    if (seat && seat.id) ids.push(seat.id)
  }
  if (ids.length === 0) {
    toast.info('选中区域没有座位')
    return
  }
  saving.value = true
  try {
    // 先本地删除（视觉立即消失），再并行调后端
    for (const k of [...selected.value]) {
      seats.delete(k)
    }
    await Promise.all(ids.map(id => deleteSeat(id)))
    toast.success(`已删除 ${ids.length} 个座位`)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '删除失败')
    // 失败不恢复（保持简单）
  } finally {
    saving.value = false
  }
}

/** 单击座位：弹出编号输入框 */
function startEditCell(x: number, y: number) {
  const seat = seats.get(keyOf(x, y))
  if (!seat) return
  editingCell.value = { x, y, seatNo: seat.seat_no }
  editInput.value = seat.seat_no == null ? '' : String(seat.seat_no)
}

/** 保存单点编号（回车 / 确认按钮） */
async function saveEditCell() {
  if (!editingCell.value) return
  const { x, y } = editingCell.value
  const val = String(editInput.value ?? '').trim()
  let seatNo: number | null = null
  if (val !== '') {
    const n = Number(val)
    if (!Number.isFinite(n) || n <= 0) {
      toast.error('编号必须是正整数')
      return
    }
    seatNo = n
  }
  editingCell.value = null
  saving.value = true
  try {
    const items = [{ x, y, seat_no: seatNo }]
    const res = await batchUpsertSeats(props.roomId, { items })
    for (const s of res.updated) seats.set(keyOf(s.x, s.y), s)
    for (const s of res.created) seats.set(keyOf(s.x, s.y), s)
    if (res.skipped.length > 0) {
      toast.error(res.skipped[0].reason === 'seat_no_conflict' ? '编号冲突，已被其他座位占用' : '保存失败')
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '保存失败')
  } finally {
    saving.value = false
  }
}

function cancelEditCell() {
  editingCell.value = null
}

/** 当前选中矩形（用于把手判断） */
const selectionRect = computed(() => {
  if (selected.value.size === 0) return null
  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity
  for (const k of selected.value) {
    const [x, y] = parseKey(k)
    if (x < minX) minX = x
    if (y < minY) minY = y
    if (x > maxX) maxX = x
    if (y > maxY) maxY = y
  }
  if (!Number.isFinite(minX)) return null
  return { x1: minX, y1: minY, x2: maxX, y2: maxY }
})

/** 选中区域是否全为座位（决定是否显示编号把手） */
const allSelectedAreSeats = computed(() => {
  const r = selectionRect.value
  if (!r) return false
  for (let y = r.y1; y <= r.y2; y++) {
    for (let x = r.x1; x <= r.x2; x++) {
      if (!seats.has(keyOf(x, y))) return false
    }
  }
  return true
})

/** 选中矩形是否为完整矩形（无空洞，Excel 把手需要） */
const selectionIsRect = computed(() => {
  const r = selectionRect.value
  if (!r) return false
  const total = (r.x2 - r.x1 + 1) * (r.y2 - r.y1 + 1)
  return total === selected.value.size
})

// ───────── Excel 编号填充（右下角把手）─────────

/** 编号填充拖拽状态 */
const fillDragging = ref(false)
const fillDirection = ref<'row' | 'col'>('row')  // 拖拽方向推断
const fillStart = ref<{ x: number; y: number } | null>(null)  // 把手起点
const fillEnd = ref<{ x: number; y: number } | null>(null)    // 当前拖到哪

/** 把手位置（选中矩形右下角） */
const handlePos = computed(() => {
  if (!selectionRect.value || !allSelectedAreSeats.value || !selectionIsRect.value) return null
  const r = selectionRect.value
  const p = gridToScreen(r.x2 + 1, r.y2 + 1)  // 右下角外侧
  return { px: p.px - 4, py: p.py - 4 }
})

/** 拖把手 → 给拖拽范围内已有的未编号座位填充连续编号（不创建新座位） */
async function fillNumbers() {
  if (!fillStart.value || !fillEnd.value || !selectionRect.value) return
  const r = selectionRect.value
  const sx = fillStart.value.x, sy = fillStart.value.y
  const ex = fillEnd.value.x, ey = fillEnd.value.y

  // 拖拽方向：主要扩展方向
  const dx = ex - sx, dy = ey - sy
  const horizontal = Math.abs(dx) >= Math.abs(dy)

  // 等差序列推导（Excel 行为）：
  // 1. 按拖拽方向读取矩形内对应的"填充行/列"编号序列
  //    - 向右拖：读矩形最后一列右侧的序列 = 每行的最后编号（取矩形右缘列）
  //    - 但为了支持 1,3 → 5 的单行等差，读整个矩形每行的编号序列
  // 2. 推断差值（如 1,3 → 差 2；1,2 → 差 1）
  // 3. 沿序列继续填充
  let startNo: number | null = null
  let step = 1

  // 按拖拽方向读取编号序列：
  // 向右拖：逐行读 [x1..x2] 的编号 → 每行序列，用最后 2 个推等差
  // 向下拖：逐列读 [y1..y2] 的编号
  // 向左/向上：方向反转读取
  const seqs: number[][] = []
  if (horizontal) {
    for (let y = r.y1; y <= r.y2; y++) {
      const rowNums: number[] = []
      for (let x = r.x1; x <= r.x2; x++) {
        const s = seats.get(keyOf(x, y))
        if (s?.seat_no != null) rowNums.push(s.seat_no)
      }
      if (rowNums.length > 0) seqs.push(dx >= 0 ? rowNums : [...rowNums].reverse())
    }
  } else {
    for (let x = r.x1; x <= r.x2; x++) {
      const colNums: number[] = []
      for (let y = r.y1; y <= r.y2; y++) {
        const s = seats.get(keyOf(x, y))
        if (s?.seat_no != null) colNums.push(s.seat_no)
      }
      if (colNums.length > 0) seqs.push(dy >= 0 ? colNums : [...colNums].reverse())
    }
  }

  // 取最长的序列推等差（通常所有行/列长度相同）
  let bestSeq: number[] = []
  for (const seq of seqs) if (seq.length > bestSeq.length) bestSeq = seq
  if (bestSeq.length >= 2) {
    step = bestSeq[1] - bestSeq[0]
    if (step === 0) step = 1
    startNo = bestSeq[bestSeq.length - 1]
  } else if (bestSeq.length === 1) {
    startNo = bestSeq[0]
    step = 1
  } else {
    toast.info('请先给选中的座位输入编号，再拖拽填充')
    return
  }

  // 计算拖拽覆盖的完整范围（矩形 + 扩展方向）
  let x1 = r.x1, x2 = r.x2, y1 = r.y1, y2 = r.y2
  if (horizontal) {
    if (dx >= 0) x2 = Math.max(x2, ex)
    else x1 = Math.min(x1, ex)
  } else {
    if (dy >= 0) y2 = Math.max(y2, ey)
    else y1 = Math.min(y1, ey)
  }

  // 收集范围内已有的【未编号】座位
  const cells: Array<{ x: number; y: number }> = []
  for (let y = y1; y <= y2; y++) {
    for (let x = x1; x <= x2; x++) {
      const seat = seats.get(keyOf(x, y))
      if (seat && seat.seat_no == null) cells.push({ x, y })
    }
  }
  if (cells.length === 0) {
    toast.info('拖拽范围内没有未编号的座位')
    return
  }

  // 按拖拽方向排序：向右=行优先（x 升序），向下=列优先（y 升序）
  const sorted = [...cells]
  if (horizontal) {
    sorted.sort((a, b) => (a.x - b.x) || (a.y - b.y))
  } else {
    sorted.sort((a, b) => (a.y - b.y) || (a.x - b.x))
  }

  // 分配编号并批量更新（等差步进）
  const numItems: Array<{ x: number; y: number; seat_no: number }> = []
  sorted.forEach((c, i) => {
    numItems.push({ x: c.x, y: c.y, seat_no: startNo! + (i + 1) * step })
  })
  const res = await batchUpsertSeats(props.roomId, { items: numItems })
  for (const s of res.created) seats.set(keyOf(s.x, s.y), s)
  for (const s of res.updated) seats.set(keyOf(s.x, s.y), s)
  toast.success(`已编号 ${sorted.length} 个座位（等差 ${step}，${startNo! + step} ~ ${startNo! + sorted.length * step}）`)
}

/** 把手 mousedown：开始填充拖拽（全局监听，不干扰画布框选/平移） */
function onHandleMouseDown(e: MouseEvent) {
  e.stopPropagation()
  e.preventDefault()
  if (!selectionRect.value) return
  fillStart.value = { x: selectionRect.value.x2, y: selectionRect.value.y2 }
  fillEnd.value = { x: selectionRect.value.x2, y: selectionRect.value.y2 }
  fillDragging.value = true
  // 全局监听 mousemove/mouseup（避免画布容器事件分支冲突）
  window.addEventListener('mousemove', onHandleWindowMove)
  window.addEventListener('mouseup', onHandleWindowUp)
}

function onHandleWindowMove(e: MouseEvent) {
  if (!fillDragging.value) return
  const rect = (canvasEl.value as HTMLElement).getBoundingClientRect()
  const g = screenToGrid(e.clientX - rect.left, e.clientY - rect.top)
  fillEnd.value = g
}

async function onHandleWindowUp() {
  if (!fillDragging.value) return
  fillDragging.value = false
  window.removeEventListener('mousemove', onHandleWindowMove)
  window.removeEventListener('mouseup', onHandleWindowUp)
  if (fillStart.value && fillEnd.value) {
    await fillNumbers()
  }
  fillStart.value = null
  fillEnd.value = null
}

/** 组件卸载时清理（防内存泄漏） */
onUnmounted(() => {
  window.removeEventListener('mousemove', onHandleWindowMove)
  window.removeEventListener('mouseup', onHandleWindowUp)
})

/** 框选矩形（用于预览） */
const boxRect = computed(() => {
  if (!boxStart.value || !boxEnd.value) return null
  const xa = Math.min(boxStart.value.x, boxEnd.value.x)
  const xb = Math.max(boxStart.value.x, boxEnd.value.x)
  const ya = Math.min(boxStart.value.y, boxEnd.value.y)
  const yb = Math.max(boxStart.value.y, boxEnd.value.y)
  const p = gridToScreen(xa, ya)
  return {
    left: p.px,
    top: p.py,
    width: (xb - xa + 1) * CELL,
    height: (yb - ya + 1) * CELL,
  }
})

defineExpose({ seats, selected, viewX, viewY, canvasSize, cellsToRender, boxStart, boxEnd, createSelected, deleteSelected, selectionRect, allSelectedAreSeats, selectionIsRect, handlePos, fillNumbers, fillDragging, fillStart, fillEnd, onHandleMouseDown, editingCell, editInput, startEditCell, saveEditCell, cancelEditCell })
</script>

<template>
  <Dialog
    :open="open"
    @update:open="(v) => {
      // 关闭时通知父组件刷新（本地已改动的座位同步到列表）
      if (!v) emit('changed')
      emit('update:open', v)
    }"
  >
    <DialogContent
      class="max-w-5xl"
      @pointer-down-outside.prevent
      @interact-outside.prevent
    >
      <DialogHeader>
        <DialogTitle>座位布局编辑器</DialogTitle>
      </DialogHeader>
  <div class="flex flex-col gap-3">
    <!-- 工具栏 -->
    <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
      <div class="flex items-center gap-2">
        <button
          class="rounded-md border border-[#45b9b9] px-3 py-1.5 text-[12px] font-medium text-[#45b9b9] transition-all hover:bg-[#45b9b9] hover:text-white active:translate-y-px"
          :disabled="saving || selected.size === 0"
          @click="createSelected"
        >创建选中 ({{ selected.size }})</button>
        <button
          class="rounded-md border border-slate-300 px-3 py-1.5 text-[12px] font-medium text-slate-600 transition-all hover:bg-slate-100 active:translate-y-px"
          :disabled="saving || selected.size === 0"
          @click="deleteSelected"
        >删除选中</button>
      </div>
      <span class="text-muted-foreground">左键框选 · 中/右键平移 · 共 {{ seats.size }} 座位</span>
    </div>

    <!-- 画布 -->
    <div
      ref="canvasEl"
      class="relative h-[520px] overflow-hidden rounded-xl border border-line/60 bg-white"
      @mousedown="onMouseDown"
      @mousemove="onMouseMove"
      @mouseup="onMouseUp"
      @mouseleave="onMouseUp"
      @contextmenu.prevent
    >
      <!-- 格子 -->
      <div
        v-for="cell in cellsToRender"
        :key="cell.key"
        class="absolute select-none"
        :class="{ 'cursor-pointer': cell.seat }"
        @click.stop="cell.seat && startEditCell(cell.x, cell.y)"
        :style="cell.seat && cell.seat.seat_no != null
          ? {
              left: gridToScreen(cell.x, cell.y).px + 'px',
              top: gridToScreen(cell.x, cell.y).py + 'px',
              width: CELL + 'px', height: CELL + 'px',
              background: 'linear-gradient(135deg, #45b9b9, #3a9d9d)',
              boxShadow: '0 2px 6px rgba(69,185,185,0.3)',
              borderRadius: '6px',
            }
          : cell.seat
          ? {
              left: gridToScreen(cell.x, cell.y).px + 'px',
              top: gridToScreen(cell.x, cell.y).py + 'px',
              width: CELL + 'px', height: CELL + 'px',
              background: selected.has(cell.key) ? 'rgba(69,185,185,0.10)' : 'rgba(148,163,184,0.08)',
              border: selected.has(cell.key) ? '2px dashed #45b9b9' : '1px solid rgba(148,163,184,0.3)',
              borderRadius: '4px',
            }
          : {
              left: gridToScreen(cell.x, cell.y).px + 'px',
              top: gridToScreen(cell.x, cell.y).py + 'px',
              width: CELL + 'px', height: CELL + 'px',
              border: selected.has(cell.key) ? '2px dashed #45b9b9' : '0.5px solid rgba(148,163,184,0.2)',
              borderRadius: selected.has(cell.key) ? '4px' : '2px',
            }"
      >
        <span
          v-if="cell.seat && cell.seat.seat_no != null"
          class="flex h-full w-full items-center justify-center font-mono text-[10px] font-bold text-white"
        >{{ cell.seat.seat_no }}</span>
        <span
          v-else-if="cell.seat"
          class="flex h-full w-full items-center justify-center font-mono text-[9px] text-slate-400"
        >{{ cell.x }},{{ cell.y }}</span>
      </div>

      <!-- 框选预览 -->
      <div
        v-if="boxRect"
        class="pointer-events-none absolute rounded-md"
        :style="{
          left: boxRect.left + 'px',
          top: boxRect.top + 'px',
          width: boxRect.width + 'px',
          height: boxRect.height + 'px',
          background: 'rgba(69,185,185,0.12)',
          border: '2px solid rgba(69,185,185,0.7)',
        }"
      />

      <!-- Excel 编号把手（选中矩形全为座位时显示） -->
      <div
        v-if="handlePos"
        class="absolute z-50 cursor-crosshair"
        :style="{
          left: handlePos.px + 'px',
          top: handlePos.py + 'px',
          width: '10px',
          height: '10px',
          background: '#45b9b9',
          border: '1px solid white',
          borderRadius: '2px',
          boxShadow: '0 0 4px rgba(69,185,185,0.6)',
        }"
        @mousedown="onHandleMouseDown"
      />

      <!-- 单点编号编辑弹框 -->
      <div
        v-if="editingCell"
        class="absolute z-30 rounded-lg border border-slate-300 bg-white p-3 shadow-xl"
        :style="(() => {
          const p = gridToScreen(editingCell.x, editingCell.y)
          return { left: Math.min(Math.max(p.px, 8), 700) + 'px', top: Math.max(p.py - 70, 8) + 'px' }
        })()"
        @mousedown.stop
        @click.stop
      >
        <div class="mb-1.5 text-[11px] font-medium text-slate-600">
          座位 ({{ editingCell.x }}, {{ editingCell.y }}) 编号
        </div>
        <div class="flex items-center gap-1.5">
          <input
            v-model="editInput"
            type="text"
            inputmode="numeric"
            class="w-20 rounded border border-slate-300 px-2 py-1 text-[13px] font-mono outline-none focus:border-[#45b9b9]"
            placeholder="输入编号"
            autofocus
            @keydown.enter="saveEditCell"
            @keydown.esc="cancelEditCell"
          />
          <button
            class="rounded bg-[#45b9b9] px-2.5 py-1 text-[11px] font-medium text-white hover:opacity-90"
            @click="saveEditCell"
          >保存</button>
          <button
            class="rounded border border-slate-300 px-2.5 py-1 text-[11px] text-slate-600 hover:bg-slate-50"
            @click="cancelEditCell"
          >取消</button>
        </div>
        <div class="mt-1 text-[10px] text-slate-400">留空 = 清除编号 · Enter 保存 · Esc 取消</div>
      </div>
    </div>
  </div>
    </DialogContent>
  </Dialog>
</template>
