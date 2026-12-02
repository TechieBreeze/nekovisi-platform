<script setup lang="ts">
// 从 Codeforces Polygon API 拉取单题或整场比赛弹窗
import { onMounted, ref, watch } from 'vue'
import { CloudDownload, Loader2, RefreshCw } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { importPolygonProblems, previewPolygonContest } from '@/api/contests'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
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
import type { PolygonContestProblemItem } from '@/types/contest'

const POLYGON_STORAGE_KEY = 'nekovisi_polygon_credentials'

const props = defineProps<{
  open: boolean
  contestId: number
  targetOjLabel: string
  canPushToOj: boolean
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  imported: []
}>()

const mode = ref<'single' | 'contest'>('single')
const baseUrl = ref('https://polygon.codeforces.com/api')
const apiKey = ref('')
const apiSecret = ref('')
const remember = ref(false)
const showAdvanced = ref(false)
const problemId = ref('')
const label = ref('')
const polygonContestId = ref('')
const previewLoading = ref(false)
const previewItems = ref<PolygonContestProblemItem[]>([])
const selectedIds = ref<Set<string>>(new Set())
const autoPush = ref(false)
const importing = ref(false)
const errors = ref<string[]>([])

onMounted(() => {
  try {
    const raw = localStorage.getItem(POLYGON_STORAGE_KEY)
    if (!raw) return
    const saved = JSON.parse(raw) as { apiKey?: string; apiSecret?: string; baseUrl?: string }
    if (saved.apiKey) apiKey.value = saved.apiKey
    if (saved.apiSecret) apiSecret.value = saved.apiSecret
    if (saved.baseUrl) baseUrl.value = saved.baseUrl
    remember.value = Boolean(saved.apiKey || saved.apiSecret)
  } catch {
    /* ignore */
  }
})

watch(
  () => props.open,
  (open) => {
    if (open) {
      errors.value = []
      previewItems.value = []
      selectedIds.value = new Set()
      autoPush.value = false
    }
  },
)

function persistCredentialsIfRequested() {
  try {
    if (remember.value) {
      localStorage.setItem(
        POLYGON_STORAGE_KEY,
        JSON.stringify({
          apiKey: apiKey.value.trim(),
          apiSecret: apiSecret.value.trim(),
          baseUrl: baseUrl.value.trim(),
        }),
      )
    } else {
      localStorage.removeItem(POLYGON_STORAGE_KEY)
    }
  } catch {
    /* ignore */
  }
}

function toggleItem(pid: string, checked: boolean) {
  const next = new Set(selectedIds.value)
  if (checked) next.add(pid)
  else next.delete(pid)
  selectedIds.value = next
}

function toggleAll(checked: boolean) {
  selectedIds.value = checked ? new Set(previewItems.value.map((p) => p.problem_id)) : new Set()
}

async function handlePreviewContest() {
  if (!apiKey.value.trim() || !apiSecret.value.trim()) {
    toast.error('请先填写 Polygon API Key 和 API Secret')
    return
  }
  if (!polygonContestId.value.trim()) {
    toast.error('请输入 Polygon 比赛 ID')
    return
  }
  persistCredentialsIfRequested()
  previewLoading.value = true
  errors.value = []
  try {
    const res = await previewPolygonContest(props.contestId, {
      base_url: baseUrl.value.trim(),
      api_key: apiKey.value.trim(),
      api_secret: apiSecret.value.trim(),
      polygon_contest_id: polygonContestId.value.trim(),
    })
    previewItems.value = res.problems
    selectedIds.value = new Set(res.problems.map((p) => p.problem_id))
    if (res.problems.length === 0) toast.warning('该 Polygon 比赛下暂无题目')
    else toast.success(`已获取 ${res.problems.length} 道 Polygon 题目`)
  } catch (err) {
    toast.error(`获取题目列表失败：${(err as Error).message}`)
  } finally {
    previewLoading.value = false
  }
}

