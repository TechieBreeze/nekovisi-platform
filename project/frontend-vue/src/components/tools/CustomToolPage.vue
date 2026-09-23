<script setup lang="ts">
// custom-page 类型工具：全宽渲染插件提供的页面脚本（/api/tools/{toolId}/page）
// 插件脚本需以 ESM 导出 Vue 组件（default export）；失败时给出明确错误提示。
import { computed, ref, watch } from 'vue'
import { Loader2 } from 'lucide-vue-next'

import { toolPageUrl } from '@/api/tools'
import { ErrorState } from '@/components/common'
import type { Component } from 'vue'

const props = defineProps<{ toolId: string }>()

const pageComponent = ref<Component | null>(null)
const loading = ref(true)
const error = ref('')

const pageUrl = computed(() => toolPageUrl(props.toolId))

async function load() {
  pageComponent.value = null
  error.value = ''
  loading.value = true
  try {
    const mod = await import(/* @vite-ignore */ pageUrl.value)
    pageComponent.value = mod.default ?? null
    if (!pageComponent.value) {
      error.value = '自定义页面脚本未导出默认组件（default export）'
    }
  } catch (err) {
    error.value = `自定义页面加载失败：${(err as Error).message}`
  } finally {
    loading.value = false
  }
}

watch(() => props.toolId, load, { immediate: true })
</script>

<template>
  <div class="min-h-[480px]">
    <div v-if="loading" class="flex items-center justify-center gap-2 py-16 text-sm text-muted-foreground">
      <Loader2 class="size-4 animate-spin" />
      自定义页面加载中...
    </div>
    <ErrorState
      v-else-if="error"
      title="自定义页面加载失败"
      :message="error"
      @retry="load"
    />
    <component :is="pageComponent" v-else-if="pageComponent" />
    <p v-else class="py-16 text-center text-sm text-muted-foreground">该工具没有自定义页面。</p>
  </div>
</template>
