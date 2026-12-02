<script setup lang="ts">
// 编辑题目元信息弹窗（保存后基于原始题包自动重新打包目标 OJ 题包）
import { ref, watch } from 'vue'
import { Download, Loader2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { getProblemPackageDownloadUrl, updateContestProblem } from '@/api/contests'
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
import type { ContestProblem } from '@/types/contest'

const BALLOON_PRESETS = [
  '#ef4444',
  '#3b82f6',
  '#22c55e',
  '#eab308',
  '#a855f7',
  '#f97316',
  '#06b6d4',
  '#ec4899',
  '#84cc16',
  '#6366f1',
  '#14b8a6',
  '#f43f5e',
]

const props = defineProps<{
  open: boolean
  contestId: number
  problem: ContestProblem | null
  targetOjLabel: string
  sourceLabel: string
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  saved: []
}>()

const label = ref('')
const title = ref('')
const color = ref('#3b82f6')
const timeLimitMs = ref('1000')
const memoryLimitMb = ref('256')
const saving = ref(false)

watch(
  () => [props.open, props.problem] as const,
  ([open, p]) => {
    if (open && p) {
      label.value = p.label
      title.value = p.title
      color.value = p.color || '#3b82f6'
      timeLimitMs.value = String(p.time_limit_ms || 1000)
      memoryLimitMb.value = String(p.memory_limit_mb || 256)
    }
  },
  { immediate: true },
)

async function submit() {
  if (!props.problem) return
  if (!label.value.trim() || !title.value.trim()) {
    toast.error('题号和题目名称不能为空')
    return
  }
  saving.value = true
  try {
    await updateContestProblem(props.contestId, props.problem.id, {
      label: label.value.trim(),
      title: title.value.trim(),
      color: color.value.trim() || null,
      time_limit_ms: Number(timeLimitMs.value) || 1000,
      memory_limit_mb: Number(memoryLimitMb.value) || 256,
    })
    toast.success('题目信息已更新，并已自动重新打包目标 OJ 题包')
    emit('update:open', false)
    emit('saved')
  } catch (err) {
    toast.error(`更新失败：${(err as Error).message}`)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-lg">
      <DialogHeader>
        <DialogTitle>编辑题目信息</DialogTitle>
        <DialogDescription>
          修改题号、名称、气球色或时空限制后，将基于原始题包自动重新生成
          <strong>{{ targetOjLabel }}</strong> 题包。
        </DialogDescription>
      </DialogHeader>

      <div v-if="problem" class="space-y-4 py-2">
        <div class="grid gap-3 sm:grid-cols-3">
          <div class="space-y-1.5">
            <Label for="edit-label">题号</Label>
            <Input id="edit-label" v-model="label" placeholder="A" />
          </div>
          <div class="space-y-1.5 sm:col-span-2">
            <Label for="edit-title">题目名称</Label>
            <Input id="edit-title" v-model="title" placeholder="题目标题" />
          </div>
        </div>

        <div class="space-y-1.5">
          <Label for="edit-color-hex">气球颜色</Label>
          <div class="flex flex-wrap items-center gap-2">
            <input
              v-model="color"
              type="color"
              aria-label="选择气球颜色"
              class="h-8 w-10 cursor-pointer rounded border bg-background p-0.5"
            />
            <Input id="edit-color-hex" v-model="color" class="w-28 font-mono text-xs" placeholder="#ef4444" />
            <div class="flex flex-wrap items-center gap-1.5" role="group" aria-label="预设气球色">
              <button
                v-for="c in BALLOON_PRESETS"
                :key="c"
                type="button"
                class="size-5 rounded-full border transition-transform hover:scale-110 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                :class="color.toLowerCase() === c ? 'ring-2 ring-primary ring-offset-1' : ''"
                :style="{ backgroundColor: c }"
                :aria-label="`选择颜色 ${c}`"
                :aria-pressed="color.toLowerCase() === c"
                @click="color = c"
              />
            </div>
          </div>
        </div>

        <div class="grid gap-3 sm:grid-cols-2">
          <div class="space-y-1.5">
            <Label for="edit-tl">时间限制（ms）</Label>
            <Input id="edit-tl" v-model="timeLimitMs" type="number" min="100" step="100" />
          </div>
          <div class="space-y-1.5">
            <Label for="edit-ml">内存限制（MB）</Label>
            <Input id="edit-ml" v-model="memoryLimitMb" type="number" min="16" step="16" />
          </div>
        </div>

        <div class="flex items-center justify-between rounded-md bg-muted/40 px-3 py-2 text-xs text-muted-foreground">
          <span>原始题包备份（{{ sourceLabel }}）</span>
          <a
            :href="getProblemPackageDownloadUrl(contestId, problem.id, 'source')"
            class="inline-flex items-center gap-1 font-medium text-primary hover:underline"
          >
            <Download class="size-3.5" aria-hidden="true" />
            下载原始 ZIP
          </a>
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="saving" @click="emit('update:open', false)">取消</Button>
        <Button :disabled="saving" @click="submit">
          <Loader2 v-if="saving" class="size-4 animate-spin" aria-hidden="true" />
          保存并重新打包
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
