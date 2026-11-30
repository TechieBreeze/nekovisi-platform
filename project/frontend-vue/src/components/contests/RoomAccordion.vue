<script setup lang="ts">
// 座位分配 · 机房折叠组（05 §8.3 RoomAccordion）：折叠头 = 机房名 + 已分配/总数 + 进度条；展开 = 2D 平面排座图 + 座位明细表
import { computed, ref } from 'vue'
import { ChevronRight, LayoutGrid, Table2, TriangleAlert } from 'lucide-vue-next'

import { cn } from '@/lib/utils'
import type { RoomAssignmentGroup, RoomLayoutSeat, SeatAssignment } from '@/types/contest'

const props = withDefaults(
  defineProps<{
    rooms: RoomAssignmentGroup[]
    unassignedCount: number
    sourceGroups?: Record<string, string>
  }>(),
  { sourceGroups: () => ({}) },
)

const expanded = ref<Set<number>>(new Set())
const viewMode = ref<Record<number, 'map' | 'table' | 'both'>>({})
const highlightedSeatId = ref<number | null>(null)

const isEmpty = computed(() => props.rooms.length === 0 && props.unassignedCount === 0)

function toggle(roomId: number) {
  const next = new Set(expanded.value)
  if (next.has(roomId)) next.delete(roomId)
  else next.add(roomId)
  expanded.value = next
}

function getRoomViewMode(room: RoomAssignmentGroup): 'map' | 'table' | 'both' {
  if (!room.seats || room.seats.length === 0) return 'table'
  return viewMode.value[room.room_id] ?? 'both'
}

function setRoomViewMode(roomId: number, mode: 'map' | 'table' | 'both') {
  viewMode.value = { ...viewMode.value, [roomId]: mode }
}

function displayName(data: Record<string, string> | undefined): string {
  return data?.['姓名'] ?? data?.['name'] ?? data?.['team_name'] ?? '-'
}

function displayGroup(data: Record<string, string> | undefined): string {
  if (!data) return '-'
  const source = data['__source__'] ?? ''
  return (source && props.sourceGroups[source] ? props.sourceGroups[source] : '') ||
    data['组别'] ||
    data['group'] ||
    '-'
}

function displaySchool(data: Record<string, string> | undefined): string {
  return data?.['学校'] ?? data?.['school'] ?? '-'
}

function roomPercent(room: RoomAssignmentGroup): number {
  return room.total_seats > 0 ? Math.round((room.assigned_count / room.total_seats) * 100) : 0
}

// 组别配色（2D 平面图按组别着不同色，便于核查跨区/分组分布）
const GROUP_PALETTE = [
  { bg: 'bg-sky-500/90 text-white border-sky-600', dot: 'bg-sky-500' },
  { bg: 'bg-emerald-500/90 text-white border-emerald-600', dot: 'bg-emerald-500' },
  { bg: 'bg-violet-500/90 text-white border-violet-600', dot: 'bg-violet-500' },
  { bg: 'bg-rose-500/90 text-white border-rose-600', dot: 'bg-rose-500' },
  { bg: 'bg-amber-500/90 text-white border-amber-600', dot: 'bg-amber-500' },
]

function buildRoomMap(room: RoomAssignmentGroup) {
  const seats = room.seats ?? []
  if (seats.length === 0) return null
  let minX = Infinity, minY = Infinity, maxX = -Infinity, maxY = -Infinity
  const seatByCoord = new Map<string, RoomLayoutSeat>()
  for (const s of seats) {
    if (s.x < minX) minX = s.x
    if (s.y < minY) minY = s.y
    if (s.x > maxX) maxX = s.x
    if (s.y > maxY) maxY = s.y
    seatByCoord.set(`${s.x},${s.y}`, s)
  }
  const assignBySeatId = new Map<number, SeatAssignment>()
  const groupColors = new Map<string, (typeof GROUP_PALETTE)[number]>()
  for (const a of room.assignments) {
    assignBySeatId.set(a.seat_id, a)
    const g = displayGroup(a.registration_data)
    if (!groupColors.has(g)) {
      groupColors.set(g, GROUP_PALETTE[groupColors.size % GROUP_PALETTE.length])
    }
  }
  return {
    minX,
    minY,
    cols: maxX - minX + 1,
    rows: maxY - minY + 1,
    seatByCoord,
    assignBySeatId,
    groupColors,
  }
}

function cellSeat(map: NonNullable<ReturnType<typeof buildRoomMap>>, lx: number, ly: number): RoomLayoutSeat | undefined {
  return map.seatByCoord.get(`${map.minX + lx - 1},${map.minY + ly - 1}`)
}

