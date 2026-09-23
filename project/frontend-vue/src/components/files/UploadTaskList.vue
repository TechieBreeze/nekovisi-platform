<script setup lang="ts">
// 多文件上传任务列表（05 §9）：每个文件独立进度，失败标红可重试
import { CheckCircle2, Loader2, RotateCcw, XCircle } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'
import type { UploadTask } from '@/types/file'

defineProps<{
  tasks: UploadTask[]
}>()

const emit = defineEmits<{
  retry: [task: UploadTask]
  remove: [id: string]
}>()
</script>

<template>
  <div v-if="tasks.length > 0" class="space-y-2 rounded-lg border bg-card p-3" aria-label="上传任务列表">
    <div v-for="task in tasks" :key="task.id" class="space-y-1">
      <div class="flex items-center gap-2 text-[13px]">
        <Loader2 v-if="task.status === 'uploading'" class="size-3.5 shrink-0 animate-spin text-primary" />
        <CheckCircle2 v-else-if="task.status === 'completed'" class="size-3.5 shrink-0 text-success" />
        <XCircle v-else class="size-3.5 shrink-0 text-destructive" />
        <span class="min-w-0 flex-1 truncate" :class="task.status === 'failed' ? 'text-destructive' : 'text-foreground'">
          {{ task.name }}
        </span>
        <span v-if="task.status === 'uploading'" class="text-xs tabular-nums text-muted-foreground">
          {{ task.progress }}%
        </span>
        <span v-else-if="task.status === 'completed'" class="text-xs text-success">完成</span>
        <Button
          v-if="task.status === 'failed'"
          variant="ghost"
          size="sm"
          class="h-6 gap-1 px-1.5 text-xs text-destructive hover:text-destructive"
          @click="emit('retry', task)"
        >
          <RotateCcw class="size-3" />
          重试
        </Button>
        <Button
          variant="ghost"
          size="icon"
          class="size-6 text-muted-foreground"
          :aria-label="`移除任务 ${task.name}`"
          @click="emit('remove', task.id)"
        >
          <XCircle class="size-3.5" />
        </Button>
      </div>
      <!-- 独立进度条 -->
      <div class="h-1 overflow-hidden rounded-full bg-muted" role="progressbar" :aria-valuenow="task.progress" aria-valuemin="0" aria-valuemax="100">
        <div
          class="h-full rounded-full transition-all duration-200"
          :class="task.status === 'failed' ? 'bg-destructive' : task.status === 'completed' ? 'bg-success' : 'bg-primary'"
          :style="{ width: `${task.progress}%` }"
        />
      </div>
      <p v-if="task.status === 'failed' && task.error" class="text-xs text-destructive">{{ task.error }}</p>
    </div>
  </div>
</template>