async function submit() {
  if (!apiKey.value.trim() || !apiSecret.value.trim()) {
    toast.error('请填写 Polygon API Key 和 API Secret')
    return
  }
  let items: Array<{ problem_id: string; label?: string }> = []
  if (mode.value === 'single') {
    if (!problemId.value.trim()) {
      toast.error('请输入 Polygon 题目 ID')
      return
    }
    items = [
      {
        problem_id: problemId.value.trim(),
        ...(label.value.trim() ? { label: label.value.trim() } : {}),
      },
    ]
  } else {
    items = previewItems.value
      .filter((it) => selectedIds.value.has(it.problem_id))
      .map((it) => ({ problem_id: it.problem_id, label: it.label }))
    if (items.length === 0) {
      toast.error('请先获取比赛题目列表并至少勾选一道题目')
      return
    }
  }

  persistCredentialsIfRequested()
  importing.value = true
  errors.value = []
  try {
    const res = await importPolygonProblems(props.contestId, {
      base_url: baseUrl.value.trim(),
      api_key: apiKey.value.trim(),
      api_secret: apiSecret.value.trim(),
      auto_push: autoPush.value && props.canPushToOj,
      items,
    })
    if (res.imported_count > 0) {
      toast.success(`已从 Polygon 拉取并转换 ${res.imported_count} 道题目`)
      emit('imported')
    }
    if (res.errors.length > 0) {
      errors.value = res.errors
      toast.warning(`有 ${res.errors.length} 道题目拉取失败，请查看详情`)
    } else {
      emit('update:open', false)
    }
  } catch (err) {
    toast.error(`Polygon 导入失败：${(err as Error).message}`)
  } finally {
    importing.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-h-[90vh] max-w-2xl overflow-y-auto">
      <DialogHeader>
        <DialogTitle>从 Codeforces Polygon 拉取题目</DialogTitle>
        <DialogDescription>
          使用 Polygon API 凭证拉取最新 READY 的 Full (Linux) 题包，自动转换为
          <strong>{{ targetOjLabel }}</strong> 格式。
        </DialogDescription>
      </DialogHeader>

      <div class="space-y-4 py-2">
        <div role="group" aria-label="拉取方式" class="grid grid-cols-2 gap-2 rounded-lg bg-muted p-1 text-xs">
          <button
            type="button"
            :aria-pressed="mode === 'single'"
            class="rounded-md px-3 py-1.5 font-medium transition-colors"
            :class="mode === 'single' ? 'bg-background text-foreground shadow-sm' : 'text-muted-foreground hover:text-foreground'"
            @click="mode = 'single'"
          >
            拉取单题（按 Problem ID）
          </button>
          <button
            type="button"
            :aria-pressed="mode === 'contest'"
            class="rounded-md px-3 py-1.5 font-medium transition-colors"
            :class="mode === 'contest' ? 'bg-background text-foreground shadow-sm' : 'text-muted-foreground hover:text-foreground'"
            @click="mode = 'contest'"
          >
            拉取整场 Polygon 比赛（按 Contest ID）
          </button>
        </div>

        <div class="grid gap-3 sm:grid-cols-2">
          <div class="space-y-1.5">
            <Label for="pg-key">Polygon API Key</Label>
            <Input id="pg-key" v-model="apiKey" placeholder="在 Polygon Settings → API 生成" />
          </div>
          <div class="space-y-1.5">
            <Label for="pg-secret">Polygon API Secret</Label>
            <Input id="pg-secret" v-model="apiSecret" type="password" placeholder="对应 API Secret" />
          </div>
        </div>

        <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
          <label class="inline-flex cursor-pointer items-center gap-2">
            <Checkbox
              :model-value="remember"
              @update:model-value="(v: boolean | 'indeterminate') => (remember = v === true)"
            />
            <span>在当前浏览器记住 Polygon 凭证（不落库）</span>
          </label>
          <button
            type="button"
            class="text-primary hover:underline"
            :aria-expanded="showAdvanced"
            @click="showAdvanced = !showAdvanced"
          >
            {{ showAdvanced ? '收起高级地址设置' : '自定义 Polygon API 地址' }}
          </button>
        </div>

        <div v-if="showAdvanced" class="space-y-1.5">
          <Label for="pg-base">Polygon API Base URL</Label>
          <Input id="pg-base" v-model="baseUrl" placeholder="https://polygon.codeforces.com/api" />
        </div>

        <div v-if="mode === 'single'" class="grid gap-3 rounded-lg border bg-muted/20 p-3.5 sm:grid-cols-3">
          <div class="space-y-1.5 sm:col-span-2">
            <Label for="pg-pid">Polygon 题目 ID</Label>
            <Input id="pg-pid" v-model="problemId" placeholder="例如：541104" />
          </div>
          <div class="space-y-1.5">
            <Label for="pg-label">题号（可选）</Label>
            <Input id="pg-label" v-model="label" placeholder="留空自动顺延" />
          </div>
        </div>

        <div v-else class="space-y-3 rounded-lg border bg-muted/20 p-3.5">
          <div class="flex flex-wrap items-end gap-2">
            <div class="min-w-0 flex-1 space-y-1.5">
              <Label for="pg-cid">Polygon 比赛 ID</Label>
              <Input id="pg-cid" v-model="polygonContestId" placeholder="例如：48291" />
            </div>
            <Button variant="outline" :disabled="previewLoading" @click="handlePreviewContest">
              <Loader2 v-if="previewLoading" class="size-4 animate-spin" aria-hidden="true" />
              <RefreshCw v-else class="size-4" aria-hidden="true" />
              获取题目列表
            </Button>
          </div>

          <div v-if="previewItems.length > 0" class="space-y-2">
            <label class="inline-flex cursor-pointer items-center gap-2 text-xs font-medium">
              <Checkbox
                :model-value="selectedIds.size === previewItems.length"
                @update:model-value="(v: boolean | 'indeterminate') => toggleAll(v === true)"
              />
              <span class="tabular-nums">勾选要导入的题目（已选 {{ selectedIds.size }} / {{ previewItems.length }}）</span>
            </label>
            <ul role="list" class="max-h-52 divide-y overflow-y-auto rounded-md border bg-background">
              <li v-for="item in previewItems" :key="item.problem_id">
                <label class="flex cursor-pointer items-center justify-between gap-3 px-3 py-2 text-xs hover:bg-muted/40">
                  <div class="flex min-w-0 items-center gap-2.5">
                    <Checkbox
                      :model-value="selectedIds.has(item.problem_id)"
                      @update:model-value="(v: boolean | 'indeterminate') => toggleItem(item.problem_id, v === true)"
                    />
                    <Badge variant="outline" class="font-mono">{{ item.label }}</Badge>
                    <span class="truncate font-medium">{{ item.name }}</span>
                  </div>
                  <span class="shrink-0 font-mono text-[11px] tabular-nums text-muted-foreground">
                    #{{ item.problem_id }}<template v-if="item.revision"> · r{{ item.revision }}</template>
                  </span>
                </label>
              </li>
            </ul>
          </div>
        </div>

        <label
          class="flex items-center gap-2 text-xs"
          :class="canPushToOj ? 'cursor-pointer' : 'cursor-not-allowed opacity-60'"
        >
          <Checkbox
            :model-value="autoPush"
            :disabled="!canPushToOj"
            @update:model-value="(v: boolean | 'indeterminate') => (autoPush = v === true)"
          />
          <span>拉取并转换完成后立即推送到 OJ{{ canPushToOj ? '' : '（需先关联并同步 OJ 比赛）' }}</span>
        </label>

        <div
          v-if="errors.length > 0"
          role="alert"
          class="space-y-1 rounded-md border border-destructive/30 bg-destructive-muted p-3 text-xs text-destructive"
        >
          <div class="font-medium">以下题目拉取失败（请确认在 Polygon 中已 Build Full Package）：</div>
          <ul class="list-disc space-y-0.5 pl-4">
            <li v-for="(e, i) in errors" :key="i">{{ e }}</li>
          </ul>
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="importing" @click="emit('update:open', false)">取消</Button>
        <Button :disabled="importing" @click="submit">
          <Loader2 v-if="importing" class="size-4 animate-spin" aria-hidden="true" />
          <CloudDownload v-else class="size-4" aria-hidden="true" />
          {{ mode === 'single' ? '拉取并转换题目' : `批量拉取并转换（${selectedIds.size}）` }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
