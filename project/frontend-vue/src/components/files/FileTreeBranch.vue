<script setup lang="ts">
// 文件夹树分支（递归）：可折叠层级 + 选中高亮；通过文件名的自引用实现递归。
import { ChevronDown, ChevronRight, Folder } from 'lucide-vue-next'
import { computed, ref } from 'vue'

import { cn } from '@/lib/utils'
import type { FileNode } from '@/types/file'

const props = defineProps<{
  node: FileNode
  depth: number
  currentPath: string
}>()

const emit = defineEmits<{
  select: [path: string]
}>()

const open = ref(isAncestor(props.node.path))

function isAncestor(path: string): boolean {
  if (!props.currentPath) return false
  return props.currentPath.startsWith(`${path}/`)
}

const active = computed(() => props.node.path === props.currentPath)
const childDirs = computed(() => props.node.children?.filter((c) => c.is_dir) ?? [])

function toggle() {
  open.value = !open.value
}

function select() {
  emit('select', props.node.path)
}
</script>

<template>
  <div>
    <div
      class="group flex items-center rounded-md pr-1 transition-colors"
      :class="active ? 'bg-primary-muted' : 'hover:bg-accent'"
    >
      <button
        type="button"
        class="flex h-6 w-6 shrink-0 items-center justify-center rounded text-muted-foreground hover:bg-muted"
        :aria-label="open ? '收起' : '展开'"
        @click.stop="toggle"
      >
        <ChevronDown v-if="open" class="size-3.5" />
        <ChevronRight v-else class="size-3.5" />
      </button>
      <button
        type="button"
        class="flex min-w-0 flex-1 items-center gap-2 py-1.5 text-[13px] transition-colors"
        :class="active ? 'font-medium text-primary' : 'text-foreground'"
        :style="{ paddingLeft: `${(depth - 1) * 14}px` }"
        @click="select"
      >
        <Folder class="size-4 shrink-0 text-warning" />
        <span class="truncate">{{ node.name }}</span>
      </button>
    </div>
    <div v-if="open && childDirs.length > 0" class="ml-2.5 border-l border-border pl-1">
      <FileTreeBranch
        v-for="child in childDirs"
        :key="child.path"
        :node="child"
        :depth="depth + 1"
        :current-path="currentPath"
        @select="emit('select', $event)"
      />
    </div>
  </div>
</template>
