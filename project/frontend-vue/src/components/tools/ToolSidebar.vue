<script setup lang="ts">
// 工具目录侧栏（05 §2 左栏，>=lg 显示）：按 category 分组可折叠 + SearchInput 过滤 + 当前项高亮
import { computed, ref } from 'vue'
import { ChevronDown, ChevronRight, Wrench } from 'lucide-vue-next'
import { useRoute } from 'vue-router'

import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { cn } from '@/lib/utils'
import type { ToolManifest } from '@/types/tool'

const props = defineProps<{
  tools: ToolManifest[]
  loading?: boolean
}>()

const route = useRoute()
const query = ref('')
const collapsedGroups = ref<Set<string>>(new Set())

const filtered = computed(() => {
  const q = query.value.trim().toLowerCase()
  if (!q) return props.tools
  return props.tools.filter(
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
  // 组内按名称 zh-CN 排序
  for (const list of map.values()) list.sort((a, b) => a.name.localeCompare(b.name, 'zh-CN'))
  return [...map.entries()]
})

function toggleGroup(category: string) {
  const next = new Set(collapsedGroups.value)
  if (next.has(category)) next.delete(category)
  else next.add(category)
  collapsedGroups.value = next
}

function isActive(toolId: string): boolean {
  return route.params.toolId === toolId
}
</script>

<template>
  <div class="flex h-full flex-col gap-2">
    <div class="flex items-center gap-1.5 px-1 pt-1">
      <Wrench class="size-3.5 text-muted-foreground" />
      <span class="text-xs font-medium text-muted-foreground">工具目录</span>
    </div>
    <Input v-model="query" placeholder="搜索工具..." class="h-8 text-xs" aria-label="搜索工具" />

    <div class="min-h-0 flex-1 space-y-0.5 overflow-y-auto pr-0.5">
      <div v-for="[category, tools] in groups" :key="category" class="space-y-0.5">
        <button
          type="button"
          class="flex w-full items-center gap-1 rounded-md px-2 py-1.5 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"
          @click="toggleGroup(category)"
        >
          <ChevronDown v-if="!collapsedGroups.has(category)" class="size-3.5" />
          <ChevronRight v-else class="size-3.5" />
          {{ category }}
          <span class="ml-auto text-[11px] text-muted-foreground/60">{{ tools.length }}</span>
        </button>
        <div v-if="!collapsedGroups.has(category)" class="space-y-0.5 pl-2">
          <RouterLink
            v-for="tool in tools"
            :key="tool.id"
            :to="`/tools/${tool.id}`"
            class="flex items-center gap-2 rounded-md px-2.5 py-1.5 text-[13px] transition-colors"
            :class="
              isActive(tool.id)
                ? 'bg-primary-muted font-medium text-primary'
                : 'text-foreground hover:bg-accent hover:text-accent-foreground'
            "
          >
            <span class="truncate">{{ tool.name }}</span>
          </RouterLink>
        </div>
      </div>
      <p v-if="!loading && filtered.length === 0" class="px-2 py-4 text-center text-xs text-muted-foreground">
        无匹配工具
      </p>
    </div>
  </div>
</template>
