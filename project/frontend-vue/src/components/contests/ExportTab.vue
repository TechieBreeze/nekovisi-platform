<script setup lang="ts">
// 比赛详情 · 导出 Tab（05 §8.5）：导出前检查（警告 + 机房统计）+ 导出配置面板
import { computed, onMounted, ref } from 'vue'
import { TriangleAlert } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { exportPrintTable, getExportCheck, getSeatAssignments } from '@/api/contests'
import { getForm } from '@/api/registration'
import { SkeletonTable } from '@/components/common'
import { Select } from '@/components/ui/select'
import type { Contest, ExportCheckResult } from '@/types/contest'

import ExportConfigPanel from './ExportConfigPanel.vue'

const props = defineProps<{
  contestId: number
  contest: Contest
}>()

const formLoading = ref(true)
const formFields = ref<{ key: string; label: string }[]>([])
const rooms = ref<{ id: number; name: string; hasAssignments: boolean }[]>([])
const exportCheck = ref<ExportCheckResult | null>(null)
const isExporting = ref(false)
const accountType = ref<'contest' | 'warmup'>('contest')

const hasAccounts = computed(() => props.contest.account_count > 0)

onMounted(async () => {
  try {
    const [form, seats] = await Promise.all([
      getForm(props.contest.form_id).catch(() => null),
      getSeatAssignments(props.contestId).catch(() => null),
    ])
    formFields.value = (form?.fields ?? []).map((f) => ({ key: f.key, label: f.label }))
    rooms.value = (seats?.rooms ?? []).map((r) => ({
      id: r.room_id,
      name: r.room_name,
      hasAssignments: r.assigned_count > 0,
    }))
  } finally {
    formLoading.value = false
  }
  try {
    exportCheck.value = await getExportCheck(props.contestId)
  } catch {
    /* 检查接口失败不阻塞导出面板 */
  }
})

async function handleExport(format: 'excel' | 'pdf', fields: string[], roomIds: number[] | null) {
  isExporting.value = true
  try {
    await exportPrintTable(props.contestId, props.contest.name, { format, fields, room_ids: roomIds, account_type: accountType.value })
    toast.success('导出成功')
  } catch (err) {
    toast.error(`导出失败：${(err as Error).message}`)
  } finally {
    isExporting.value = false
  }
}
</script>

<template>
  <div class="flex h-full flex-col gap-4">
    <div class="shrink-0">
      <h3 class="text-base font-semibold">导出打印表</h3>
      <p class="text-sm text-muted-foreground">
        按机房分组导出座位号、账号、密码及选手信息，用于现场打印分发。
      </p>
    </div>

    <SkeletonTable v-if="formLoading" :rows="3" />

    <p v-else-if="!hasAccounts" class="text-sm text-muted-foreground">
      暂无账号数据。请先在「账号」标签页生成账号后再导出。
    </p>

    <template v-else>
      <label class="flex items-center gap-3 text-sm">
        账号类型
        <Select v-model="accountType" class="w-36" :options="[{ value: 'contest', label: '正赛账号' }, { value: 'warmup', label: '热身赛账号' }]" />
      </label>
      <!-- 导出前检查警告 -->
      <div v-if="exportCheck && exportCheck.warnings.length > 0" class="space-y-1 rounded-lg border border-warning/30 bg-warning-muted p-3">
        <div class="flex items-center gap-2 text-sm font-medium text-warning">
          <TriangleAlert class="size-4" />
          <span>导出前注意</span>
        </div>
        <p v-for="(w, i) in exportCheck.warnings" :key="i" class="ml-6 text-xs text-warning">
          {{ w }}
        </p>
        <p v-if="exportCheck.room_stats.length > 0" class="ml-6 mt-2 text-xs text-warning">
          机房分配情况：{{ exportCheck.room_stats.map((r) => `${r.room_name} ${r.assigned}/${r.total_seats}`).join('、') }}
        </p>
      </div>

      <ExportConfigPanel
        :form-fields="formFields"
        :saved-fields="contest.export_fields"
        :contest-id="contestId"
        :rooms="rooms"
        :is-exporting="isExporting"
        @export="handleExport"
      />
    </template>
  </div>
</template>
