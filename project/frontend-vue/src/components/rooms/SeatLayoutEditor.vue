<script setup lang="ts">
/**
 * SeatLayoutEditor.vue - Excel 风格座位布局编辑器
 *
 * 核心特性：
 * - SVG 无限平面（按 (x,y) 渲染，已编号座位显示编号、未编号显示灰底）
 * - 单点 / 框选 两种选中方式
 * - 工具栏：保存（批量建）、删除选中、清编号、拖拽编号
 * - 平移：右键拖拽 / 缩放：滚轮 + Ctrl/Alt
 * - 乐观更新 + 失败回滚
 *
 * Props：roomId, open (Dialog 模式), onClose
 * Emits：changed（父组件刷新）
 */
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import { toast } from 'vue-sonner'

import {
  assignNumberRange,
  clearRoomSeats,
  clearSeatNumber,
  createGrid,
  createSingleSeat,
  deleteSeat,
  patchSeat,
} from '@/api/rooms'
import type {
  Direction,
  Seat,
} from '@/types/rooms'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'

// ───────── Props / Emits ─────────

const props = defineProps<{
  open: boolean
  roomId: number
  /** 初始座位列表（父组件传入） */
  initialSeats: Seat[]
}>()

const emit = defineEmits<{
  'update:open': [v: boolean]
  changed: []
}>()

// ───────── 状态 ─────────

/** 当前所有座位：Map<"x,y", Seat> */
const seats = reactive(new Map<string, Seat>())
/** 当前选中的格子：Set<"x,y"> */
const selected = reactive(new Set<string>())
/** 视图偏移（屏幕像素） */
const offsetX = ref(0)
const offsetY = ref(0)
/** 缩放（每格 32px 基准） */
const scale = ref(1.0)
/** 拖拽编号起止矩形（正在拖拽时） */
const dragRect = ref<{ x1: number; y1: number; x2: number; y2: number } | null>(null)

const loading = ref(false)
const saving = ref(false)

// 工具栏状态显示
const viewport = computed(() => {
  // 计算视口覆盖的 x/y 范围（基于偏移和缩放）
  const cellsX = Math.ceil(800 / 32 / scale.value) + 4
  const cellsY = Math.ceil(600 / 32 / scale.value) + 4
  const centerX = Math.floor(-offsetX.value / 32 / scale.value)
  const centerY = Math.floor(-offsetY.value / 32 / scale.value)
  return {
    x1: centerX - cellsX / 2,
    y1: centerY - cellsY / 2,
    x2: centerX + cellsX / 2,
    y2: centerY + cellsY / 2,
  }
})

// ───────── 工具函数 ─────────

const keyOf = (x: number, y: number) => `${x},${y}`
const parseKey = (k: string): [number, number] => {
  const [x, y] = k.split(',').map(Number)
  return [x, y]
}

const colLetter = (x: number): string => {
  // 1=A, ..., 26=Z, 27=AA
  let v = x, s = ''
  while (v > 0) {
    v--
    s = String.fromCharCode(65 + (v % 26)) + s
    v = Math.floor(v / 26)
  }
  return s
}

const displayLabel = (x: number, y: number) => `${colLetter(x)}${y}`

// ───────── 初始化与同步 ─────────

watch(
  () => props.initialSeats,
  (newSeats) => {
    seats.clear()
    for (const s of newSeats) {
      seats.set(keyOf(s.x, s.y), { ...s })
    }
  },
  { immediate: true },
)

watch(
  () => props.open,
  (open) => {
    if (open) {
      // 重置视图与选区
      offsetX.value = 0
      offsetY.value = 0
      scale.value = 1.0
      selected.clear()
      dragRect.value = null
    }
  },
)

// ───────── 坐标转换（屏幕 ↔ 网格） ─────────

const CELL_PX = 32 // 基准每格 32px

