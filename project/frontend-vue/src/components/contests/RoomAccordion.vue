<script setup lang="ts">
// 座位分配 · 机房折叠组（05 §8.3 RoomAccordion）：折叠头 = 机房名 + 已分配/总数 + 进度条；展开 = 座位明细表
import { computed, ref } from 'vue'
import { ChevronRight, TriangleAlert } from 'lucide-vue-next'

import { cn } from '@/lib/utils'
import type { RoomAssignmentGroup } from '@/types/contest'

const props = withDefaults(
  defineProps<{
    rooms: RoomAssignmentGroup[]
    unassignedCount: number
    sourceGroups?: Record<string, string>
  }>(),
  { sourceGroups: () => ({}) },
)

const expanded = ref<Set<number>>(new Set())

const isEmpty = computed(() => props.rooms.length === 0 && props.unassignedCount === 0)

function toggle(roomId: number) {
  const next = new Set(expanded.value)
  if (next.has(roomId)) next.delete(roomId)
  else next.add(roomId)
  expanded.value = next
}

function displayName(data: Record<string, string> | undefined): string {
  return data?.['姓名'] ?? data?.['name'] ?? '-'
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
        <div v-if="room.assignments.length > 0" class="max-h-64 overflow-auto">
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
              <tr v-for="a in room.assignments" :key="a.id" class="border-b transition-colors duration-100 last:border-0 hover:bg-muted/40">
                <td class="px-3 py-2 font-mono text-sm">{{ a.seat_label }}</td>
                <td class="px-3 py-2">{{ displayName(a.registration_data) }}</td>
                <td class="px-3 py-2">{{ displayGroup(a.registration_data) }}</td>
                <td class="px-3 py-2">{{ displaySchool(a.registration_data) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-else class="px-4 py-6 text-center text-sm text-muted-foreground">该机房暂无分配</div>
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
