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
  <div
    role="alert"
    class="flex flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-destructive/30 bg-destructive-muted/20 px-6 py-12 text-center"
  >
    <div
      aria-hidden="true"
      class="mb-1 flex size-12 items-center justify-center rounded-xl bg-destructive-muted text-destructive ring-1 ring-destructive/15"
    >
      <CircleAlert class="size-5" />
    </div>
    <h3 class="text-sm font-semibold text-foreground">{{ title }}</h3>
    <p v-if="message" class="max-w-sm break-all text-[13px] leading-relaxed text-muted-foreground">
      {{ message }}
    </p>
    <Button variant="outline" size="sm" class="mt-3" @click="emit('retry')">
      <RefreshCw class="size-3.5" aria-hidden="true" />
      重试
    </Button>
  </div>
</template>
