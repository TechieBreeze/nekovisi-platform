<script setup lang="ts">
import { computed } from 'vue'

import { Construction } from 'lucide-vue-next'
import { useRoute } from 'vue-router'

const route = useRoute()
const title = computed(() => route.meta.title ?? '功能页')
</script>

<template>
  <div
    class="flex min-h-[50vh] flex-col items-center justify-center gap-2 rounded-xl border border-dashed bg-card/50 p-10 text-center"
  >
    <div class="mb-1 flex size-12 items-center justify-center rounded-full bg-muted text-muted-foreground">
      <Construction class="size-6" />
    </div>
    <h2 class="text-base font-semibold text-foreground">{{ title }}</h2>
    <p class="text-sm text-muted-foreground">该模块迁移中，Phase 2 后可用。</p>
  </div>
</template>
