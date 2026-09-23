<script setup lang="ts">
import { DialogTitle, type DialogTitleProps } from 'reka-ui'

import { cn } from '@/lib/utils'

const props = defineProps<DialogTitleProps>()
</script>

<template>
  <DialogTitle
    v-bind="props"
    :class="cn('text-lg font-semibold leading-none tracking-tight', $attrs.class)"
  >
    <slot />
  </DialogTitle>
</template>
