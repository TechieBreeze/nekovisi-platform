<script setup lang="ts">
// 数据来源 Tab（05 §3.2）：来源列表 ⇄ 来源明细
import { ref } from 'vue'

import { Download, Trash2, Upload } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { deleteBySource, downloadExport, setSourceGroup } from '@/api/registration'
import { ConfirmDialog, EmptyState } from '@/components/common'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
import type { RegistrationForm } from '@/types/registration'

import SourceDetailView from './SourceDetailView.vue'

const props = defineProps<{
  form: RegistrationForm
  formId: number
}>()

const emit = defineEmits<{
  updated: [form?: RegistrationForm]
}>()

const selectedSource = ref<string | null>(null)

// ── 列表视图状态 ──────────────────────────────────────────
const editingGroup = ref<string | null>(null)
const groupValue = ref('')
const selectedSources = ref<Set<string>>(new Set())
const exporting = ref(false)
const deleteTarget = ref<string | null>(null)
const deleting = ref(false)

function toggleSource(source: string) {
  const next = new Set(selectedSources.value)
  if (next.has(source)) next.delete(source)
  else next.add(source)
  selectedSources.value = next
}

function toggleAll(checked: boolean) {
  selectedSources.value = checked ? new Set(props.form.sources) : new Set()
}

function startGroupEdit(source: string) {
  editingGroup.value = source
  groupValue.value = props.form.source_groups[source] || ''
}

async function saveGroup(source: string) {
  try {
    const updated = await setSourceGroup(props.formId, { source, group: groupValue.value.trim() })
    editingGroup.value = null
    toast.success('组别已更新')
    // 本地接管后端返回的最新 form（避免父级异步 fetch 期间 UI 显示旧值）
    emit('updated', updated)
  } catch (err) {
    toastErrorUnlessFrozen(err, '组别更新失败')
  }
}

async function handleExport(source: string) {
  try {
    await downloadExport(props.formId, props.form.name, source)
  } catch {
    toast.error(`导出「${source}」失败`)
  }
}

async function handleBatchExport() {
  if (selectedSources.value.size === 0) return
  exporting.value = true
  let success = 0
  for (const source of selectedSources.value) {
    try {
      await handleExport(source)
      success++
    } catch {
      // 单个失败继续
    }
    // 间隔避免浏览器拦截多个下载
    await new Promise((r) => setTimeout(r, 300))
  }
  exporting.value = false
  selectedSources.value = new Set()
  if (success > 0) toast.success(`已导出 ${success} 个来源`)
}

async function confirmDelete() {
  if (!deleteTarget.value) return
  deleting.value = true
  try {
    if (deleteTarget.value.startsWith('__batch__')) {
      let last: RegistrationForm | undefined
      for (const source of selectedSources.value) {
        last = await deleteBySource(props.formId, source)
      }
      toast.success(`已删除 ${selectedSources.value.size} 个来源`)
      selectedSources.value = new Set()
      if (last) emit('updated', last)
    } else {
      const updated = await deleteBySource(props.formId, deleteTarget.value)
      toast.success(`已删除「${deleteTarget.value}」`)
      emit('updated', updated)
    }
    deleteTarget.value = null
  } catch (err) {
    toastErrorUnlessFrozen(err, '删除失败，请重试')
  } finally {
    deleting.value = false
  }
}
</script>

