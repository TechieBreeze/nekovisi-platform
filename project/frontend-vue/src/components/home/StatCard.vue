<script setup lang="ts">
// 统计卡（05 §1 首页统计条）：数字 text-3xl font-mono font-semibold
import type { Component } from 'vue'

withDefaults(
  defineProps<{
    label: string
    value: string | number
    icon?: Component
  }>(),
  { icon: undefined },
)
</script>

<template>
  <div class="rounded-lg border bg-card p-5">
    <div class="flex items-center justify-between">
      <span class="text-[13px] text-muted-foreground">{{ label }}</span>
      <component :is="icon" v-if="icon" class="size-4 text-muted-foreground/60" />
    </div>
    <div class="mt-2 font-mono text-3xl font-semibold tracking-tight text-foreground">{{ value }}</div>
  </div>
</template>
