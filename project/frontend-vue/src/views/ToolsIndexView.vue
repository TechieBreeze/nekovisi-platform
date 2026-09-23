<script setup lang="ts">
// 工具中心 /tools（05 §2 目录入口）：按 category 分组的工具卡片网格，点击进入工具页
import { computed, onMounted, ref } from 'vue'
import { ChevronRight, Wrench } from 'lucide-vue-next'

import { listTools } from '@/api/tools'
import { EmptyState, ErrorState, SkeletonList } from '@/components/common'
import PageHeader from '@/components/layout/PageHeader.vue'
import { Input } from '@/components/ui/input'
import type { ToolManifest } from '@/types/tool'

const tools = ref<ToolManifest[]>([])
const loading = ref(true)
const error = ref('')
const query = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    tools.value = await listTools()
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)

const filtered = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (!q) return tools.value
  return tools.value.filter(
    (t) => t.name.toLowerCase().includes(q) || t.description.toLowerCase().includes(q) || t.category.toLowerCase().includes(q),
  )
})

const groups = computed(() => {
  const map = new Map<string, ToolManifest[]>()
  for (const tool of filtered.value) {
    const category = tool.category || '未分类'
    if (!map.has(category)) map.set(category, [])
    map.get(category)!.push(tool)
  }
  for (const list of map.values()) list.sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
  return [...map.entries()]
})
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="工具中心" desc="声明式工具插件（Python handler.py），执行结果支持文本/表格/图表/下载">
      <template #actions>
        <Input v-model="query" placeholder="搜索工具..." class="h-9 w-56" aria-label="搜索工具" />
      </template>
    </PageHeader>

    <SkeletonList v-if="loading" :count="3" />

    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <EmptyState
      v-else-if="tools.length === 0"
      title="暂无工具"
      description="将工具插件（manifest.json + handler.py）放入 data/tools/ 目录后刷新即可。"
    />

    <div v-else-if="filtered.length === 0" class="rounded-lg border bg-card p-8 text-center text-sm text-muted-foreground">
      无匹配工具
    </div>

    <div v-else class="space-y-8">
      <section v-for="[category, categoryTools] in groups" :key="category">
        <h2 class="mb-3 flex items-center gap-2 text-sm font-semibold text-foreground">
          <Wrench class="size-4 text-muted-foreground" />
          {{ category }}
          <span class="text-xs font-normal text-muted-foreground">{{ categoryTools.length }}</span>
        </h2>
        <div class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          <RouterLink
            v-for="tool in categoryTools"
            :key="tool.id"
            :to="`/tools/${tool.id}`"
            class="group rounded-lg border bg-card p-4 transition-colors hover:border-primary/40 hover:bg-accent/40"
          >
            <div class="flex items-start justify-between gap-2">
              <h3 class="font-medium text-foreground">{{ tool.name }}</h3>
              <ChevronRight class="mt-0.5 size-4 shrink-0 text-muted-foreground transition-transform group-hover:translate-x-0.5" />
            </div>
            <p class="mt-1 line-clamp-2 text-[13px] leading-relaxed text-muted-foreground">{{ tool.description }}</p>
            <p class="mt-3 text-xs text-muted-foreground/70">
              {{ tool.type === 'custom-page' ? '自定义页面' : `v${tool.version}` }}
            </p>
          </RouterLink>
        </div>
      </section>
    </div>
  </div>
</template>
