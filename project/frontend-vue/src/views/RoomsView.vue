<script setup lang="ts">
import { onMounted, ref } from 'vue'

import { Monitor, Plus } from 'lucide-vue-next'

import { listRooms } from '@/api/rooms'
import { Button } from '@/components/ui/button'
import EmptyState from '@/components/common/EmptyState.vue'
import ErrorState from '@/components/common/ErrorState.vue'
import PageHeader from '@/components/layout/PageHeader.vue'
import SkeletonList from '@/components/common/SkeletonList.vue'
import type { Room } from '@/types/rooms'

import RoomCard from '@/components/rooms/RoomCard.vue'
import RoomDialog from '@/components/rooms/RoomDialog.vue'

const rooms = ref<Room[]>([])
const loading = ref(true)
const errorMessage = ref('')
const createOpen = ref(false)

async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    rooms.value = await listRooms()
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '加载机房列表失败，请检查网络后重试'
  } finally {
    loading.value = false
  }
}

/** 局部刷新单个机房（编辑/删除后）：原地更新，不触发骨架屏、不重置滚动位置 */
async function refreshRoom(id: number) {
  try {
    const list = await listRooms()
    const fresh = list.find((r) => r.id === id)
    const i = rooms.value.findIndex((r) => r.id === id)
    if (fresh) {
      if (i >= 0) rooms.value[i] = fresh
      else rooms.value.push(fresh)
    } else if (i >= 0) {
      rooms.value.splice(i, 1) // 机房已删除
    }
  } catch {
    /* 局部刷新静默失败，不打断用户操作 */
  }
}

/** 静默全量刷新（新建机房后）：不闪骨架屏，保持滚动 */
async function silentLoad() {
  try {
    rooms.value = await listRooms()
  } catch {
    /* 静默 */
  }
}

onMounted(load)
</script>

<template>
  <PageHeader title="机房管理" desc="配置比赛座位所用的机房与座位号">
    <template #actions>
      <Button @click="createOpen = true">
        <Plus class="size-4" />
        添加机房
      </Button>
    </template>
  </PageHeader>

  <!-- 加载态 -->
  <SkeletonList v-if="loading" :count="3" />

  <!-- 错误态 -->
  <ErrorState
    v-else-if="errorMessage"
    :message="errorMessage"
    @retry="load"
  />

  <!-- 空态 -->
  <EmptyState
    v-else-if="rooms.length === 0"
    :icon="Monitor"
    title="暂无机房"
    description="添加机房后可在比赛中分配座位。点击「添加机房」开始。"
  >
    <template #action>
      <Button @click="createOpen = true">
        <Plus class="size-4" />
        添加机房
      </Button>
    </template>
  </EmptyState>

  <!-- 机房卡片列表（grid 布局，每行 1-3 列） -->
  <div v-else class="grid grid-cols-1 gap-2 md:grid-cols-2 xl:grid-cols-3">
    <RoomCard
      v-for="room in rooms"
      :key="room.id"
      :room="room"
      @changed="refreshRoom(room.id)"
    />
  </div>

  <RoomDialog :open="createOpen" :room="null" @update:open="createOpen = $event" @saved="silentLoad" />
</template>
