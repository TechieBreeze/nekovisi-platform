<script setup lang="ts">
// 比赛详情 · 座位分配 Tab（05 §8.3）：分配模式 + [分配座位] + [重新分配]（ConfirmDialog danger）+ RoomAccordion
import { computed, onMounted, ref } from 'vue'
import { toast } from 'vue-sonner'

import { assignSeats, getContest, getSeatAssignments } from '@/api/contests'
import { getForm } from '@/api/registration'
import { ConfirmDialog, SkeletonTable } from '@/components/common'
import { Button } from '@/components/ui/button'
import { Select } from '@/components/ui/select'
import { assignableIssueLabel } from '@/constants/roomAssignability'
import type { Contest, SeatAssignmentsResponse } from '@/types/contest'

import RoomAccordion from './RoomAccordion.vue'

const props = defineProps<{
  contestId: number
  contest: Contest
}>()

const emit = defineEmits<{
  /** 分配座位后通知父级刷新 — payload 为最新 contest（避免父级 fetch 期间 UI 显示旧值） */
  updated: [contest?: Contest]
}>()

const data = ref<SeatAssignmentsResponse | null>(null)
const loading = ref(true)
const assigning = ref(false)
const mode = ref('sequential')
const reassignOpen = ref(false)
const sourceGroups = ref<Record<string, string>>({})
const assignErrors = ref<string[]>([])

const canAssign = computed(() => props.contest.status === 'preparing' || props.contest.status === 'running')
const canReassign = computed(() => props.contest.status === 'preparing')

/** 比赛关联的所有机房是否都可分配（assignable=true） */
const allRoomsAssignable = computed(() => {
  const rooms = data.value?.rooms ?? []
  if (rooms.length === 0) return null // 加载中或无机房，不展示警告
  return rooms.every((r) => r.assignable !== false)
})

/** 不可分配的机房列表（assignable=false） — 用于内联警告 */
const blockedRooms = computed<BlockedRoom[]>(() =>
  (data.value?.rooms ?? [])
    .filter((r) => r.assignable === false)
    .map((r) => ({ name: r.room_name, issue: r.assignable_issue ?? null })),
)

type AssignableIssue = 'empty' | 'no_numbers' | 'duplicate_numbers'
type BlockedRoom = { name: string; issue: AssignableIssue | null }

async function load() {
  loading.value = true
  try {
    const [seats, form] = await Promise.all([
      getSeatAssignments(props.contestId),
      getForm(props.contest.form_id).catch(() => null),
    ])
    data.value = seats
    if (form) sourceGroups.value = form.source_groups ?? {}
  } catch (err) {
    toast.error(`加载座位分配失败：${(err as Error).message}`)
  } finally {
    loading.value = false
  }
}

onMounted(load)

async function handleAssign(force = false) {
  assigning.value = true
  assignErrors.value = []
  try {
    const result = await assignSeats(props.contestId, { force, mode: mode.value })
    if (force) {
      if (result.errors.length > 0 && result.assigned_count === 0) {
        toast.error('重新分配失败，原有座位分配保持不变')
      } else {
        toast.success(`座位重新分配完成：共分配 ${result.assigned_count} 人`)
      }
      reassignOpen.value = false
    } else if (result.assigned_count > 0) {
      toast.success(`座位分配完成：共分配 ${result.assigned_count} 人`)
    } else if (result.errors.length === 0) {
      toast.info('没有需要分配的选手')
    }
    // 业务错误内联展示（持久 banner），不只 toast 防止一闪而过被忽略
    if (result.errors.length > 0) {
      assignErrors.value = result.errors
    }
    await load()
    // emit 完整 contest 让父级 refresh(payload) 直接接管，避免 1-2s 旧值闪烁
    try {
      const fresh = await getContest(props.contestId)
      emit('updated', fresh)
    } catch {
      // n4 修复：catch 块不要 emit props.contest（旧数据）— 父级维持原状态
      // 但分配本身已成功，必须给用户反馈：否则用户完全感知不到这次 fetch 失败，
      // 看到的还是旧数据，会以为"分配没生效"而重复点。
      toast.warning('分配成功，但刷新比赛详情失败，请刷新页面查看最新座位')
    }
  } catch (err) {
    toast.error(`${force ? '重新分配' : '分配'}失败：${(err as Error).message}`)
    if (force) reassignOpen.value = false
  } finally {
    assigning.value = false
  }
}
</script>

