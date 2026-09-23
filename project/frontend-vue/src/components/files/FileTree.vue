<script setup lang="ts">
// 文件夹树（05 §9 双栏左栏）：递归可折叠层级 + 选中高亮 + 点击选择
// 仅展示目录节点；文件在右栏列表中浏览。
import { FolderOpen } from 'lucide-vue-next'

import { cn } from '@/lib/utils'
import type { FileNode } from '@/types/file'

import FileTreeBranch from './FileTreeBranch.vue'

defineProps<{
  nodes: FileNode[]
  /** 当前选中目录 path（'' = 根目录） */
  currentPath: string
}>()

const emit = defineEmits<{
  select: [path: string]
}>()
</script>

<template>
  <div class="space-y-0.5">
    <!-- 根目录 -->
    <button
      type="button"
      class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-[13px] transition-colors"
      :class="
        currentPath === ''
          ? 'bg-primary-muted font-medium text-primary'
          : 'text-foreground hover:bg-accent hover:text-accent-foreground'
      "
      @click="emit('select', '')"
    >
      <FolderOpen class="size-4 shrink-0 text-primary" />
      <span class="truncate">全部文件</span>
    </button>

    <FileTreeBranch
      v-for="node in nodes.filter((n) => n.is_dir)"
      :key="node.path"
      :node="node"
      :depth="1"
      :current-path="currentPath"
      @select="emit('select', $event)"
    />
  </div>
</template>
