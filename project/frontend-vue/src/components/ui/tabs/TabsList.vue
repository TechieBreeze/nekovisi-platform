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
        'inline-flex h-9 items-center justify-center rounded-md bg-muted p-1 text-muted-foreground',
        $attrs.class,
      )
    "
  >
    <slot />
  </TabsList>
</template>
