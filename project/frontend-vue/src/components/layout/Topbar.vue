<script setup lang="ts">
import { computed } from 'vue'
import { LogOut, Menu, PanelLeftClose, PanelLeftOpen } from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { useAuthStore } from '@/stores/auth'

import ThemeToggle from './ThemeToggle.vue'

const props = defineProps<{
  collapsed: boolean
  mobileOpen?: boolean
}>()

const emit = defineEmits<{
  'toggle-collapsed': []
  'toggle-mobile': []
}>()

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const breadcrumb = computed(() => {
  const title = (route.meta.title as string | undefined) ?? '首页'
  const group = route.meta.group as string | undefined
  return group ? `${group} / ${title}` : title
})

async function handleLogout() {
  await auth.logout()
  router.replace('/login')
}
</script>

<template>
  <header
    class="flex h-[52px] shrink-0 items-center justify-between gap-2 border-b bg-card/80 px-3 backdrop-blur sm:px-4"
  >
    <div class="flex min-w-0 items-center gap-2">
      <!-- 移动端抽屉触发器 -->
      <Button
        variant="ghost"
        size="icon"
        class="size-8 shrink-0 md:hidden"
        :aria-label="props.mobileOpen ? '关闭导航菜单' : '打开导航菜单'"
        :aria-expanded="Boolean(props.mobileOpen)"
        @click="emit('toggle-mobile')"
      >
        <Menu class="size-4" aria-hidden="true" />
      </Button>

      <!-- 桌面端折叠切换 -->
      <Button
        variant="ghost"
        size="icon"
        class="hidden size-8 shrink-0 md:inline-flex"
        :aria-label="props.collapsed ? '展开侧边栏' : '折叠侧边栏'"
        :aria-expanded="!props.collapsed"
        @click="emit('toggle-collapsed')"
      >
        <PanelLeftClose v-if="!props.collapsed" class="size-4" aria-hidden="true" />
        <PanelLeftOpen v-else class="size-4" aria-hidden="true" />
      </Button>

      <nav aria-label="当前位置" class="min-w-0">
        <span class="block truncate text-sm font-medium text-muted-foreground">{{ breadcrumb }}</span>
      </nav>
    </div>

    <div class="flex shrink-0 items-center gap-1.5 sm:gap-2">
      <ThemeToggle />
      <span class="hidden px-1 font-mono text-xs text-muted-foreground sm:inline">v0.1.0</span>
      <div class="mx-0.5 hidden h-4 w-px bg-border sm:block" aria-hidden="true" />
      <span class="hidden max-w-28 truncate text-[13px] text-muted-foreground sm:inline">
        {{ auth.user?.username }}
      </span>
      <Badge variant="secondary" class="hidden sm:inline-flex">{{ auth.user?.role }}</Badge>
      <Button variant="ghost" size="icon" class="size-8" aria-label="退出登录" @click="handleLogout">
        <LogOut class="size-4" aria-hidden="true" />
      </Button>
    </div>
  </header>
</template>