<template>
  <div class="space-y-4">
    <!-- 机房不可分配警告（持久 banner，对齐 RoomCard.assignableIssue） -->
    <div
      v-if="blockedRooms.length > 0"
      class="rounded-md border border-amber-500/50 bg-amber-500/10 px-4 py-3 text-sm"
      role="alert"
    >
      <div class="flex items-start gap-2">
        <span class="font-medium text-amber-700 dark:text-amber-400">
          有 {{ blockedRooms.length }} 个机房不可用于分配：
        </span>
        <ul class="list-disc pl-4 text-amber-700/90 dark:text-amber-300/90 space-y-1">
          <li v-for="(r, i) in blockedRooms" :key="i">
            「{{ r.name }}」— {{ assignableIssueLabel(r.issue) }}
          </li>
        </ul>
      </div>
      <p class="mt-2 text-xs text-muted-foreground">
        请到「机房管理」检查座位与编号后，再到「座位分配」分配。
      </p>
    </div>

    <!-- 分配错误内联 banner（持久显示，避免 toast 一闪而过被忽略） -->
    <div
      v-if="assignErrors.length > 0"
      class="rounded-md border border-destructive/50 bg-destructive/10 px-4 py-3 text-sm"
      role="alert"
    >
      <div class="flex items-start gap-2">
        <span class="text-destructive font-medium">分配失败：</span>
        <ul class="list-disc pl-4 space-y-1 text-destructive/90">
          <li v-for="(err, i) in assignErrors" :key="i">{{ err }}</li>
        </ul>
      </div>
      <p class="mt-2 text-xs text-muted-foreground">
        请到「概览」tab 配置组别-机房映射后再试。
      </p>
      <button
        type="button"
        class="mt-2 text-xs underline text-muted-foreground hover:text-foreground"
        @click="assignErrors = []"
      >
        收起
      </button>
    </div>

    <!-- 操作行 -->
    <div class="flex flex-wrap items-center gap-3">
      <template v-if="canAssign">
        <Select
          v-model="mode"
          :options="[
            { value: 'random', label: '随机分配' },
            { value: 'sequential', label: '顺序分配' },
            { value: 'row_spaced', label: '同排间隔（左右不相邻）' },
            { value: 'grid_spaced', label: '棋盘间隔（前后左右不相邻）' },
          ]"
          class="w-56"
        />
        <Button
          :disabled="assigning || allRoomsAssignable === false"
          :title="
            allRoomsAssignable === false
              ? '有机房不可用于分配，请先在「机房管理」修复'
              : '按当前模式分配座位'
          "
          @click="handleAssign(false)"
        >
          {{ assigning ? '分配中...' : '分配座位' }}
        </Button>
      </template>
      <Button
        v-if="canReassign"
        variant="outline"
        :disabled="assigning || allRoomsAssignable === false"
        :title="
          allRoomsAssignable === false
            ? '有机房不可用于分配，请先在「机房管理」修复'
            : '清除当前所有座位分配并重新分配'
        "
        @click="reassignOpen = true"
      >
        重新分配
      </Button>
      <span v-if="!canAssign && !canReassign" class="text-sm text-muted-foreground">
        比赛已结束/归档，座位分配只读。
      </span>
    </div>

    <!-- 结果 -->
    <SkeletonTable v-if="loading" :rows="4" />
    <RoomAccordion
      v-else
      :rooms="data?.rooms ?? []"
      :unassigned-count="data?.unassigned_count ?? 0"
      :source-groups="sourceGroups"
    />

    <!-- 重新分配确认（danger） -->
    <ConfirmDialog
      v-model:open="reassignOpen"
      title="重新分配座位"
      description="将清除当前所有座位分配并重新分配。"
      warning="已推送的账号关联不受影响。确认继续？"
      danger-level="danger"
      confirm-text="确认重新分配"
      :loading="assigning"
      @confirm="handleAssign(true)"
    />
  </div>
</template>
