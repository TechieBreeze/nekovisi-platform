<script setup lang="ts">
import { computed } from 'vue'

import type { Component } from 'vue'
import { useRoute } from 'vue-router'

import { cn } from '@/lib/utils'

export interface NavItem {
  to: string
  label: string
  icon: Component
}

export interface NavGroup {
  label: string
  items: NavItem[]
}

const props = defineProps<{
  collapsed?: boolean
  groups: NavGroup[]
}>()

const route = useRoute()

function isActive(to: string): boolean {
  if (to === '/') return route.path === '/'
  return route.path === to || route.path.startsWith(`${to}/`)
}
</script>

<template>
  <aside
    :class="
      cn(
        'flex shrink-0 flex-col border-r bg-sidebar transition-[width] duration-150 ease-out',
        props.collapsed ? 'w-16' : 'w-66',
      )
    "
  >
    <!-- 品牌区 -->
    <div
      :class="
        cn(
          'flex h-[52px] shrink-0 items-center border-b px-4',
          props.collapsed ? 'justify-center px-0' : 'justify-between',
        )
      "
    >
      <span
        :class="
          cn(
            'truncate font-semibold tracking-tight text-sidebar-foreground',
            props.collapsed ? 'text-sm' : 'text-[15px]',
          )
        "
      >
        {{ props.collapsed ? 'N' : 'Nekovisi 平台' }}
      </span>
    </div>

    <!-- 分组导航 -->
    <nav class="flex-1 overflow-y-auto px-3 py-3">
      <div v-for="group in props.groups" :key="group.label" class="mb-5">
        <p
          v-if="!props.collapsed"
          class="mb-1.5 px-2 text-[11px] font-medium uppercase tracking-wider text-muted-foreground/70"
        >
          {{ group.label }}
        </p>
        <div class="space-y-0.5">
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            :title="props.collapsed ? item.label : undefined"
            :class="
              cn(
                'flex items-center gap-3 rounded-md px-2.5 py-2 text-sm font-medium transition-colors duration-150',
                props.collapsed && 'justify-center px-0',
                isActive(item.to)
                  ? 'bg-sidebar-accent text-sidebar-accent-foreground'
                  : 'text-muted-foreground hover:bg-accent hover:text-accent-foreground',
              )
            "
          >
            <component :is="item.icon" class="size-4 shrink-0" />
            <span v-if="!props.collapsed" class="truncate">{{ item.label }}</span>
          </RouterLink>
        </div>
      </div>
    </nav>

    <!-- 底部版本（03：版本号移入顶栏，此处保留占位） -->
    <div v-if="!props.collapsed" class="shrink-0 border-t px-4 py-3 text-xs text-muted-foreground">
      ContestHelper · 迁移中
    </div>
  </aside>
</template>