/** 网格坐标 → 屏幕像素 */
const gridToScreen = (x: number, y: number) => ({
  px: (x - 0) * CELL_PX * scale.value + offsetX.value,
  py: (y - 0) * CELL_PX * scale.value + offsetY.value,
})

/** 屏幕像素 → 网格坐标 */
const screenToGrid = (px: number, py: number) => ({
  x: Math.floor((px - offsetX.value) / (CELL_PX * scale.value)),
  y: Math.floor((py - offsetY.value) / (CELL_PX * scale.value)),
})

// ───────── 工具栏操作 ─────────

async function handleSaveGrid() {
  if (saving.value) return
  // 找出 selected 范围的 bounding box
  const xs: number[] = []
  const ys: number[] = []
  for (const k of selected) {
    const [x, y] = parseKey(k)
    xs.push(x); ys.push(y)
  }
  if (xs.length === 0) {
    toast.error('请先在画布上框选区域')
    return
  }
  const x1 = Math.min(...xs), x2 = Math.max(...xs)
  const y1 = Math.min(...ys), y2 = Math.max(...ys)
  const cells = (x2 - x1 + 1) * (y2 - y1 + 1)
  if (cells > 500) {
    toast.error(`单次最多 500 格（当前 ${cells}）`)
    return
  }
  saving.value = true
  try {
    const res = await createGrid(props.roomId, { x1, y1, x2, y2 })
    // 合并新座位
    for (const s of res.created) seats.set(keyOf(s.x, s.y), s)
    selected.clear()
    toast.success(`已创建 ${res.created.length} 个座位${res.skipped.length ? `（${res.skipped.length} 个已存在跳过）` : ''}`)
    emit('changed')
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '创建失败')
  } finally {
    saving.value = false
  }
}

async function handleDeleteSelected() {
  if (saving.value) return
  // 先收集需要删除的 seat ids
  const ids: number[] = []
  for (const k of selected) {
    const s = seats.get(k)
    if (s) ids.push(s.id)
  }
  if (ids.length === 0) {
    toast.error('未选中任何座位')
    return
  }
  saving.value = true
  let deleted = 0
  let failed = 0
  for (const id of ids) {
    try {
      await deleteSeat(id)
      // 从本地 Map 中删除（通过遍历找匹配的 key）
      for (const [k, s] of seats) {
        if (s.id === id) {
          seats.delete(k)
          selected.delete(k)
          break
        }
      }
      deleted++
    } catch {
      failed++
    }
  }
  saving.value = false
  toast.success(`已删除 ${deleted} 个座位${failed ? `，${failed} 个失败` : ''}`)
  emit('changed')
}

async function handleClearNumber() {
  if (saving.value) return
  const ids: number[] = []
  for (const k of selected) {
    const s = seats.get(k)
    if (s && s.seat_no != null) ids.push(s.id)
  }
  if (ids.length === 0) {
    toast.error('选中的座位都没有编号')
    return
  }
  saving.value = true
  try {
    const res = await clearSeatNumber(ids)
    // 本地清除编号
    for (const id of ids) {
      for (const [k, s] of seats) {
        if (s.id === id) {
          s.seat_no = null
          break
        }
      }
    }
    toast.success(`已清除 ${res.cleared} 个编号`)
    emit('changed')
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '清除失败')
  } finally {
    saving.value = false
  }
}

async function handleClearRoom() {
  if (saving.value) return
  if (!confirm(`确认清空房间所有 ${seats.size} 个座位？此操作不可恢复。`)) return
  saving.value = true
  try {
    const res = await clearRoomSeats(props.roomId)
    seats.clear()
    selected.clear()
    toast.success(`已清空 ${res.deleted} 个座位`)
    emit('changed')
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '清空失败')
  } finally {
    saving.value = false
  }
}

// ───────── 拖拽编号 ─────────

