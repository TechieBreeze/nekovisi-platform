<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'

import type { Component } from 'vue'
import {
  Award,
  ClipboardList,
  Dices,
  FileText,
  FolderOpen,
  LayoutDashboard,
  ListOrdered,
  Monitor,
  Radar,
  Settings,
  Trophy,
  Wrench,
} from 'lucide-vue-next'

import SidebarNav, { type NavGroup } from './SidebarNav.vue'
import Topbar from './Topbar.vue'

const STORAGE_KEY = 'nekovisi-sidebar-collapsed'

const collapsed = ref(false)

onMounted(() => {
  collapsed.value =
    localStorage.getItem(STORAGE_KEY) === '1' || window.innerWidth < 1280
})

watch(collapsed, (v) => {
  localStorage.setItem(STORAGE_KEY, v ? '1' : '0')
})

/**
 * 侧边栏信息架构（03 布局 §1.2）：
 * 主菜单 / 工具 / 功能 / 设置 四组；未迁移页面指向「迁移中」占位壳。
 */
const navGroups: NavGroup[] = [
  {
    label: '主菜单',
    items: [
      { to: '/', label: '首页', icon: LayoutDashboard as Component },
      { to: '/contests', label: '比赛管理', icon: Trophy as Component },
      { to: '/registration', label: '报名管理', icon: ClipboardList as Component },
      { to: '/rooms', label: '机房管理', icon: Monitor as Component },
      { to: '/accounts', label: 'OJ 概览', icon: Radar as Component },
      { to: '/files', label: '资料管理', icon: FolderOpen as Component },
    ],
  },
  {
    label: '工具',
    items: [
      { to: '/templates', label: '模板管理', icon: FileText as Component },
      { to: '/tools', label: '工具中心', icon: Wrench as Component },
    ],
  },
  {
    label: '功能',
    items: [
      { to: '/lottery', label: '抽奖', icon: Dices as Component },
      { to: '/award', label: '颁奖', icon: Award as Component },
      { to: '/rollcall', label: '滚榜', icon: ListOrdered as Component },
    ],
  },
  {
    label: '设置',
    items: [{ to: '/settings/oj', label: 'OJ 配置', icon: Settings as Component }],
  },
]
</script>

<template>
  <div class="flex h-full overflow-hidden bg-background">
    <SidebarNav :collapsed="collapsed" :groups="navGroups" />
    <div class="flex min-w-0 flex-1 flex-col">
      <Topbar :collapsed="collapsed" @toggle-collapsed="collapsed = !collapsed" />
      <main data-scroll-main class="flex-1 min-h-0 overflow-auto">
        <div class="mx-auto flex h-full w-full max-w-[1440px] flex-col gap-6 p-6">
          <slot />
        </div>
      </main>
    </div>
  </div>
</template>
