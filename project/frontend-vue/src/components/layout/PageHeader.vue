<script setup lang="ts">
defineProps<{
  title: string
  desc?: string
}>()
</script>

<template>
  <header class="flex flex-wrap items-start justify-between gap-x-4 gap-y-3">
    <div class="min-w-0 space-y-1">
      <h1 class="text-[22px] font-semibold leading-tight tracking-tight text-foreground sm:text-2xl">{{ title }}</h1>
      <p v-if="desc" class="text-[13px] leading-relaxed text-muted-foreground">{{ desc }}</p>
    </div>
    <!-- 窄屏下操作区独占一行并允许换行，避免按钮组被挤出视口 -->
    <div v-if="$slots.actions" class="flex w-full min-w-0 shrink-0 flex-wrap items-center gap-2 sm:w-auto">
      <slot name="actions" />
    </div>
  </header>
</template>
