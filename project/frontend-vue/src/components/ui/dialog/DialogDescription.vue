<script setup lang="ts">
import { DialogDescription, type DialogDescriptionProps } from 'reka-ui'

import { cn } from '@/lib/utils'

const props = defineProps<DialogDescriptionProps>()
</script>

<template>
  <DialogDescription
    v-bind="props"
    :class="cn('text-[13px] leading-relaxed text-muted-foreground', $attrs.class)"
  >
    <slot />
  </DialogDescription>
</template>
