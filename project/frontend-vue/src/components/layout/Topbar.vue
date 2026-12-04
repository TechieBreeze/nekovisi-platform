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

const pageTitle = computed(() => (route.meta.title as string | undefined) ?? '首页')
const pageGroup = computed(() => route.meta.group as string | undefined)
const initial = computed(() => (auth.user?.username ?? '?').slice(0, 1).toUpperCase())

async function handleLogout() {
  await auth.logout()
  router.replace('/login')
}
</script>

<template>
  <header
    class="flex h-14 shrink-0 items-center justify-between gap-2 border-b border-border/70 bg-card/80 px-3 backdrop-blur-md sm:px-4"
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

      <!-- 面包屑：分组（弱）/ 当前页（强） -->
      <nav aria-label="当前位置" class="min-w-0">
        <ol class="flex min-w-0 items-center gap-1.5 text-sm">
          <li v-if="pageGroup" class="hidden shrink-0 text-muted-foreground sm:block">{{ pageGroup }}</li>
          <li v-if="pageGroup" aria-hidden="true" class="hidden shrink-0 text-muted-foreground/50 sm:block">/</li>
          <li class="truncate font-medium text-foreground">{{ pageTitle }}</li>
        </ol>
      </nav>
    </div>

    <div class="flex shrink-0 items-center gap-1.5 sm:gap-2">
      <ThemeToggle />
      <div class="mx-0.5 hidden h-4 w-px bg-border sm:block" aria-hidden="true" />
      <div class="flex items-center gap-2 rounded-full border border-border/70 bg-background/60 py-1 pl-1 pr-2.5">
        <span
          class="flex size-6 shrink-0 items-center justify-center rounded-full bg-brand-gradient text-[11px] font-semibold text-white"
          aria-hidden="true"
        >
          {{ initial }}
        </span>
        <span class="hidden max-w-28 truncate text-[13px] font-medium text-foreground sm:inline">
          {{ auth.user?.username }}
        </span>
        <Badge variant="secondary" class="hidden sm:inline-flex">{{ auth.user?.role }}</Badge>
      </div>
      <Button variant="ghost" size="icon" class="size-8" aria-label="退出登录" title="退出登录" @click="handleLogout">
        <LogOut class="size-4" aria-hidden="true" />
      </Button>
    </div>
  </header>
</template>
