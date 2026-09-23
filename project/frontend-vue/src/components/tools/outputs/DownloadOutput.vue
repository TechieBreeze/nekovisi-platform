<script setup lang="ts">
// download 输出：下载链接按钮
import { Download } from 'lucide-vue-next'

import { toolDownloadUrl } from '@/api/tools'

defineProps<{
  filename: string
  path: string
}>()
</script>

<template>
  <div class="rounded-lg border bg-card p-4">
    <a
      :href="toolDownloadUrl(path)"
      :download="filename"
      class="inline-flex h-8 items-center gap-2 rounded-md border border-input bg-background px-3 text-xs font-medium shadow-sm transition-colors hover:bg-accent hover:text-accent-foreground"
    >
      <Download class="size-3.5" />
      {{ filename }}
    </a>
  </div>
</template>
