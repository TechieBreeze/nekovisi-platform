<script setup lang="ts">
// 工具页 /tools/:toolId（05 §2）：工具目录左栏（lg）+ 表单卡 + 结果区 + 会话历史
import { computed, onMounted, ref, watch } from 'vue'
import { AlertTriangle, CheckCircle2, Clock } from 'lucide-vue-next'
import { useRoute } from 'vue-router'
import { toast } from 'vue-sonner'

import { executeTool, getTool, listTools } from '@/api/tools'
import { ErrorState, SkeletonList } from '@/components/common'
import CustomToolPage from '@/components/tools/CustomToolPage.vue'
import ToolFormRenderer from '@/components/tools/ToolFormRenderer.vue'
import ToolSidebar from '@/components/tools/ToolSidebar.vue'
import ToolOutputRenderer from '@/components/tools/outputs/ToolOutputRenderer.vue'
import PageHeader from '@/components/layout/PageHeader.vue'
import { cn } from '@/lib/utils'
import type { ExecutionResult, ToolFormValues, ToolManifest } from '@/types/tool'

const route = useRoute()
const toolId = computed(() => String(route.params.toolId ?? ''))

// ─── 工具 manifest ─────────────────────────────────────────────
const tool = ref<ToolManifest | null>(null)
const tools = ref<ToolManifest[]>([])
const loading = ref(true)
const error = ref('')

