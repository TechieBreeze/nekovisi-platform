<script setup lang="ts">
import { TabsTrigger, type TabsTriggerProps } from 'reka-ui'

import { cn } from '@/lib/utils'

const props = defineProps<TabsTriggerProps>()
</script>

<template>
  <TabsTrigger
    v-bind="props"
    :class="
      cn(
        // 选中态只换底色/文字/投影，不改尺寸（避免选中时抖动）；投影在强制色模式下失效，
        // 但选中项仍有「底色块 vs 透明」这一形状差异作为非颜色标识
        'inline-flex shrink-0 items-center justify-center gap-1.5 whitespace-nowrap rounded-md px-3 py-1 text-[13px] font-medium transition-[color,background-color,box-shadow] duration-150 hover:text-foreground focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-ring disabled:pointer-events-none disabled:opacity-50 data-[state=active]:bg-card data-[state=active]:text-foreground data-[state=active]:shadow-sm',
        $attrs.class,
      )
    "
  >
    <slot />
  </TabsTrigger>
</template>
