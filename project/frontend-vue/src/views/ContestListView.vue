<script setup lang="ts">
// 比赛列表 /contests（05 §7）：状态筛选 + 状态徽标 + 进度列 + 新建/操作
import { computed, h, onMounted, ref, watch } from 'vue'
import { Trash2 } from 'lucide-vue-next'
import { useRouter } from 'vue-router'
import { toast } from 'vue-sonner'

import { deleteContest, getContest, getSeatAssignments, listContests } from '@/api/contests'
import { ConfirmDialog, DataTable, EmptyState, StatusBadge } from '@/components/common'
import type { DataColumn } from '@/components/common'
import PageHeader from '@/components/layout/PageHeader.vue'
import { Button } from '@/components/ui/button'
import {
  CONTEST_STATUS_LABELS,
  type ContestListItem,
  type ContestStatus,
} from '@/types/contest'

import ContestCreateDialog from '@/components/contests/ContestCreateDialog.vue'
import SegmentedControl from '@/components/contests/SegmentedControl.vue'

interface ContestListRow extends ContestListItem {
  /** 详情接口补充字段（并行拉取，失败则为 undefined） */
  assigned_count?: number
  account_count?: number
  seat_total?: number
}

const router = useRouter()

const rows = ref<ContestListRow[]>([])
const loading = ref(true)
const error = ref('')
const statusFilter = ref('all')
const createOpen = ref(false)
const deleteTarget = ref<ContestListRow | null>(null)
const deleteOpen = ref(false)
const deleting = ref(false)

const statusOptions = computed(() => {
  const counts: Record<string, number> = { all: rows.value.length }
  for (const r of rows.value) counts[r.status] = (counts[r.status] ?? 0) + 1
  const baseStatuses: ContestStatus[] = ['preparing', 'running', 'finished']
  if ((counts.archiving ?? 0) > 0) baseStatuses.push('archiving')
  baseStatuses.push('archived')
  return [
    { value: 'all', label: '全部', count: counts.all },
    ...baseStatuses.map((s) => ({
      value: s,
      label: CONTEST_STATUS_LABELS[s],
      count: counts[s] ?? 0,
    })),
  ]
})

const filtered = computed(() =>
  statusFilter.value === 'all' ? rows.value : rows.value.filter((r) => r.status === statusFilter.value),
)

async function load() {
  loading.value = true
  error.value = ''
  try {
    const list = await listContests()
    rows.value = list
    // 进度列补充：并行拉取详情（assigned/account）与座位分配（seat_total），失败降级为仅人数
    if (list.length > 0 && list.length <= 60) {
      const enriched = await Promise.allSettled(
        list.map(async (item) => {
          const [detail, seats] = await Promise.all([getContest(item.id), getSeatAssignments(item.id)])
          return {
            id: item.id,
            assigned_count: detail.assigned_count,
            account_count: detail.account_count,
            seat_total: seats.rooms.reduce((sum, r) => sum + r.total_seats, 0),
          }
        }),
      )
      const map = new Map<number, Partial<ContestListRow>>()
      enriched.forEach((res, i) => {
        if (res.status === 'fulfilled') map.set(list[i].id, res.value)
      })
      rows.value = list.map((r) => ({ ...r, ...map.get(r.id) }))
    }
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)

function navigate(id: number) {
  void router.push(`/contests/${id}`)
}

async function handleDelete() {
  if (!deleteTarget.value) return
  deleting.value = true
  try {
    await deleteContest(deleteTarget.value.id)
    toast.success('比赛已删除')
    deleteOpen.value = false
    deleteTarget.value = null
    await load()
  } catch (err) {
    toast.error(`删除失败：${(err as Error).message}`)
  } finally {
    deleting.value = false
  }
}

const actionCol = (row: ContestListRow) =>
  h('div', { class: 'flex items-center gap-1' }, [
    h(
      Button,
      {
        variant: 'outline',
        size: 'sm',
        onClick: (e: MouseEvent) => {
          e.stopPropagation()
          navigate(row.id)
        },
      },
      { default: () => (row.status === 'finished' || row.status === 'archived' ? '查看' : '管理') },
    ),
    h(
      Button,
      {
        variant: 'ghost',
        size: 'icon',
        class: 'size-7 text-destructive hover:text-destructive',
        'aria-label': `删除比赛 ${row.name}`,
        onClick: (e: MouseEvent) => {
          e.stopPropagation()
          deleteTarget.value = row
          deleteOpen.value = true
        },
      },
      { default: () => h(Trash2, { class: 'size-3.5' }) },
    ),
  ])

const progressCell = (row: ContestListRow) => {
  const parts = [`${row.registration_count} 人`]
  if (row.assigned_count !== undefined) {
    parts.push(`座位 ${row.assigned_count}${row.seat_total !== undefined ? `/${row.seat_total}` : ''}`)
  }
  if (row.account_count !== undefined) parts.push(`账号 ${row.account_count}`)
  return h('span', { class: 'text-muted-foreground' }, parts.join(' · '))
}

const columns: DataColumn<ContestListRow>[] = [
  {
    key: 'name',
    header: '比赛名称',
    sortable: true,
    cell: (row) => h('span', { class: 'font-medium text-foreground' }, row.name),
  },
  { key: 'form_name', header: '报名表', sortable: true },
  {
    key: 'status',
    header: '状态',
    sortable: true,
    className: 'whitespace-nowrap',
    cell: (row) => h(StatusBadge, { status: row.status }),
  },
  {
    key: 'progress',
    header: '选手数 / 进度',
    accessor: (row) => row.registration_count,
    cell: progressCell,
  },
  {
    key: 'created_at',
    header: '创建时间',
    sortable: true,
    accessor: (row) => row.created_at,
    className: 'whitespace-nowrap font-mono text-xs text-muted-foreground',
    cell: (row) => new Date(row.created_at).toLocaleDateString(),
  },
  {
    key: 'actions',
    header: '操作',
    className: 'whitespace-nowrap',
    cell: actionCol,
  },
]
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="比赛管理" desc="创建比赛后可管理座位分配、账号生成和 OJ 同步">
      <template #actions>
        <Button @click="createOpen = true">
          <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" class="size-4">
            <path d="M5 12h14" /><path d="M12 5v14" />
          </svg>
          创建比赛
        </Button>
      </template>
    </PageHeader>

    <!-- 状态筛选（SegmentedControl） -->
    <SegmentedControl v-model="statusFilter" :options="statusOptions" />

    <DataTable
      :columns="columns"
      :data="filtered"
      :loading="loading"
      :error="error !== ''"
      :error-message="error"
      :pagination="filtered.length > 20"
      :show-count="true"
      count-prefix="共"
      :on-row-click="(row: ContestListRow) => navigate(row.id)"
      @retry="load"
    >
      <template #empty>
        <EmptyState
          title="暂无比赛"
          description="创建比赛后可管理座位分配、账号生成和 OJ 同步。点击「创建比赛」开始。"
        />
      </template>
    </DataTable>

    <ContestCreateDialog v-model:open="createOpen" @created="load" />

    <ConfirmDialog
      v-model:open="deleteOpen"
      title="删除比赛"
      :description="`删除比赛「${deleteTarget?.name ?? ''}」？`"
      warning="其所有数据（座位分配、账号等）将一并删除，此操作不可撤销。"
      danger-level="danger"
      confirm-text="确认删除"
      :loading="deleting"
      @confirm="handleDelete"
    />
  </div>
</template>
