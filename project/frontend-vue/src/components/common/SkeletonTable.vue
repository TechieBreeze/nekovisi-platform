<script setup lang="ts">
import { Skeleton } from '@/components/ui/skeleton'
import { cn } from '@/lib/utils'

withDefaults(
  defineProps<{
    rows?: number
    cols?: number
    density?: 'standard' | 'compact'
  }>(),
  { rows: 6, cols: 4, density: 'standard' },
)
</script>

<template>
  <div class="w-full" role="status" aria-busy="true" aria-label="正在加载数据">
    <!-- 表头骨架 -->
    <div
      :class="
        cn(
          'flex items-center gap-6 border-b bg-muted/60',
          density === 'standard' ? 'px-3 py-2.5' : 'px-2.5 py-2',
        )
      "
    >
      <Skeleton v-for="i in cols" :key="i" class="h-3.5 w-16" />
    </div>
    <!-- 行骨架 -->
    <div v-for="r in rows" :key="r" class="flex items-center gap-6 border-b px-3 py-2.5 last:border-0">
      <Skeleton v-for="i in cols" :key="i" class="h-3.5" :class="i === 1 ? 'w-1/3' : 'w-14'" />
    </div>
  </div>
</template>
