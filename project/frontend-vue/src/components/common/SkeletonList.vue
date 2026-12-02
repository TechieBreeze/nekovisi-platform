<script setup lang="ts">
import { Skeleton } from '@/components/ui/skeleton'

withDefaults(
  defineProps<{
    count?: number
  }>(),
  { count: 3 },
)
</script>

<template>
  <div class="space-y-3" role="status" aria-busy="true" aria-label="正在加载列表">
    <div v-for="i in count" :key="i" class="rounded-lg border bg-card p-5">
      <div class="flex items-center justify-between">
        <Skeleton class="h-4 w-32" />
        <Skeleton class="h-5 w-16 rounded-full" />
      </div>
      <Skeleton class="mt-4 h-3.5 w-2/3" />
      <Skeleton class="mt-2 h-3.5 w-1/2" />
    </div>
  </div>
</template>
