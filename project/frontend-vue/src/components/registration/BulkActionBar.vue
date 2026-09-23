<script setup lang="ts">
// 批量操作条（04 组件体系 §3.2）：已选 N 项 + 操作插槽 + 取消
import { X } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'

defineProps<{
  count: number
}>()

const emit = defineEmits<{
  clear: []
}>()
</script>

<template>
  <div class="flex flex-wrap items-center gap-2">
    <span class="text-[13px] text-muted-foreground">已选 {{ count }} 项</span>
    <div class="flex items-center gap-2">
      <slot />
    </div>
    <Button variant="ghost" size="sm" class="h-7 px-2 text-xs" @click="emit('clear')">
      <X class="size-3.5" />
      取消
    </Button>
  </div>
</template>