function cellTitle(seat: RoomLayoutSeat, assignment: SeatAssignment | undefined): string {
  if (seat.seat_no == null) return `坐标 (${seat.x},${seat.y}) · 未编号/故障占位座（排座自动跳过）`
  if (!assignment) return `座位 #${seat.seat_no} · 空座`
  const g = displayGroup(assignment.registration_data)
  const school = displaySchool(assignment.registration_data)
  const name = displayName(assignment.registration_data)
  return `座位 #${seat.seat_no} · ${school} - ${name}（${g}）`
}
</script>

<template>
  <div v-if="isEmpty" class="rounded-lg border border-dashed p-8 text-center text-sm text-muted-foreground">
    暂无分配数据，请先配置组别映射后执行座位分配。
  </div>

  <div v-else class="space-y-2">
    <div v-for="room in rooms" :key="room.room_id" class="overflow-hidden rounded-lg border bg-card">
      <button
        type="button"
        class="flex w-full items-center justify-between gap-3 px-4 py-3 text-left transition-colors hover:bg-muted/50"
        :aria-expanded="expanded.has(room.room_id)"
        @click="toggle(room.room_id)"
      >
        <div class="flex min-w-0 flex-1 items-center gap-2">
          <ChevronRight :class="cn('size-4 shrink-0 text-muted-foreground transition-transform', expanded.has(room.room_id) && 'rotate-90')" />
          <h4 class="text-sm font-semibold">{{ room.room_name }}</h4>
          <span class="shrink-0 text-xs text-muted-foreground">
            已分配 {{ room.assigned_count }} / {{ room.total_seats }} 座
          </span>
        </div>
        <div class="h-1.5 w-28 shrink-0 overflow-hidden rounded-full bg-muted">
          <div
            class="h-full rounded-full bg-primary transition-all duration-300"
            :style="{ width: `${roomPercent(room)}%` }"
          />
        </div>
      </button>

      <div v-if="expanded.has(room.room_id)" class="border-t">
        <!-- 视图切换栏（仅当机房有 2D 坐标时显示） -->
        <div
          v-if="room.seats && room.seats.length > 0"
          class="flex flex-wrap items-center justify-between gap-2 border-b bg-muted/30 px-4 py-2 text-xs"
        >
          <div class="flex flex-wrap items-center gap-3 text-muted-foreground">
            <template v-for="[gName, palette] in (buildRoomMap(room)?.groupColors ?? new Map())" :key="gName">
              <span class="inline-flex items-center gap-1">
                <span :class="cn('inline-block size-2.5 rounded-sm', palette.dot)" />
                {{ gName }}
              </span>
            </template>
            <span class="inline-flex items-center gap-1">
              <span class="inline-block size-2.5 rounded-sm border border-border bg-background" />
              空座
            </span>
            <span class="inline-flex items-center gap-1">
              <span class="inline-block size-2.5 rounded-sm border border-dashed border-muted-foreground/60 bg-muted" />
              故障/占位
            </span>
          </div>
          <div class="inline-flex items-center rounded-md border bg-background p-0.5">
            <button
              type="button"
              :class="cn('inline-flex items-center gap-1 rounded px-2 py-0.5 text-[11px] transition-colors', getRoomViewMode(room) !== 'table' ? 'bg-primary text-primary-foreground' : 'text-muted-foreground hover:text-foreground')"
              @click="setRoomViewMode(room.room_id, getRoomViewMode(room) === 'map' ? 'both' : 'map')"
            >
              <LayoutGrid class="size-3" />
              平面图
            </button>
            <button
              type="button"
              :class="cn('inline-flex items-center gap-1 rounded px-2 py-0.5 text-[11px] transition-colors', getRoomViewMode(room) !== 'map' ? 'bg-primary text-primary-foreground' : 'text-muted-foreground hover:text-foreground')"
              @click="setRoomViewMode(room.room_id, getRoomViewMode(room) === 'table' ? 'both' : 'table')"
            >
              <Table2 class="size-3" />
              明细表
            </button>
          </div>
        </div>

        <!-- 2D 不规则分段平面排座图 -->
        <div
          v-if="room.seats && room.seats.length > 0 && getRoomViewMode(room) !== 'table'"
          class="overflow-x-auto border-b bg-muted/15 p-4"
        >
          <template v-for="rmap in [buildRoomMap(room)]" :key="room.room_id">
            <div
              v-if="rmap"
              class="mx-auto inline-grid gap-1.5"
              :style="{
                gridTemplateColumns: `repeat(${rmap.cols}, 34px)`,
                gridTemplateRows: `repeat(${rmap.rows}, 34px)`,
              }"
            >
              <template v-for="ly in rmap.rows" :key="ly">
                <template v-for="lx in rmap.cols" :key="`${lx}-${ly}`">
                  <button
                    v-if="cellSeat(rmap, lx, ly)"
                    type="button"
                    :title="cellTitle(cellSeat(rmap, lx, ly)!, rmap.assignBySeatId.get(cellSeat(rmap, lx, ly)!.id))"
                    :style="{ gridColumn: lx, gridRow: ly }"
                    :class="cn(
                      'flex flex-col items-center justify-center rounded-md border font-mono text-[10px] leading-none transition-all',
                      cellSeat(rmap, lx, ly)!.seat_no == null
                        ? 'cursor-default border-dashed border-muted-foreground/45 bg-muted/70 text-muted-foreground/70'
                        : rmap.assignBySeatId.has(cellSeat(rmap, lx, ly)!.id)
                          ? [
                              rmap.groupColors.get(displayGroup(rmap.assignBySeatId.get(cellSeat(rmap, lx, ly)!.id)!.registration_data))?.bg ?? 'bg-primary text-primary-foreground border-primary',
                              'shadow-xs hover:scale-105',
                            ]
                          : 'border-border bg-background text-muted-foreground hover:border-primary/50',
                      highlightedSeatId === cellSeat(rmap, lx, ly)!.id && 'ring-2 ring-foreground ring-offset-1',
                    )"
                    @click="highlightedSeatId = highlightedSeatId === cellSeat(rmap, lx, ly)!.id ? null : cellSeat(rmap, lx, ly)!.id"
                  >
                    <span class="font-bold">{{ cellSeat(rmap, lx, ly)!.seat_no ?? '×' }}</span>
                    <span
                      v-if="rmap.assignBySeatId.has(cellSeat(rmap, lx, ly)!.id)"
                      class="mt-0.5 max-w-[30px] truncate text-[8px] font-sans opacity-90"
                    >{{ displayName(rmap.assignBySeatId.get(cellSeat(rmap, lx, ly)!.id)!.registration_data) }}</span>
                  </button>
                </template>
              </template>
            </div>
          </template>
        </div>

        <!-- 明细表（按座位号递增排序） -->
        <template v-if="getRoomViewMode(room) !== 'map'">
          <div v-if="room.assignments.length > 0" class="max-h-72 overflow-auto">
            <table class="w-full text-[13px]">
              <thead class="sticky top-0 z-10 bg-muted/80">
                <tr class="border-b">
                  <th class="w-24 px-3 py-2 text-left text-xs font-medium text-muted-foreground">座位号</th>
                  <th class="px-3 py-2 text-left text-xs font-medium text-muted-foreground">姓名</th>
                  <th class="px-3 py-2 text-left text-xs font-medium text-muted-foreground">组别</th>
                  <th class="px-3 py-2 text-left text-xs font-medium text-muted-foreground">学校</th>
                </tr>
              </thead>
              <tbody>
                <tr
                  v-for="a in room.assignments"
                  :key="a.id"
                  :class="cn(
                    'cursor-pointer border-b transition-colors duration-100 last:border-0 hover:bg-muted/40',
                    highlightedSeatId === a.seat_id && 'bg-primary/10',
                  )"
                  @click="highlightedSeatId = highlightedSeatId === a.seat_id ? null : a.seat_id"
                >
                  <td class="px-3 py-2 font-mono text-sm">{{ a.seat_label }}</td>
                  <td class="px-3 py-2">{{ displayName(a.registration_data) }}</td>
                  <td class="px-3 py-2">{{ displayGroup(a.registration_data) }}</td>
                  <td class="px-3 py-2">{{ displaySchool(a.registration_data) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <div v-else class="px-4 py-6 text-center text-sm text-muted-foreground">该机房暂无分配</div>
        </template>
      </div>
    </div>

    <div v-if="unassignedCount > 0" class="flex items-start gap-2 rounded-lg border border-warning/30 bg-warning-muted px-4 py-3">
      <TriangleAlert class="mt-0.5 size-4 shrink-0 text-warning" />
      <p class="text-sm text-warning">
        还有 <span class="font-semibold">{{ unassignedCount }}</span> 名选手未分配座位
      </p>
    </div>
  </div>
</template>
