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
        'fixed inset-y-0 left-0 z-40 flex shrink-0 flex-col border-r border-border/80 bg-sidebar transition-transform duration-200 ease-out md:static md:translate-x-0 md:transition-[width] md:duration-150',
        props.mobileOpen ? 'w-64 translate-x-0 shadow-lg md:shadow-none' : '-translate-x-full md:translate-x-0',
        props.collapsed ? 'md:w-16' : 'md:w-60',
      )
    "
  >
    <!-- 品牌区 -->
    <div
      :class="
        cn(
          'flex h-14 shrink-0 items-center border-b border-border/70 px-4',
          props.collapsed && !props.mobileOpen ? 'md:justify-center md:px-0' : 'justify-between',
        )
      "
    >
      <RouterLink
        to="/"
        class="group flex min-w-0 items-center gap-2.5 rounded-md focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        aria-label="Nekovisi 平台首页"
      >
        <span
          class="flex size-8 shrink-0 items-center justify-center rounded-lg bg-brand-gradient text-sm font-bold tracking-tight text-white shadow-sm shadow-primary/30 transition-transform motion-safe:group-hover:scale-105"
          aria-hidden="true"
        >
          N
        </span>
        <span v-if="!props.collapsed || props.mobileOpen" class="min-w-0">
          <span class="block truncate text-[15px] font-semibold leading-tight tracking-tight text-sidebar-foreground">
            Nekovisi 平台
          </span>
          <span class="mt-0.5 block truncate text-[11px] leading-none text-muted-foreground">
            ContestHelper
          </span>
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
          class="mb-1.5 px-2.5 text-[11px] font-semibold uppercase tracking-wider text-muted-foreground/70"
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
                  'group relative flex items-center gap-3 rounded-lg px-2.5 py-2 text-sm font-medium transition-colors duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring',
                  props.collapsed && !props.mobileOpen && 'md:justify-center md:px-0',
                  isActive(item.to)
                    ? 'bg-primary-soft text-primary'
                    : 'text-muted-foreground hover:bg-accent/70 hover:text-foreground',
                )
              "
            >
              <!-- 激活指示条：形状标识，不只靠颜色区分当前页 -->
              <span
                v-if="isActive(item.to)"
                class="absolute inset-y-1.5 left-0 w-1 rounded-r-full bg-primary"
                aria-hidden="true"
              />
              <component
                :is="item.icon"
                :class="
                  cn(
                    'size-4 shrink-0 transition-colors',
                    isActive(item.to) ? 'text-primary' : 'text-muted-foreground group-hover:text-foreground',
                  )
                "
                aria-hidden="true"
              />
              <span v-if="!props.collapsed || props.mobileOpen" class="truncate">{{ item.label }}</span>
            </RouterLink>
          </li>
        </ul>
      </div>
    </nav>

    <!-- 底部品牌签名 -->
    <div
      v-if="!props.collapsed || props.mobileOpen"
      class="shrink-0 border-t border-border/70 px-4 py-2.5"
    >
      <div class="flex items-center justify-between gap-2 text-[11px] text-muted-foreground">
        <span class="truncate">ACM 竞赛办赛工作台</span>
        <span class="shrink-0 font-mono">v0.1.0</span>
      </div>
    </div>
  </aside>
</template>
