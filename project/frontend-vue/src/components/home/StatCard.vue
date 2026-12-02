<script setup lang="ts">
// 统计卡：支持可选路由跳转、tabular-nums 数字对齐、语义化无障碍结构
import type { Component } from 'vue'
import { ArrowUpRight } from 'lucide-vue-next'

withDefaults(
  defineProps<{
    label: string
    value: string | number
    hint?: string
    icon?: Component
    to?: string
  }>(),
  { hint: '', icon: undefined, to: undefined },
)
</script>

<template>
  <RouterLink
    v-if="to"
    :to="to"
    class="group block rounded-lg border bg-card p-4 transition-colors hover:border-primary/40 hover:bg-accent/20 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
  >
    <div class="flex items-center justify-between gap-2">
      <span class="text-xs font-medium text-muted-foreground">{{ label }}</span>
      <div class="flex items-center gap-1 text-muted-foreground/70">
        <component :is="icon" v-if="icon" class="size-4" aria-hidden="true" />
        <ArrowUpRight
          class="size-3.5 opacity-0 transition-opacity group-hover:opacity-100"
          aria-hidden="true"
        />
      </div>
    </div>
    <div class="mt-2 font-mono text-2xl font-semibold tabular-nums tracking-tight text-foreground sm:text-3xl">
      {{ value }}
    </div>
    <p v-if="hint" class="mt-1 truncate text-xs text-muted-foreground">{{ hint }}</p>
  </RouterLink>

  <div v-else class="rounded-lg border bg-card p-4">
    <div class="flex items-center justify-between gap-2">
      <span class="text-xs font-medium text-muted-foreground">{{ label }}</span>
      <component :is="icon" v-if="icon" class="size-4 text-muted-foreground/70" aria-hidden="true" />
    </div>
    <div class="mt-2 font-mono text-2xl font-semibold tabular-nums tracking-tight text-foreground sm:text-3xl">
      {{ value }}
    </div>
    <p v-if="hint" class="mt-1 truncate text-xs text-muted-foreground">{{ hint }}</p>
  </div>
</template>
