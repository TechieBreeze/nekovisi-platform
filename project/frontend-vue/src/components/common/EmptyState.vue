<script setup lang="ts">
import type { Component } from 'vue'

withDefaults(
  defineProps<{
    title: string
    description?: string
    icon?: Component
  }>(),
  { description: '' },
)
</script>

<template>
  <div
    class="flex flex-col items-center justify-center gap-2 rounded-lg border border-dashed bg-card/40 px-6 py-14 text-center"
  >
    <div
      v-if="icon"
      class="mb-1 flex size-12 items-center justify-center rounded-full bg-muted text-muted-foreground"
    >
      <component :is="icon" class="size-6" />
    </div>
    <h3 class="text-base font-semibold text-foreground">{{ title }}</h3>
    <p v-if="description" class="max-w-sm text-[13px] leading-relaxed text-muted-foreground">
      {{ description }}
    </p>
    <div v-if="$slots.action" class="mt-3">
      <slot name="action" />
    </div>
  </div>
</template>
