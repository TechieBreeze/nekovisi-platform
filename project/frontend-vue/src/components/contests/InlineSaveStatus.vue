<script setup lang="ts">
// 失焦自动保存状态（04 §4.4）：未保存/保存中/已保存/失败重试，避免静默 onBlur
import { CheckCircle2, Loader2, RotateCw, TriangleAlert } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

export type SaveStatus = 'idle' | 'saving' | 'saved' | 'error'

defineProps<{
  status: SaveStatus
}>()

const emit = defineEmits<{
  retry: []
}>()
</script>

<template>
  <span class="inline-flex items-center gap-1 text-xs">
    <Loader2 v-if="status === 'saving'" class="size-3 animate-spin text-muted-foreground" />
    <CheckCircle2 v-else-if="status === 'saved'" class="size-3 text-success" />
    <TriangleAlert v-else-if="status === 'error'" class="size-3 text-destructive" />
    <span
      :class="
        cn(
          status === 'error' && 'text-destructive',
          (status === 'idle' || status === 'saving') && 'text-muted-foreground',
          status === 'saved' && 'text-success',
        )
      "
    >
      <template v-if="status === 'idle'">未保存</template>
      <template v-else-if="status === 'saving'">保存中...</template>
      <template v-else-if="status === 'saved'">已保存</template>
      <template v-else>保存失败</template>
    </span>
    <Button v-if="status === 'error'" variant="ghost" size="sm" class="h-5 px-1.5 text-xs text-destructive" @click="emit('retry')">
      <RotateCw class="size-3" />
      重试
    </Button>
  </span>
</template>
