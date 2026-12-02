<script setup lang="ts">
// 压缩包批量上传题目弹窗（Polygon / DOMjudge ZIP）
import { ref, watch } from 'vue'
import { FileArchive, Loader2, Upload, X } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { uploadContestProblems } from '@/api/contests'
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

const props = defineProps<{
  open: boolean
  contestId: number
  targetOjLabel: string
  canPushToOj: boolean
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  uploaded: []
}>()

const files = ref<File[]>([])
const dragging = ref(false)
const autoPush = ref(false)
const uploading = ref(false)
const errors = ref<string[]>([])

watch(
  () => props.open,
  (open) => {
    if (open) {
      files.value = []
      errors.value = []
      autoPush.value = false
      dragging.value = false
    }
  },
)

function appendZipFiles(fileList: FileList | File[]) {
  const accepted: File[] = []
  const rejected: string[] = []
  for (const f of Array.from(fileList)) {
    if (f.name.toLowerCase().endsWith('.zip')) accepted.push(f)
    else rejected.push(f.name)
  }
  if (rejected.length > 0) {
    toast.warning(`已跳过非 .zip 文件：${rejected.join('、')}`)
  }
  if (accepted.length > 0) {
    const existingKeys = new Set(files.value.map((f) => `${f.name}_${f.size}`))
    const next = [...files.value]
    for (const f of accepted) {
      const k = `${f.name}_${f.size}`
      if (!existingKeys.has(k)) {
        next.push(f)
        existingKeys.add(k)
      }
    }
    files.value = next
  }
}

function onInputChange(e: Event) {
  const input = e.target as HTMLInputElement
  if (input.files) appendZipFiles(input.files)
  input.value = ''
}

function onDrop(e: DragEvent) {
  e.preventDefault()
  dragging.value = false
  if (e.dataTransfer?.files) appendZipFiles(e.dataTransfer.files)
}

function removeFile(idx: number) {
  files.value = files.value.filter((_, i) => i !== idx)
}

function formatFileSize(bytes: number): string {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

async function submit() {
  if (files.value.length === 0) {
    toast.error('请先选择至少一个 .zip 题目压缩包')
    return
  }
  uploading.value = true
  errors.value = []
  try {
    const res = await uploadContestProblems(
      props.contestId,
      files.value,
      autoPush.value && props.canPushToOj,
    )
    if (res.uploaded_count > 0) {
      toast.success(`成功导入并转换 ${res.uploaded_count} 道题目`)
      emit('uploaded')
    }
    if (res.errors.length > 0) {
      errors.value = res.errors
      toast.warning(`有 ${res.errors.length} 个题包处理失败，请查看详情`)
    } else {
      emit('update:open', false)
    }
  } catch (err) {
    toast.error(`上传失败：${(err as Error).message}`)
  } finally {
    uploading.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-h-[88vh] max-w-xl overflow-y-auto">
      <DialogHeader>
        <DialogTitle>上传题目压缩包（ZIP）</DialogTitle>
        <DialogDescription>
          支持批量上传 <strong>Polygon 标准/Linux 题包</strong>（含 <code>problem.xml</code>）或
          <strong>DOMjudge / ICPC 题包</strong>，自动转换为 <strong>{{ targetOjLabel }}</strong> 格式。
        </DialogDescription>
      </DialogHeader>

      <div class="space-y-4 py-2">
        <label
          class="flex cursor-pointer flex-col items-center gap-2 rounded-lg border-2 border-dashed p-7 text-center transition-colors focus-within:border-primary focus-within:ring-2 focus-within:ring-ring"
          :class="dragging ? 'border-primary bg-primary/5' : 'border-border hover:border-primary/50'"
          @dragenter.prevent="dragging = true"
          @dragover.prevent="dragging = true"
          @dragleave.prevent="dragging = false"
          @drop="onDrop"
        >
          <input
            type="file"
            accept=".zip,application/zip"
            multiple
            class="sr-only"
            @change="onInputChange"
          />
          <Upload class="size-7 text-muted-foreground" aria-hidden="true" />
          <span class="text-sm font-medium">拖拽一个或多个 .zip 题包到此处，或点击选择</span>
          <span class="text-xs text-muted-foreground">
            支持标准比对、SPJ、交互题与通信题（Multi-Pass），单包上限 200MB
          </span>
        </label>

        <div v-if="files.length > 0" class="space-y-2">
          <div class="flex items-center justify-between text-xs text-muted-foreground">
            <span class="tabular-nums">已选择 {{ files.length }} 个压缩包</span>
            <button type="button" class="text-primary hover:underline" @click="files = []">
              清空列表
            </button>
          </div>
          <ul role="list" class="max-h-48 divide-y overflow-y-auto rounded-md border">
            <li
              v-for="(file, idx) in files"
              :key="`${file.name}_${file.size}`"
              class="flex items-center justify-between gap-2 px-3 py-2 text-xs"
            >
              <div class="flex min-w-0 items-center gap-2">
                <FileArchive class="size-4 shrink-0 text-primary" aria-hidden="true" />
                <span class="truncate font-medium">{{ file.name }}</span>
                <span class="shrink-0 font-mono tabular-nums text-muted-foreground">
                  {{ formatFileSize(file.size) }}
                </span>
              </div>
              <button
                type="button"
                class="rounded p-1 text-muted-foreground hover:bg-muted hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                :aria-label="`移除 ${file.name}`"
                @click="removeFile(idx)"
              >
                <X class="size-3.5" aria-hidden="true" />
              </button>
            </li>
          </ul>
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
          <span>上传并转换完成后立即推送到 OJ{{ canPushToOj ? '' : '（需先关联并同步 OJ 比赛）' }}</span>
        </label>

        <div
          v-if="errors.length > 0"
          role="alert"
          class="space-y-1 rounded-md border border-destructive/30 bg-destructive-muted p-3 text-xs text-destructive"
        >
          <div class="font-medium">以下题包处理失败：</div>
          <ul class="list-disc space-y-0.5 pl-4">
            <li v-for="(e, i) in errors" :key="i">{{ e }}</li>
          </ul>
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="uploading" @click="emit('update:open', false)">取消</Button>
        <Button :disabled="uploading || files.length === 0" @click="submit">
          <Loader2 v-if="uploading" class="size-4 animate-spin" aria-hidden="true" />
          <Upload v-else class="size-4" aria-hidden="true" />
          开始上传并转换{{ files.length > 0 ? `（${files.length}）` : '' }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
