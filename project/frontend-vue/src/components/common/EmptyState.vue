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
    role="status"
    class="flex flex-col items-center justify-center gap-2 rounded-xl border border-dashed border-border-strong bg-card/40 px-6 py-12 text-center"
  >
    <div
      v-if="icon"
      aria-hidden="true"
      class="mb-1 flex size-12 items-center justify-center rounded-xl bg-primary-soft text-primary ring-1 ring-primary/10"
    >
      <component :is="icon" class="size-5" />
    </div>
    <h3 class="text-sm font-semibold text-foreground">{{ title }}</h3>
    <p v-if="description" class="max-w-sm text-[13px] leading-relaxed text-muted-foreground">
      {{ description }}
    </p>
    <div v-if="$slots.action" class="mt-3">
      <slot name="action" />
    </div>
  </div>
</template>
