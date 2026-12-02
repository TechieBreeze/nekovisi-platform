<script setup lang="ts">
import type { Component } from 'vue'
import { X } from 'lucide-vue-next'
import { useRoute } from 'vue-router'

import { Button } from '@/components/ui/button'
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
  mobileOpen?: boolean
  groups: NavGroup[]
}>()

const emit = defineEmits<{
  'close-mobile': []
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
        'fixed inset-y-0 left-0 z-40 flex shrink-0 flex-col border-r bg-sidebar transition-transform duration-200 ease-out md:static md:translate-x-0 md:transition-[width] md:duration-150',
        props.mobileOpen ? 'w-64 translate-x-0 shadow-lg md:shadow-none' : '-translate-x-full md:translate-x-0',
        props.collapsed ? 'md:w-16' : 'md:w-60',
      )
    "
  >
    <!-- 品牌区 -->
    <div
      :class="
        cn(
          'flex h-[52px] shrink-0 items-center border-b px-4',
          props.collapsed && !props.mobileOpen ? 'md:justify-center md:px-0' : 'justify-between',
        )
      "
    >
      <RouterLink
        to="/"
        class="flex min-w-0 items-center gap-2.5 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        aria-label="Nekovisi 平台首页"
      >
        <span
          class="flex size-7 shrink-0 items-center justify-center rounded-md bg-primary text-xs font-bold tracking-tight text-primary-foreground"
          aria-hidden="true"
        >
          N
        </span>
        <span
          v-if="!props.collapsed || props.mobileOpen"
          class="truncate text-[15px] font-semibold tracking-tight text-sidebar-foreground"
        >
          Nekovisi 平台
        </span>
      </RouterLink>
      <Button
        variant="ghost"
        size="icon"
        class="size-8 shrink-0 md:hidden"
        aria-label="关闭导航菜单"
        @click="emit('close-mobile')"
      >
        <X class="size-4" aria-hidden="true" />
      </Button>
    </div>

    <!-- 分组导航 -->
    <nav aria-label="主导航" class="flex-1 overflow-y-auto px-3 py-3">
      <div v-for="group in props.groups" :key="group.label" class="mb-5 last:mb-0">
        <p
          v-if="!props.collapsed || props.mobileOpen"
          class="mb-1.5 px-2.5 text-[11px] font-medium uppercase tracking-wider text-muted-foreground/75"
        >
          {{ group.label }}
        </p>
        <ul role="list" class="space-y-0.5">
          <li v-for="item in group.items" :key="item.to">
            <RouterLink
              :to="item.to"
              :title="props.collapsed && !props.mobileOpen ? item.label : undefined"
              :aria-label="props.collapsed && !props.mobileOpen ? item.label : undefined"
              :aria-current="isActive(item.to) ? 'page' : undefined"
              :class="
                cn(
                  'flex items-center gap-3 rounded-md px-2.5 py-2 text-sm font-medium transition-colors duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                  props.collapsed && !props.mobileOpen && 'md:justify-center md:px-0',
                  isActive(item.to)
                    ? 'bg-sidebar-accent text-sidebar-accent-foreground'
                    : 'text-muted-foreground hover:bg-accent hover:text-accent-foreground',
                )
              "
            >
              <component :is="item.icon" class="size-4 shrink-0" aria-hidden="true" />
              <span v-if="!props.collapsed || props.mobileOpen" class="truncate">{{ item.label }}</span>
            </RouterLink>
          </li>
        </ul>
      </div>
    </nav>

    <!-- 底部品牌签名 -->
    <div
      v-if="!props.collapsed || props.mobileOpen"
      class="shrink-0 border-t px-4 py-2.5 text-[11px] text-muted-foreground"
    >
      ACM 竞赛办赛工作台
    </div>
  </aside>
</template>
