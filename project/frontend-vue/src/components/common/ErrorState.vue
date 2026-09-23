<script setup lang="ts">
import { CircleAlert, RefreshCw } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'

withDefaults(
  defineProps<{
    title?: string
    message?: string
  }>(),
  { title: '加载失败', message: '' },
)

const emit = defineEmits<{
  retry: []
}>()
</script>

<template>
  <div class="flex flex-col items-center justify-center gap-2 rounded-lg border border-dashed bg-card/40 px-6 py-14 text-center">
    <div class="mb-1 flex size-12 items-center justify-center rounded-full bg-destructive-muted text-destructive">
      <CircleAlert class="size-6" />
    </div>
    <h3 class="text-base font-semibold text-foreground">{{ title }}</h3>
    <p v-if="message" class="max-w-sm break-all text-[13px] leading-relaxed text-muted-foreground">
      {{ message }}
    </p>
    <Button variant="outline" size="sm" class="mt-3" @click="emit('retry')">
      <RefreshCw class="size-3.5" />
      重试
    </Button>
  </div>
</template>
