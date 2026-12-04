<script setup lang="ts">
// 报名管理（05 §3）：/registration 列表（卡片网格）+ /registration/:formId 详情（汇总表/数据来源）
import { computed, onMounted, ref, watch } from 'vue'

import {
  ArrowLeft,
  ClipboardList,
  Database,
  Lock,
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
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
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

/**
 * 冻结时所有禁用按钮的 title。disabled 的按钮收不到 hover/focus 事件，
 * 键盘和读屏用户拿不到任何解释 —— 顶部横幅只有视觉用户会看到。
 */
const FREEZE_HINT = '该报名表已被归档比赛冻结，无法修改。如需继续使用请复制该表新建一张'

// 冻结态：表被归档比赛锁定，只能读/导出。用于禁用所有编辑入口。
// 直接读 form.frozen —— 后端 FormResponse 一定带这个字段，listForms/getForm 也保证是最新值，
// 不需要再兜底查模块级缓存（那是非响应式的，在模板渲染期读语义不可靠：谁把它挪进
// computed 就会因为依赖不变化而「UI 不更新」，而且是静默的）。
const isFrozen = computed(() => (form.value ? form.value.frozen === true : false))

/**
 * 表在弹窗打开期间被冻结时，把已打开的编辑弹窗关掉。
 *
 * <p>为什么必须做（实测复现）：用户在未冻结时点「添加选手」打开弹窗，随后
 * 服务端冻结了这张表、loadDetail() 刷新到 frozen=true。此时按钮虽然变成
 * disabled，但**已经打开的弹窗不会自动关**，用户仍然能点提交 —— 走 api 层守卫
 * 弹一次友好提示，组件 catch 又弹一次裸内部串「表单已冻结，无法添加报名」。
 * 光迁移 catch 能消掉双 toast，但让用户「填了一半 → 点提交 → 才知道不能存」仍然很差。
 *
 * <p>所以从根上消除这个状态：冻结一开始就收起弹窗，用户填的内容丢失是可接受的
 * （本来就存不进去），且页面顶部横幅已经解释了原因。
 *
 * <p>为什么不用 `:open="addOpen && !isFrozen"`：那样父组件的 addOpen 仍是 true，
 * 弹窗只是被 reka 内部隐藏；下次表单解冻时（换表/取消冻结）addOpen 会意外地
 * 重新「弹出」一个陈旧弹窗。显式把 ref 归零才是干净的状态收敛。
 */
watch(isFrozen, (frozen, wasFrozen) => {
  if (!frozen || wasFrozen) return
  addOpen.value = false
  editFieldsOpen.value = false
  importOpen.value = false
})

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
  if (deleteTarget.value.frozen) {
    toast.error('该报名表已被归档比赛冻结，无法删除')
    deleteOpen.value = false
    return
  }
  deleting.value = true
  try {
    await deleteForm(deleteTarget.value.id)
    toast.success('报名表已删除')
    deleteOpen.value = false
    deleteTarget.value = null
    await loadList()
  } catch (err) {
    toastErrorUnlessFrozen(err, '删除失败，请重试')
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
      <div
        v-for="f in list"
        :key="f.id"
        class="flex flex-col gap-3 rounded-xl border p-4 transition-[box-shadow,border-color]"
        :class="
          f.frozen
            ? 'border-dashed border-status-archived/45 bg-muted/45 shadow-none hover:bg-muted/60'
            : 'border-border/80 bg-card shadow-sm hover:border-primary/30 hover:shadow-md'
        "
      >
        <div class="flex items-start justify-between gap-2">
          <h3 class="min-w-0 truncate text-[15px] font-semibold" :class="f.frozen ? 'text-muted-foreground' : 'text-foreground'">
            {{ f.name }}
          </h3>
          <span
            v-if="f.frozen"
            class="inline-flex shrink-0 items-center gap-1 rounded-sm border border-status-archived/35 bg-status-archived/10 px-1.5 py-0.5 text-[11px] font-medium text-status-archived"
            :title="FREEZE_HINT"
          >
            <Lock class="size-3" />
            已归档
          </span>
        </div>
        <div class="flex flex-wrap items-center gap-2 text-[13px] text-muted-foreground">
          <Badge variant="neutral">{{ f.fields.length }} 个字段</Badge>
          <Badge variant="neutral">{{ f.record_count }} 条记录</Badge>
          <span class="whitespace-nowrap">更新于 {{ formatTime(f.updated_at || f.created_at) }}</span>
        </div>
        <div class="mt-auto flex items-center gap-2">
          <Button
            size="sm"
            :variant="f.frozen ? 'outline' : 'default'"
            @click="router.push(`/registration/${f.id}`)"
          >
            <TableIcon class="size-3.5" />
            {{ f.frozen ? '查看归档' : '管理数据' }}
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
            :disabled="f.frozen"
            :title="f.frozen ? FREEZE_HINT : undefined"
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
          <DialogDescription>将当前报名表的字段结构保存为可复用的自定义模板。</DialogDescription>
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
          <Button
            variant="outline"
            size="sm"
            :disabled="!form || isFrozen"
            :title="isFrozen ? FREEZE_HINT : undefined"
            @click="editFieldsOpen = true"
          >
            <Pencil class="size-4" />
            编辑字段
          </Button>
          <Button
            variant="outline"
            size="sm"
            :disabled="!form || isFrozen"
            :title="isFrozen ? FREEZE_HINT : undefined"
            @click="importOpen = true"
          >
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
          <Button
            size="sm"
            :disabled="!form || isFrozen"
            :title="isFrozen ? FREEZE_HINT : undefined"
            @click="addOpen = true"
          >
            <Plus class="size-4" />
            添加选手
          </Button>
        </div>
      </header>

      <!-- 冻结横幅：说明为什么不能编辑，而不是让用户点了才报 400 -->
      <div
        v-if="isFrozen"
        class="flex items-start gap-2 rounded-md border border-amber-500/50 bg-amber-500/10 px-4 py-3 text-sm"
        role="alert"
      >
        <Lock class="mt-0.5 size-4 shrink-0 text-amber-600 dark:text-amber-400" />
        <div>
          <p class="font-medium text-amber-800 dark:text-amber-300">
            该报名表已被归档比赛冻结
          </p>
          <p class="text-amber-700/80 dark:text-amber-400/80">
            冻结是为保证归档比赛的历史报名数据不被改动，因此只能查看和导出。
            如需继续使用，请复制该表新建一张。
          </p>
        </div>
      </div>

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