const dragging = ref(false)
const dragStart = ref<{ x: number; y: number } | null>(null)
const dragEnd = ref<{ x: number; y: number } | null>(null)
const dragPreviewNums = ref<Map<string, number>>(new Map())
let nextDragNumber = 1
const dragDirection = ref<Direction>('row-major')

function startDragNumber(e: MouseEvent, x: number, y: number) {
  if (!e.shiftKey) return
  dragging.value = true
  dragStart.value = { x, y }
  dragEnd.value = { x, y }
  recomputeDragPreview()
  e.preventDefault()
}

function updateDragNumber(e: MouseEvent) {
  if (!dragging.value) return
  const rect = (e.currentTarget as HTMLElement).getBoundingClientRect()
  const px = e.clientX - rect.left
  const py = e.clientY - rect.top
  const g = screenToGrid(px, py)
  dragEnd.value = { x: g.x, y: g.y }
  recomputeDragPreview()
}

function recomputeDragPreview() {
  if (!dragStart.value || !dragEnd.value) return
  const x1 = Math.min(dragStart.value.x, dragEnd.value.x)
  const x2 = Math.max(dragStart.value.x, dragEnd.value.x)
  const y1 = Math.min(dragStart.value.y, dragEnd.value.y)
  const y2 = Math.max(dragStart.value.y, dragEnd.value.y)
  const map = new Map<string, number>()
  const cells: Array<{ x: number; y: number }> = []
  if (dragDirection.value === 'row-major') {
    for (let y = y1; y <= y2; y++) for (let x = x1; x <= x2; x++) cells.push({ x, y })
  } else {
    for (let x = x1; x <= x2; x++) for (let y = y1; y <= y2; y++) cells.push({ x, y })
  }
  cells.forEach((c, i) => map.set(keyOf(c.x, c.y), i + 1))
  dragPreviewNums.value = map
}

async function commitDragNumber() {
  if (!dragStart.value || !dragEnd.value || saving.value) return
  const x1 = Math.min(dragStart.value.x, dragEnd.value.x)
  const x2 = Math.max(dragStart.value.x, dragEnd.value.x)
  const y1 = Math.min(dragStart.value.y, dragEnd.value.y)
  const y2 = Math.max(dragStart.value.y, dragEnd.value.y)
  saving.value = true
  try {
    const res = await assignNumberRange({
      room_id: props.roomId,
      x1, y1, x2, y2,
      direction: dragDirection.value,
      start_no: 1,
      asc: true,
    })
    // 合并到本地：先用拖拽预览重置选中区编号（用于乐观更新）
    for (const s of res.assigned) {
      seats.set(keyOf(s.x, s.y), { ...s })
    }
    if (res.skipped.length > 0) {
      const conflicts = res.skipped.filter((s) => s.reason === 'seat_no_conflict').length
      const numbered = res.skipped.filter((s) => s.reason === 'already_numbered').length
      toast.warning(`已编号 ${res.assigned.length} 个，跳过 ${res.skipped.length} 个（已编号 ${numbered}、冲突 ${conflicts}）`)
    } else {
      toast.success(`已生成 ${res.assigned.length} 个连续编号`)
    }
    emit('changed')
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '编号生成失败')
  } finally {
    saving.value = false
    dragging.value = false
    dragStart.value = null
    dragEnd.value = null
    dragPreviewNums.value = new Map()
  }
}

function cancelDragNumber() {
  dragging.value = false
  dragStart.value = null
  dragEnd.value = null
  dragPreviewNums.value = new Map()
}

// ───────── 框选 ─────────

const boxSelect = ref<{ x1: number; y1: number; x2: number; y2: number } | null>(null)
const boxSelectStart = ref<{ x: number; y: number } | null>(null)

function startBoxSelect(e: MouseEvent, x: number, y: number) {
  if (e.shiftKey) return // Shift 留给拖拽编号
  if (e.button !== 0) return
  boxSelectStart.value = { x, y }
  boxSelect.value = { x1: x, y1: y, x2: x, y2: y }
}

