<script setup lang="ts">
import { TabsContent, type TabsContentProps } from 'reka-ui'

import { cn } from '@/lib/utils'

const props = defineProps<TabsContentProps>()
</script>

<template>
  <TabsContent
    v-bind="props"
    :class="cn('mt-2 focus-visible:outline-none', $attrs.class)"
  >
    <slot />
  </TabsContent>
</template>
