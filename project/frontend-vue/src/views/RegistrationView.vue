<script setup lang="ts">
// 报名管理（05 §3）：/registration 列表（卡片网格）+ /registration/:formId 详情（汇总表/数据来源）
import { computed, onMounted, ref, watch } from 'vue'

import {
  ArrowLeft,
  ClipboardList,
  Database,
  Pencil,
  Plus,
  Save,
  Table as TableIcon,
  Trash2,
  Upload,
} from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'
import { toast } from 'vue-sonner'

import { deleteForm, getForm, listForms } from '@/api/registration'
import { createTemplate } from '@/api/templates'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import {
  ConfirmDialog,
  EmptyState,
  ErrorState,
  SkeletonList,
  SkeletonTable,
} from '@/components/common'
import PageHeader from '@/components/layout/PageHeader.vue'
import type { RegistrationForm } from '@/types/registration'

import AddRecordDialog from '@/components/registration/AddRecordDialog.vue'
import CreateFormDialog from '@/components/registration/CreateFormDialog.vue'
import EditFieldsDialog from '@/components/registration/EditFieldsDialog.vue'
import ExportDropdown from '@/components/registration/ExportDropdown.vue'
import ImportDialog from '@/components/registration/ImportDialog.vue'
import RegistrationTable from '@/components/registration/RegistrationTable.vue'
import SourcesTab from '@/components/registration/SourcesTab.vue'

const route = useRoute()
const router = useRouter()

const formId = computed<number | undefined>(() => {
  const raw = route.params.formId
  if (Array.isArray(raw)) return undefined
  const n = Number(raw)
  return Number.isFinite(n) && n > 0 ? n : undefined
})

const list = ref<RegistrationForm[]>([])
const listLoading = ref(true)
const listError = ref('')
const createOpen = ref(false)

const form = ref<RegistrationForm | null>(null)
const detailLoading = ref(true)
const detailError = ref('')
const activeTab = ref<'summary' | 'sources'>('summary')

const addOpen = ref(false)
const editFieldsOpen = ref(false)
const importOpen = ref(false)

const deleteTarget = ref<RegistrationForm | null>(null)
const deleteOpen = ref(false)
const deleting = ref(false)

const templateName = ref('')
const templateDialogOpen = ref(false)
const templateForm = ref<RegistrationForm | null>(null)
const savingTemplate = ref(false)

// ── 列表 ──────────────────────────────────────────────────
async function loadList() {
  listLoading.value = true
  listError.value = ''
  try {
    list.value = await listForms()
  } catch (err) {
    listError.value = err instanceof Error ? err.message : '加载报名表失败，请检查网络后重试'
  } finally {
    listLoading.value = false
  }
}

onMounted(loadList)

// ── 详情 ──────────────────────────────────────────────────
async function loadDetail() {
  if (!formId.value) return
  detailLoading.value = true
  detailError.value = ''
  try {
    form.value = await getForm(formId.value)
  } catch (err) {
    detailError.value = err instanceof Error ? err.message : '加载报名表失败，请检查网络后重试'
  } finally {
    detailLoading.value = false
  }
}

/** 子组件保存后传回的最新 form（如来源组别），本地直接接管避免刷新等待 */
function onFormUpdated(updated?: RegistrationForm) {
  if (updated) form.value = updated
}

watch(formId, (id) => {
  activeTab.value = 'summary'
  if (id) void loadDetail()
  else void loadList()
})

onMounted(() => {
  if (formId.value) void loadDetail()
})

async function handleDelete() {
  if (!deleteTarget.value) return
  deleting.value = true
  try {
    await deleteForm(deleteTarget.value.id)
    toast.success('报名表已删除')
    deleteOpen.value = false
    deleteTarget.value = null
    await loadList()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '删除失败，请重试')
  } finally {
    deleting.value = false
  }
}

function startSaveAsTemplate(f: RegistrationForm) {
  templateForm.value = f
  templateName.value = `${f.name} 模板`
  templateDialogOpen.value = true
}

async function confirmSaveTemplate() {
  if (!templateForm.value) return
  if (!templateName.value.trim()) {
    toast.error('请输入模板名称')
    return
  }
  savingTemplate.value = true
  try {
    await createTemplate({ name: templateName.value.trim(), fields: templateForm.value.fields })
    toast.success('已保存为模板')
    templateDialogOpen.value = false
    templateForm.value = null
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '保存失败，请重试')
  } finally {
    savingTemplate.value = false
  }
}

function formatTime(iso: string): string {
  return iso.slice(0, 16).replace('T', ' ')
}
</script>