function updateBoxSelect(e: MouseEvent) {
  if (!boxSelectStart || !boxSelect.value) return
  const target = e.currentTarget as HTMLElement
  const rect = target.getBoundingClientRect()
  const px = e.clientX - rect.left
  const py = e.clientY - rect.top
  const g = screenToGrid(px, py)
  boxSelect.value = { x1: boxSelectStart.value!.x, y1: boxSelectStart.value!.y, x2: g.x, y2: g.y }
}

function endBoxSelect(e: MouseEvent) {
  if (!boxSelect.value || !boxSelectStart.value) return
  const { x1, y1, x2, y2 } = boxSelect.value
  const xa = Math.min(x1, x2), xb = Math.max(x1, x2)
  const ya = Math.min(y1, y2), yb = Math.max(y1, y2)
  if (e.shiftKey) {
    // Shift+click 添加/移除单个
    const k = keyOf(xa, ya)
    if (selected.has(k)) selected.delete(k); else selected.add(k)
  } else {
    // 框选：替换选区
    selected.clear()
    for (let y = ya; y <= yb; y++) for (let x = xa; x <= xb; x++) selected.add(keyOf(x, y))
  }
  boxSelect.value = null
  boxSelectStart.value = null
}

// ───────── 平移与缩放 ─────────

function onWheel(e: WheelEvent) {
  if (!e.ctrlKey && !e.altKey) return
  e.preventDefault()
  const delta = e.deltaY > 0 ? -0.1 : 0.1
  scale.value = Math.max(0.5, Math.min(2.0, scale.value + delta))
}

const panStart = ref<{ px: number; py: number; ox: number; oy: number } | null>(null)

function onMouseDownPan(e: MouseEvent) {
  // 中键或右键：平移（但 Shift+左键留作拖拽编号）
  if (e.button === 1 || e.button === 2) {
    panStart.value = { px: e.clientX, py: e.clientY, ox: offsetX.value, oy: offsetY.value }
    e.preventDefault()
  }
}

function onMouseMovePan(e: MouseEvent) {
  if (!panStart.value) return
  offsetX.value = panStart.value.ox + (e.clientX - panStart.value.px)
  offsetY.value = panStart.value.oy + (e.clientY - panStart.value.py)
}

function onMouseUpPan() {
  panStart.value = null
}

function onContextMenu(e: MouseEvent) {
  e.preventDefault() // 阻止右键菜单
}

// ───────── 渲染用的格子集合 ─────────

const cellsToRender = computed(() => {
  const out: Array<{ x: number; y: number; key: string; state: 'seat-numbered' | 'seat-empty' | 'empty'; previewNum: number | null; label: string }> = []
  const { x1, y1, x2, y2 } = viewport.value
  for (let y = Math.max(1, y1); y <= y2; y++) {
    for (let x = Math.max(1, x1); x <= x2; x++) {
      const k = keyOf(x, y)
      const seat = seats.get(k)
      const previewNum = dragPreviewNums.value.get(k) ?? null
      if (seat) {
        out.push({ x, y, key: k, state: seat.seat_no != null ? 'seat-numbered' : 'seat-empty', previewNum, label: displayLabel(x, y) })
      } else if (previewNum != null) {
        out.push({ x, y, key: k, state: 'empty', previewNum, label: '' })
      }
    }
  }
  return out
})

// ───────── 拖拽编号时整行整列高亮 ─────────

const dragHighlights = computed(() => {
  if (!boxSelect.value) return null
  const { x1, y1, x2, y2 } = boxSelect.value
  return { x1: Math.min(x1, x2), x2: Math.max(x1, x2), y1: Math.min(y1, y2), y2: Math.max(y1, y2) }
})

// ───────── 暴露给单测（avoid _ctx 命名问题）──

