<script setup lang="ts">
defineProps<{
  title: string
  desc?: string
}>()
</script>

<template>
  <header class="flex flex-wrap items-start justify-between gap-x-4 gap-y-3">
    <div class="min-w-0 space-y-1">
      <h1 class="text-xl font-semibold tracking-tight text-foreground">{{ title }}</h1>
      <p v-if="desc" class="text-[13px] leading-relaxed text-muted-foreground">{{ desc }}</p>
    </div>
    <div v-if="$slots.actions" class="flex shrink-0 items-center gap-2">
      <slot name="actions" />
    </div>
  </header>
</template>
