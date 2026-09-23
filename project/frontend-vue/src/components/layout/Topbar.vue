<script setup lang="ts">
import { computed } from 'vue'

import { LogOut, PanelLeftClose, PanelLeftOpen } from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'

import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { useAuthStore } from '@/stores/auth'

import ThemeToggle from './ThemeToggle.vue'

const props = defineProps<{
  collapsed: boolean
}>()

const emit = defineEmits<{
  'toggle-collapsed': []
}>()

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

/** 面包屑：一级页只显示页名；二级页显示 分组 / 页名（03 布局 §1.1） */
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
    class="flex h-[52px] shrink-0 items-center justify-between border-b bg-card/60 px-4 backdrop-blur"
  >
    <div class="flex min-w-0 items-center gap-2">
      <Button
        variant="ghost"
        size="icon"
        class="size-8 shrink-0"
        :aria-label="props.collapsed ? '展开侧边栏' : '折叠侧边栏'"
        @click="emit('toggle-collapsed')"
      >
        <PanelLeftClose v-if="!props.collapsed" class="size-4" />
        <PanelLeftOpen v-else class="size-4" />
      </Button>
      <span class="truncate text-sm font-medium text-muted-foreground">{{ breadcrumb }}</span>
    </div>

    <div class="flex shrink-0 items-center gap-2">
      <!-- 进行中比赛快捷状态：Phase 2 随比赛列表迁移接入 -->
      <ThemeToggle />
      <span class="px-1 text-xs text-muted-foreground">v0.1.0</span>
      <div class="mx-1 h-4 w-px bg-border" />
      <span class="max-w-32 truncate text-[13px] text-muted-foreground">
        {{ auth.user?.username }}
      </span>
      <Badge variant="secondary">{{ auth.user?.role }}</Badge>
      <Button variant="ghost" size="icon" class="size-8" aria-label="退出登录" @click="handleLogout">
        <LogOut class="size-4" />
      </Button>
    </div>
  </header>
</template>