<template>
  <!-- 明细视图 -->
  <SourceDetailView
    v-if="selectedSource !== null"
    :form="form"
    :form-id="formId"
    :source="selectedSource"
    @back="selectedSource = null"
  />

  <!-- 来源列表 -->
  <div v-else class="space-y-3">
    <div class="flex min-h-8 flex-wrap items-center justify-between gap-2">
      <p class="text-[13px] text-muted-foreground">
        {{
          selectedSources.size > 0
            ? `已选择 ${selectedSources.size} 个来源`
            : '点击来源名称查看和编辑数据。重新导入相同来源会替换旧数据。'
        }}
      </p>
      <div v-if="selectedSources.size > 0" class="flex items-center gap-2">
        <Button size="sm" variant="outline" class="h-7 text-xs" :disabled="exporting" @click="handleBatchExport">
          <Download class="size-3.5" />
          {{ exporting ? '导出中...' : '批量导出' }}
        </Button>
        <Button
          size="sm"
          variant="destructive"
          class="h-7 text-xs"
          :disabled="props.form.frozen"
          :title="props.form.frozen ? '该报名表已被归档比赛冻结' : undefined"
          @click="deleteTarget = `__batch__${selectedSources.size}`"
        >
          <Trash2 class="size-3.5" />
          批量删除
        </Button>
      </div>
    </div>

    <EmptyState
      v-if="form.sources.length === 0"
      :icon="Upload"
      title="暂无数据来源"
      description="点击上方「添加选手」按钮，选择「新建来源」并通过 CSV/Excel 批量导入"
    />

    <div v-else class="overflow-hidden rounded-lg border bg-card">
      <table class="w-full text-[13px]">
        <thead class="bg-muted/80">
          <tr>
            <th class="w-10 px-3 py-2.5">
              <Checkbox
                aria-label="全选来源"
                :model-value="selectedSources.size === form.sources.length"
                @update:model-value="toggleAll(!!$event)"
              />
            </th>
            <th class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">来源名称</th>
            <th class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">组别</th>
            <th class="px-3 py-2.5 text-left text-xs font-medium text-muted-foreground">记录数</th>
            <th class="w-[100px] px-3 py-2.5 text-right text-xs font-medium text-muted-foreground">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr
            v-for="source in form.sources"
            :key="source"
            class="cursor-pointer border-t transition-colors hover:bg-muted/40"
            @click="selectedSource = source"
          >
            <td class="px-3 py-2" @click.stop>
              <Checkbox
                :aria-label="`选择来源 ${source}`"
                :model-value="selectedSources.has(source)"
                @update:model-value="toggleSource(source)"
              />
            </td>
            <td class="px-3 py-2 font-medium">{{ source }}</td>
            <td class="px-3 py-2" @click.stop>
              <div v-if="editingGroup === source" class="flex items-center gap-1">
                <Input
                  v-model="groupValue"
                  class="h-7 w-32 text-[13px]"
                  placeholder="输入组别"
                  @keydown.enter.prevent="saveGroup(source)"
                  @keydown.esc="editingGroup = null"
                />
                <Button variant="ghost" size="sm" class="h-7 px-2" aria-label="保存组别" @click="saveGroup(source)">
                  ✓
                </Button>
              </div>
              <span
                v-else
                class="inline-block min-w-[60px] rounded px-2 py-0.5 text-[13px]"
                :class="form.frozen ? 'cursor-not-allowed opacity-60' : 'cursor-pointer hover:bg-muted'"
                :title="form.frozen ? '该报名表已被归档比赛冻结' : '点击修改组别'"
                @click="form.frozen ? undefined : startGroupEdit(source)"
              >
                {{ form.source_groups[source] || '未设置' }}
              </span>
            </td>
            <td class="px-3 py-2 text-muted-foreground">{{ form.source_counts[source] ?? 0 }}</td>
            <td class="px-3 py-2">
              <div class="flex justify-end gap-1" @click.stop>
                <Button variant="ghost" size="icon" class="size-8" aria-label="导出" @click="handleExport(source)">
                  <Download class="size-3.5" />
                </Button>
                <Button
                  variant="ghost"
                  size="icon"
                  class="size-8 text-destructive hover:text-destructive"
                  aria-label="删除来源"
                  :disabled="props.form.frozen"
                  :title="props.form.frozen ? '该报名表已被归档比赛冻结' : undefined"
                  @click="deleteTarget = source"
                >
                  <Trash2 class="size-3.5" />
                </Button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <!-- 删除确认（ConfirmDialog danger 级） -->
    <ConfirmDialog
      :open="deleteTarget !== null"
      :title="deleteTarget?.startsWith('__batch__') ? `删除选中的 ${selectedSources.size} 个来源` : `删除来源「${deleteTarget ?? ''}」`"
      danger-level="danger"
      :warning="'其所有数据将被删除；如果有关联比赛，相关选手的座位分配和未推送账号将被一并清理。此操作不可撤销。'"
      confirm-text="确认删除"
      :loading="deleting"
      @update:open="deleteTarget = $event ? deleteTarget : null"
      @confirm="confirmDelete"
    />
  </div>
</template>
