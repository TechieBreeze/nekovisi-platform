<script setup lang="ts">
import { computed, h, onMounted, ref } from 'vue'

import { FileText, Pencil, Plus, Trash2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { createTemplate, deleteTemplate, listTemplates, updateTemplate } from '@/api/templates'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  ConfirmDialog,
  DataTable,
  EmptyState,
  ErrorState,
  type DataColumn,
} from '@/components/common'
import PageHeader from '@/components/layout/PageHeader.vue'
import type { FieldDef, FieldTemplate } from '@/types/templates'

import FieldEditor from '@/components/templates/FieldEditor.vue'

const templates = ref<FieldTemplate[]>([])
const loading = ref(true)
const errorMessage = ref('')

const dialogOpen = ref(false)
const creating = ref(false)
const editing = ref<FieldTemplate | null>(null)
const editName = ref('')
const editFields = ref<FieldDef[]>([])
const saving = ref(false)

const deleteTarget = ref<FieldTemplate | null>(null)
const deleteOpen = ref(false)
const deleting = ref(false)

async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    templates.value = await listTemplates()
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '加载模板列表失败，请检查网络后重试'
  } finally {
    loading.value = false
  }
}

onMounted(load)

function startCreate() {
  creating.value = true
  editing.value = null
  editName.value = ''
  editFields.value = [{ key: `field_${Date.now()}`, label: '', type: 'text', required: false }]
  dialogOpen.value = true
}

function startEdit(tpl: FieldTemplate) {
  creating.value = false
  editing.value = tpl
  editName.value = tpl.name
  editFields.value = tpl.fields.map((f) => ({ ...f }))
  dialogOpen.value = true
}

function closeDialog() {
  dialogOpen.value = false
  editing.value = null
  creating.value = false
}

function onDialogOpenChange(open: boolean) {
  if (!open) closeDialog()
}

function rowKeyOf(tpl: FieldTemplate): string {
  return String(tpl.id)
}

async function handleSave() {
  if (!editName.value.trim()) {
    toast.error('模板名称不能为空')
    return
  }
  if (editFields.value.length === 0 || editFields.value.some((f) => !f.label.trim())) {
    toast.error('字段不能为空')
    return
  }
  saving.value = true
  try {
    const payload = { name: editName.value.trim(), fields: editFields.value }
    if (creating.value) {
      await createTemplate(payload)
      toast.success('模板已创建')
    } else if (editing.value) {
      await updateTemplate(editing.value.id, payload)
      toast.success('模板已更新')
    }
    closeDialog()
    await load()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '保存失败，请重试')
  } finally {
    saving.value = false
  }
}

async function handleDelete() {
  if (!deleteTarget.value) return
  deleting.value = true
  try {
    await deleteTemplate(deleteTarget.value.id)
    toast.success('模板已删除')
    deleteOpen.value = false
    deleteTarget.value = null
    await load()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '删除失败，请重试')
  } finally {
    deleting.value = false
  }
}

function formatTime(iso: string): string {
  return iso.slice(0, 16).replace('T', ' ')
}

const columns = computed<DataColumn<FieldTemplate>[]>(() => [
  {
    key: 'name',
    header: '模板名称',
    sortable: true,
    className: 'font-medium whitespace-nowrap',
  },
  {
    key: 'field_count',
    header: '字段数',
    align: 'center',
    cell: (tpl) => `${tpl.fields.length} 个字段`,
  },
  {
    key: 'type',
    header: '类型',
    cell: (tpl) =>
      h(
        Badge,
        { variant: tpl.is_builtin ? 'info' : 'neutral' },
        () => (tpl.is_builtin ? '预设' : '自定义'),
      ),
  },
  {
    key: 'updated_at',
    header: '更新时间',
    className: 'whitespace-nowrap text-muted-foreground',
    cell: (tpl) => formatTime(tpl.created_at),
  },
  {
    key: 'actions',
    header: '操作',
    className: 'whitespace-nowrap',
    cell: (tpl) => {
      // 预设模板只读：不显示编辑/删除（05 §4）
      if (tpl.is_builtin) return h('span', { class: 'text-xs text-muted-foreground' }, '预设')
      return h('div', { class: 'flex justify-end gap-1' }, [
        h(
          Button,
          {
            variant: 'ghost',
            size: 'icon',
            class: 'size-8',
            'aria-label': '编辑',
            onClick: () => startEdit(tpl),
          },
          () => h(Pencil, { class: 'size-3.5' }),
        ),
        h(
          Button,
          {
            variant: 'ghost',
            size: 'icon',
            class: 'size-8 text-destructive hover:text-destructive',
            'aria-label': '删除',
            onClick: () => {
              deleteTarget.value = tpl
              deleteOpen.value = true
            },
          },
          () => h(Trash2, { class: 'size-3.5' }),
        ),
      ])
    },
  },
])
</script>

<template>
  <PageHeader title="模板管理" desc="维护报名表字段模板，快速创建报名表">
    <template #actions>
      <Button @click="startCreate">
        <Plus class="size-4" />
        新建模板
      </Button>
    </template>
  </PageHeader>

  <ErrorState
    v-if="errorMessage"
    :message="errorMessage"
    @retry="load"
  />

  <DataTable
    v-else
    :columns="columns"
    :data="templates"
    :loading="loading"
    :row-key="rowKeyOf"
    show-count
    count-prefix="共"
  >
    <template #empty>
      <EmptyState
        :icon="FileText"
        title="暂无模板"
        description="创建模板以便快速新建报名表"
      >
        <template #action>
          <Button size="sm" @click="startCreate">
            <Plus class="size-4" />
            新建模板
          </Button>
        </template>
      </EmptyState>
    </template>
  </DataTable>

  <!-- 新建/编辑对话框 -->
  <Dialog :open="dialogOpen" @update:open="onDialogOpenChange">
    <DialogContent class="max-w-2xl">
      <DialogHeader>
        <DialogTitle>{{ creating ? '新建模板' : `编辑模板 — ${editing?.name ?? ''}` }}</DialogTitle>
        <DialogDescription>配置报名表字段名称、类型与必填规则，可拖拽调整展示顺序。</DialogDescription>
      </DialogHeader>

      <div class="max-h-[65vh] space-y-4 overflow-y-auto pr-1">
        <div class="space-y-1.5">
          <Label for="tpl-name">模板名称</Label>
          <Input
            id="tpl-name"
            v-model="editName"
            placeholder="如：ICPC 三人队伍"
            maxlength="100"
          />
        </div>
        <div class="space-y-1.5">
          <Label>字段定义</Label>
          <FieldEditor v-model="editFields" />
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="saving" @click="closeDialog">取消</Button>
        <Button :disabled="saving" @click="handleSave">
          {{ creating ? '创建' : '保存' }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>

  <!-- 删除确认（04 §4.2：模板删除 = default 级） -->
  <ConfirmDialog
    :open="deleteOpen"
    :title="`删除模板「${deleteTarget?.name ?? ''}」`"
    :description="'删除后无法恢复。已使用该模板创建的报名表不受影响。'"
    :loading="deleting"
    confirm-text="确认删除"
    @update:open="deleteOpen = $event"
    @confirm="handleDelete"
  />
</template>