async function loadTool() {
  loading.value = true
  error.value = ''
  try {
    const [manifest, list] = await Promise.all([getTool(toolId.value), listTools()])
    tool.value = manifest
    tools.value = list
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(loadTool)

// ─── 表单值（含默认值） ────────────────────────────────────────
function buildDefaults(manifest: ToolManifest): ToolFormValues {
  const values: ToolFormValues = {}
  for (const input of manifest.inputs) {
    if (input.default !== undefined) {
      values[input.name] = input.default
    } else {
      switch (input.type) {
        case 'text':
        case 'textarea':
        case 'select':
          values[input.name] = ''
          break
        case 'number':
          values[input.name] = input.min ?? 0
          break
        case 'checkbox':
          values[input.name] = false
          break
        case 'file':
          values[input.name] = null
          break
        default:
          values[input.name] = ''
      }
    }
  }
  return values
}

const formValues = ref<ToolFormValues>({})

// 工具加载/切换时初始化默认值（工具变化时重置表单）
watch(tool, (manifest, prev) => {
  if (manifest && (prev === undefined || prev?.id !== manifest.id)) {
    formValues.value = buildDefaults(manifest)
    lastResult.value = null
    activeHistoryId.value = null
  }
})

// ─── 执行与历史 ────────────────────────────────────────────────
const executing = ref(false)

interface HistoryEntry {
  id: number
  at: string
  summary: string
  result: ExecutionResult
}

const history = ref<HistoryEntry[]>([])
const activeHistoryId = ref<number | null>(null)
let historySeq = 0

const currentResult = computed<ExecutionResult | null>(() => {
  if (activeHistoryId.value === null) return lastResult.value
  return history.value.find((h) => h.id === activeHistoryId.value)?.result ?? null
})

const lastResult = ref<ExecutionResult | null>(null)

function paramSummary(values: ToolFormValues): string {
  return Object.entries(values)
    .filter(([, v]) => v !== null && v !== undefined && v !== '')
    .map(([k, v]) => `${k}=${v instanceof File ? v.name : String(v)}`)
    .join('，')
}

async function handleSubmit() {
  if (!tool.value || executing.value) return
  executing.value = true
  try {
    // 文件字段：表单值为 File 对象，后端 execute 只收 JSON → 提交文件名（保持 Python 插件兼容）
    const params: Record<string, unknown> = {}
    for (const [k, v] of Object.entries(formValues.value)) {
      params[k] = v instanceof File ? v.name : v
    }
    const result = await executeTool(tool.value.id, params)
    lastResult.value = result
    activeHistoryId.value = null
    history.value.unshift({
      id: ++historySeq,
      at: new Date().toLocaleTimeString('zh-CN', { hour12: false }),
      summary: paramSummary(formValues.value) || '（无参数）',
      result,
    })
    if (history.value.length > 20) history.value.length = 20
    if (result.success) {
      toast.success('工具执行完成')
    } else {
      toast.error('执行失败，请查看详情')
    }
  } catch (err) {
    lastResult.value = { success: false, outputs: [], error: (err as Error).message }
    activeHistoryId.value = null
    toast.error(`执行失败：${(err as Error).message}`)
  } finally {
    executing.value = false
  }
}

function viewHistory(entry: HistoryEntry) {
  activeHistoryId.value = entry.id
}

function isActiveHistory(entry: HistoryEntry): boolean {
  return activeHistoryId.value === entry.id
}
</script>

<template>
  <div v-if="loading" class="space-y-6">
    <SkeletonList :count="2" />
  </div>

  <div v-else-if="error || !tool">
    <ErrorState title="工具未找到" :message="error || '工具不存在'" @retry="loadTool" />
  </div>

  <CustomToolPage v-else-if="tool.type === 'custom-page'" :tool-id="tool.id" />

  <div v-else class="grid items-start gap-6 lg:grid-cols-[220px_minmax(0,1fr)]">
    <!-- 左栏：工具目录（>=lg） -->
    <aside class="hidden rounded-lg border bg-card p-2 lg:block lg:sticky lg:top-0">
      <ToolSidebar :tools="tools" />
    </aside>

    <!-- 主区 -->
    <div class="min-w-0 space-y-6">
      <PageHeader :title="tool.name" :desc="`${tool.description} · v${tool.version}`" />

      <!-- 表单卡 -->
      <div class="rounded-lg border bg-card p-5">
        <ToolFormRenderer
          :inputs="tool.inputs"
          v-model="formValues"
          :submitting="executing"
          @submit="handleSubmit"
        />
      </div>

      <!-- 结果区 -->
      <div v-if="currentResult" class="space-y-4">
        <template v-if="currentResult.success">
          <ToolOutputRenderer :outputs="currentResult.outputs" />
        </template>
        <div v-else class="rounded-lg border border-destructive/40 bg-card p-4">
          <div class="flex items-start gap-2">
            <AlertTriangle class="mt-0.5 size-4 shrink-0 text-destructive" />
            <div class="min-w-0">
              <p class="text-sm font-medium text-destructive">执行失败</p>
              <p class="mt-1 text-[13px] leading-relaxed text-foreground">
                {{ currentResult.error || '未知错误' }}。请检查参数后重试。
              </p>
              <button
                type="button"
                class="mt-2 text-[13px] font-medium text-primary hover:underline"
                @click="handleSubmit"
              >
                重试
              </button>
            </div>
          </div>
        </div>
      </div>

      <!-- 会话历史 -->
      <div v-if="history.length > 0" class="rounded-lg border bg-card">
        <div class="border-b px-4 py-2.5 text-sm font-medium">本次会话执行记录</div>
        <div class="divide-y">
          <button
            v-for="entry in history"
            :key="entry.id"
            type="button"
            class="flex w-full items-center gap-3 px-4 py-2.5 text-left transition-colors hover:bg-muted/40"
            :class="cn(isActiveHistory(entry) && 'bg-primary-muted/50')"
            @click="viewHistory(entry)"
          >
            <CheckCircle2 v-if="entry.result.success" class="size-4 shrink-0 text-success" />
            <AlertTriangle v-else class="size-4 shrink-0 text-destructive" />
            <span class="min-w-0 flex-1 truncate text-[13px] text-foreground">{{ entry.summary }}</span>
            <span class="flex shrink-0 items-center gap-1 text-xs text-muted-foreground">
              <Clock class="size-3" />
              {{ entry.at }}
            </span>
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