<template>
  <!-- ── 列表视图 /registration ── -->
  <div v-if="!formId" class="space-y-6">
    <PageHeader title="报名管理" desc="管理报名表、选手数据与数据来源">
      <template #actions>
        <Button @click="createOpen = true">
          <Plus class="size-4" />
          新建报名表
        </Button>
      </template>
    </PageHeader>

    <ErrorState v-if="listError" :message="listError" @retry="loadList" />

    <SkeletonList v-else-if="listLoading" :count="3" />

    <EmptyState
      v-else-if="list.length === 0"
      :icon="ClipboardList"
      title="暂无报名表"
      description="创建一个报名表开始管理选手信息"
    >
      <template #action>
        <Button size="sm" @click="createOpen = true">
          <Plus class="size-4" />
          新建报名表
        </Button>
      </template>
    </EmptyState>

    <div v-else class="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
      <div v-for="f in list" :key="f.id" class="flex flex-col gap-3 rounded-lg border bg-card p-4 shadow-sm transition-shadow hover:shadow-md">
        <h3 class="text-[15px] font-semibold">{{ f.name }}</h3>
        <div class="flex flex-wrap items-center gap-2 text-[13px] text-muted-foreground">
          <Badge variant="neutral">{{ f.fields.length }} 个字段</Badge>
          <Badge variant="neutral">{{ f.record_count }} 条记录</Badge>
          <span class="whitespace-nowrap">更新于 {{ formatTime(f.updated_at || f.created_at) }}</span>
        </div>
        <div class="mt-auto flex items-center gap-2">
          <Button size="sm" @click="router.push(`/registration/${f.id}`)">
            <TableIcon class="size-3.5" />
            管理数据
          </Button>
          <Button variant="ghost" size="sm" @click="startSaveAsTemplate(f)">
            <Save class="size-3.5" />
            保存为模板
          </Button>
          <Button
            variant="ghost"
            size="icon"
            class="ml-auto size-8 text-destructive hover:text-destructive"
            aria-label="删除报名表"
            @click="deleteTarget = f; deleteOpen = true"
          >
            <Trash2 class="size-3.5" />
          </Button>
        </div>
      </div>
    </div>

    <CreateFormDialog :open="createOpen" @update:open="createOpen = $event" @created="loadList" />

    <!-- 删除报名表（ConfirmDialog danger 级） -->
    <ConfirmDialog
      :open="deleteOpen"
      :title="`删除报名表「${deleteTarget?.name ?? ''}」`"
      danger-level="danger"
      :warning="'其所有记录与数据来源将一并删除；若有关联比赛，相关选手的座位分配和未推送账号将被一并清理。此操作不可撤销。'"
      confirm-text="确认删除"
      :loading="deleting"
      @update:open="deleteOpen = $event"
      @confirm="handleDelete"
    />

    <!-- 保存为模板（替代 React 版 window.prompt） -->
    <Dialog :open="templateDialogOpen" @update:open="templateDialogOpen = $event">
      <DialogContent class="max-w-sm">
        <DialogHeader>
          <DialogTitle>保存为模板</DialogTitle>
        </DialogHeader>
        <div class="space-y-1.5">
          <Label for="tpl-name">模板名称</Label>
          <Input id="tpl-name" v-model="templateName" maxlength="100" />
        </div>
        <DialogFooter>
          <Button variant="outline" :disabled="savingTemplate" @click="templateDialogOpen = false">取消</Button>
          <Button :disabled="savingTemplate" @click="confirmSaveTemplate">
            {{ savingTemplate ? '保存中...' : '保存' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>

  <!-- ── 详情视图 /registration/:formId ── -->
  <div v-else class="flex h-full flex-col gap-4">
    <div v-if="detailError" class="p-6">
      <ErrorState :message="detailError" @retry="loadDetail" />
    </div>

    <template v-else>
      <!-- 头部：返回 ｜ 表单名称 ｜ 记录数 ｜ 操作区 -->
      <header class="flex shrink-0 flex-wrap items-center justify-between gap-3">
        <div class="flex min-w-0 items-center gap-2">
          <Button
            variant="ghost"
            size="icon"
            class="size-8 shrink-0"
            aria-label="返回报名列表"
            @click="router.push('/registration')"
          >
            <ArrowLeft class="size-4" />
          </Button>
          <div class="min-w-0">
            <h1 class="truncate text-xl font-semibold tracking-tight">
              {{ form?.name ?? '加载中...' }}
            </h1>
            <p v-if="form" class="text-[13px] text-muted-foreground">{{ form.record_count }} 条记录</p>
          </div>
        </div>
        <div class="flex shrink-0 items-center gap-2">
          <Button variant="outline" size="sm" :disabled="!form" @click="editFieldsOpen = true">
            <Pencil class="size-4" />
            编辑字段
          </Button>
          <Button variant="outline" size="sm" :disabled="!form" @click="importOpen = true">
            <Upload class="size-4" />
            导入
          </Button>
          <ExportDropdown
            v-if="form"
            :form-id="form.id"
            :form-name="form.name"
            :fields="form.fields"
            :sources="form.sources"
          />
          <Button size="sm" :disabled="!form" @click="addOpen = true">
            <Plus class="size-4" />
            添加选手
          </Button>
        </div>
      </header>

      <SkeletonTable v-if="detailLoading" :rows="6" :cols="form?.fields.length ? form.fields.length + 2 : 5" />

      <template v-else-if="form">
        <Tabs v-model="activeTab" class="flex min-h-0 flex-1 flex-col">
          <TabsList class="w-fit shrink-0">
            <TabsTrigger value="summary">
              <TableIcon class="size-4" />
              汇总表
            </TabsTrigger>
            <TabsTrigger value="sources">
              <Database class="size-4" />
              数据来源{{ form.sources.length > 0 ? ` (${form.sources.length})` : '' }}
            </TabsTrigger>
          </TabsList>

          <TabsContent value="summary" class="min-h-0 flex-1">
            <RegistrationTable :form="form" />
          </TabsContent>

          <TabsContent value="sources" class="min-h-0 flex-1">
            <SourcesTab :form="form" :form-id="form.id" @updated="onFormUpdated" />
          </TabsContent>
        </Tabs>

        <AddRecordDialog
          :open="addOpen"
          :form-id="form.id"
          :fields="form.fields"
          :sources="form.sources"
          @update:open="addOpen = $event"
          @created="loadDetail"
        />
        <EditFieldsDialog
          :open="editFieldsOpen"
          :form-id="form.id"
          :form-name="form.name"
          :fields="form.fields"
          @update:open="editFieldsOpen = $event"
          @saved="loadDetail"
        />
        <ImportDialog
          :open="importOpen"
          :form-id="form.id"
          :fields="form.fields"
          @update:open="importOpen = $event"
          @imported="loadDetail"
        />
      </template>
    </template>
  </div>
</template>
