<script setup lang="ts">
import { TabsList, type TabsListProps } from 'reka-ui'

import { cn } from '@/lib/utils'

const props = defineProps<TabsListProps>()
</script>

<template>
  <TabsList
    v-bind="props"
    :class="
      cn(
        // w-max + mx-auto：放得下时收成居中的分段胶囊；放不下时从左侧开始横向滚动（不换行）
        'mx-auto inline-flex h-9 w-max max-w-full items-center justify-start gap-0.5 overflow-x-auto rounded-lg bg-muted/80 p-1 text-muted-foreground',
        '[scrollbar-width:none] [&::-webkit-scrollbar]:hidden',
        $attrs.class,
      )
    "
  >
    <slot />
  </TabsList>
</template>