defineExpose({
  seats, selected, scale, offsetX, offsetY,
  boxSelect, boxSelectStart,
  dragRect, dragHighlights, dragPreviewNums, dragStart, dragEnd,
  viewport,
  startBoxSelect, updateBoxSelect, endBoxSelect,
  startDragNumber, recomputeDragPreview, commitDragNumber,
  handleSaveGrid, handleDeleteSelected, handleClearNumber, handleClearRoom,
})

// ───────── 关闭 ─────────

function close() {
  emit('update:open', false)
}

// 屏蔽全局默认的滚轮缩放（避免双击 Canvas 误触发浏览器 zoom）
onMounted(() => {
  // noop
})
</script>

<template>
  <Dialog :open="open" @update:open="(v) => emit('update:open', v)">
    <DialogContent class="max-w-5xl">
      <DialogHeader>
        <DialogTitle>座位布局编辑器</DialogTitle>
        <DialogDescription>
          点击或拖拽框选格子创建座位，按住 Shift 拖拽矩形可批量编号。
        </DialogDescription>
      </DialogHeader>

      <!-- 工具栏 -->
      <div class="flex flex-wrap items-center gap-2 border-b border-line pb-3">
        <Button size="sm" :disabled="saving || selected.size === 0" @click="handleSaveGrid">
          创建 {{ selected.size }} 格
        </Button>
        <Button size="sm" variant="outline" :disabled="saving || selected.size === 0" @click="handleDeleteSelected">
          删除选中
        </Button>
        <Button size="sm" variant="outline" :disabled="saving || selected.size === 0" @click="handleClearNumber">
          清编号
        </Button>
        <Button size="sm" variant="ghost" :disabled="saving || seats.size === 0" @click="handleClearRoom">
          清空房间
        </Button>
        <div class="ml-auto flex items-center gap-3 text-xs text-muted-foreground">
          <span>缩放 {{ (scale * 100).toFixed(0) }}%</span>
          <span>已选 {{ selected.size }}</span>
          <span>共 {{ seats.size }} 座位</span>
        </div>
      </div>

      <!-- 画布 -->
      <div
        class="relative h-[500px] overflow-hidden rounded-md border border-line bg-[var(--surface-1)]"
        @wheel="onWheel"
        @mousedown="onMouseDownPan"
        @mousemove="onMouseMovePan"
        @mouseup="onMouseUpPan"
        @mouseleave="onMouseUpPan"
        @contextmenu="onContextMenu"
      >
        <!-- 拖拽编号响应层（覆盖整个画布） -->
        <div
          v-if="dragging"
          class="absolute inset-0 z-30 cursor-crosshair"
          @mousemove="updateDragNumber"
          @mouseup="commitDragNumber"
          @mouseleave="cancelDragNumber"
        ></div>

        <!-- 框选响应层 -->
        <div
          v-if="!dragging"
          class="absolute inset-0 z-10"
          @mousedown="(e) => { const rect = (e.currentTarget as HTMLElement).getBoundingClientRect(); const g = screenToGrid(e.clientX - rect.left, e.clientY - rect.top); startBoxSelect(e, g.x, g.y); }"
          @mousemove="updateBoxSelect"
          @mouseup="endBoxSelect"
        ></div>

        <!-- 网格背景（每格 32px） -->
        <svg class="absolute inset-0 h-full w-full pointer-events-none" :style="{ left: 0, top: 0 }">
          <defs>
            <pattern :id="`grid-${props.roomId}`" :width="CELL_PX" :height="CELL_PX" patternUnits="userSpaceOnUse">
              <path :d="`M ${CELL_PX} 0 L 0 0 0 ${CELL_PX}`" fill="none" stroke="var(--line)" stroke-width="0.5" opacity="0.4" />
            </pattern>
          </defs>
          <rect width="100%" height="100%" :fill="`url(#grid-${props.roomId})`" />
        </svg>

        <!-- 已选中的格子（黄色高亮） -->
        <svg
          v-for="k in [...selected]"
          :key="`sel-${k}`"
          class="absolute pointer-events-none"
          :width="CELL_PX * scale"
          :height="CELL_PX * scale"
          :style="(() => {
            const [x, y] = parseKey(k)
            const p = gridToScreen(x, y)
            return { left: `${p.px}px`, top: `${p.py}px` }
          })()"
        >
          <rect
            :width="CELL_PX * scale"
            :height="CELL_PX * scale"
            fill="rgba(245, 158, 11, 0.18)"
            stroke="var(--accent-warning)"
            stroke-width="2"
          />
        </svg>

        <!-- 拖拽编号矩形预览 -->
        <svg
          v-if="dragHighlights"
          class="absolute pointer-events-none"
          :style="{ left: gridToScreen(dragHighlights.x1, dragHighlights.y1).px + 'px', top: gridToScreen(dragHighlights.x1, dragHighlights.y1).py + 'px' }"
          :width="(dragHighlights.x2 - dragHighlights.x1 + 1) * CELL_PX * scale"
          :height="(dragHighlights.y2 - dragHighlights.y1 + 1) * CELL_PX * scale"
        >
          <rect
            :width="(dragHighlights.x2 - dragHighlights.x1 + 1) * CELL_PX * scale"
            :height="(dragHighlights.y2 - dragHighlights.y1 + 1) * CELL_PX * scale"
            fill="rgba(245, 158, 11, 0.12)"
            stroke="var(--accent-warning)"
            stroke-width="2"
            stroke-dasharray="4 2"
          />
        </svg>

        <!-- 渲染每个格子（位置用 absolute + 计算偏移） -->
        <div
          v-for="cell in cellsToRender"
          :key="cell.key"
          class="absolute flex items-center justify-center rounded select-none"
          :style="{
            left: gridToScreen(cell.x, cell.y).px + 'px',
            top: gridToScreen(cell.x, cell.y).py + 'px',
            width: CELL_PX * scale + 'px',
            height: CELL_PX * scale + 'px',
          }"
          :class="[
            cell.state === 'seat-numbered' ? 'bg-[var(--accent-1)] text-white shadow-sm' : 'bg-[var(--surface-2)] border border-line',
            dragPreviewNums.has(cell.key) ? 'ring-2 ring-orange-400' : ''
          ]"
          @click="(e) => { e.stopPropagation(); const k = cell.key; if (e.shiftKey) { if (selected.has(k)) selected.delete(k); else selected.add(k); } else { if (selected.has(k)) selected.delete(k); else selected.add(k); } }"
          @mousedown.stop="(e) => { const [x, y] = parseKey(cell.key); startDragNumber(e, x, y); }"
        >
          <template v-if="cell.previewNum != null">
            <span class="text-[10px] font-mono font-bold">{{ cell.previewNum }}</span>
          </template>
          <template v-else-if="cell.state === 'seat-numbered'">
            <span class="text-[11px] font-mono font-bold">{{ cell.label }} #{{ seats.get(cell.key)?.seat_no }}</span>
          </template>
          <template v-else-if="cell.state === 'seat-empty'">
            <span class="text-[9px] font-mono text-muted-foreground">{{ cell.label }}</span>
          </template>
        </div>
      </div>

      <!-- 状态栏 -->
      <div class="flex items-center justify-between border-t border-line pt-3 text-xs text-muted-foreground">
        <span>Shift+拖拽 = 批量编号 | 右键/中键 = 平移 | Ctrl/Alt+滚轮 = 缩放</span>
        <div class="flex items-center gap-2">
          <Label class="text-xs">编号方向</Label>
          <select v-model="dragDirection" class="rounded border border-line bg-[var(--surface-1)] px-2 py-1 text-xs">
            <option value="row-major">先行后列</option>
            <option value="col-major">先列后行</option>
          </select>
        </div>
      </div>
    </DialogContent>
  </Dialog>
</template>

<style scoped>
.cursor-crosshair {
  cursor: crosshair;
}
</style>