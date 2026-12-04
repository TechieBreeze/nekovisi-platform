<script setup lang="ts">
import type { Component } from 'vue'

import { cn } from '@/lib/utils'

export interface SegmentOption {
  key: string
  label: string
  icon?: Component
}

defineProps<{
  options: SegmentOption[]
  modelValue: string
}>()

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()
</script>

<template>
  <div class="flex gap-1 rounded-lg bg-muted/80 p-0.5" role="tablist" aria-label="视图切换">
    <button
      v-for="opt in options"
      :key="opt.key"
      type="button"
      role="tab"
      :aria-selected="opt.key === modelValue"
      :class="
        cn(
          'inline-flex items-center gap-1.5 rounded-md px-2.5 py-1 text-xs font-medium transition-[color,background-color,box-shadow] duration-150 focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-ring',
          opt.key === modelValue
            ? 'bg-card text-foreground shadow-sm'
            : 'text-muted-foreground hover:text-foreground',
        )
      "
      @click="emit('update:modelValue', opt.key)"
    >
      <component :is="opt.icon" v-if="opt.icon" class="size-3.5" />
      {{ opt.label }}
    </button>
  </div>
</template>
