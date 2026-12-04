<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { CheckSquare, Download, Monitor, Plus, Upload, X } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { downloadRoomsJson, exportRoomsConfig, listRooms } from '@/api/rooms'
import { Button } from '@/components/ui/button'
import EmptyState from '@/components/common/EmptyState.vue'
import ErrorState from '@/components/common/ErrorState.vue'
import PageHeader from '@/components/layout/PageHeader.vue'
import SkeletonList from '@/components/common/SkeletonList.vue'
import type { Room } from '@/types/rooms'

import RoomCard from '@/components/rooms/RoomCard.vue'
import RoomDialog from '@/components/rooms/RoomDialog.vue'
import RoomImportDialog from '@/components/rooms/RoomImportDialog.vue'

const rooms = ref<Room[]>([])
const loading = ref(true)
const errorMessage = ref('')
const createOpen = ref(false)
const importOpen = ref(false)
const exporting = ref(false)

// 多选批量导出模式
const selectMode = ref(false)
const selectedIds = ref<Set<number>>(new Set())

const existingRoomNames = computed(() => rooms.value.map((r) => r.name))
const selectedCount = computed(() => selectedIds.value.size)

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
      rooms.value.splice(i, 1)
      selectedIds.value.delete(id)
    }
  } catch {
    /* 局部刷新静默失败，不打断用户操作 */
  }
}

/** 静默全量刷新（新建/导入机房后）：不闪骨架屏，保持滚动 */
async function silentLoad() {
  try {
    rooms.value = await listRooms()
  } catch {
    /* 静默 */
  }
}

function toggleSelectMode() {
  selectMode.value = !selectMode.value
  if (!selectMode.value) selectedIds.value = new Set()
}

function toggleRoomSelect(id: number, checked: boolean) {
  const next = new Set(selectedIds.value)
  if (checked) next.add(id)
  else next.delete(id)
  selectedIds.value = next
}

function selectAllRooms() {
  selectedIds.value = new Set(rooms.value.map((r) => r.id))
}

async function handleExport(onlySelected: boolean) {
  if (rooms.value.length === 0) return
  const ids = onlySelected ? [...selectedIds.value] : undefined
  if (onlySelected && (!ids || ids.length === 0)) {
    toast.error('请先勾选要导出的机房')
    return
  }
  exporting.value = true
  try {
    const pkg = await exportRoomsConfig(ids)
    const count = pkg.rooms.length
    const filename = count === 1
      ? `${pkg.rooms[0].name}_机房配置.json`
      : `机房配置_${count}个.json`
    downloadRoomsJson(pkg, filename)
    toast.success(`已导出 ${count} 个机房配置`)
    if (onlySelected) {
      selectMode.value = false
      selectedIds.value = new Set()
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '导出失败')
  } finally {
    exporting.value = false
  }
}

onMounted(load)
</script>

<template>
  <PageHeader title="机房管理" desc="配置比赛座位所用的机房与座位号，支持单个或多个机房配置导入导出">
    <template #actions>
      <div class="flex flex-wrap items-center gap-2">
        <Button variant="outline" @click="importOpen = true">
          <Upload class="size-4" />
          导入配置
        </Button>
        <Button
          v-if="rooms.length > 0 && !selectMode"
          variant="outline"
          :disabled="exporting"
          @click="handleExport(false)"
        >
          <Download class="size-4" />
          导出全部
        </Button>
        <Button
          v-if="rooms.length > 1"
          :variant="selectMode ? 'secondary' : 'outline'"
          @click="toggleSelectMode"
        >
          <CheckSquare class="size-4" />
          {{ selectMode ? '退出多选' : '多选导出' }}
        </Button>
        <Button @click="createOpen = true">
          <Plus class="size-4" />
          添加机房
        </Button>
      </div>
    </template>
  </PageHeader>

  <!-- 批量导出选择条 -->
  <div
    v-if="selectMode && rooms.length > 0"
    class="mb-3 flex flex-wrap items-center justify-between gap-2 rounded-xl border border-primary/30 bg-primary-soft px-4 py-2 text-sm"
  >
    <span class="text-xs text-foreground">
      已选择 <strong>{{ selectedCount }}</strong> / {{ rooms.length }} 个机房（单机房也可直接点卡片右下角下载图标导出）
    </span>
    <div class="flex items-center gap-2">
      <Button variant="ghost" size="sm" class="h-7 text-xs" @click="selectAllRooms">全选</Button>
      <Button
        size="sm"
        class="h-7 text-xs"
        :disabled="selectedCount === 0 || exporting"
        @click="handleExport(true)"
      >
        <Download class="size-3.5" />
        导出所选（{{ selectedCount }}）
      </Button>
      <Button variant="ghost" size="sm" class="h-7 px-2 text-xs" @click="toggleSelectMode">
        <X class="size-3.5" />
      </Button>
    </div>
  </div>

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
    description="添加机房或导入已有 JSON 机房配置后，即可在比赛中分配座位。"
  >
    <template #action>
      <div class="flex items-center gap-2">
        <Button variant="outline" @click="importOpen = true">
          <Upload class="size-4" />
          导入配置
        </Button>
        <Button @click="createOpen = true">
          <Plus class="size-4" />
          添加机房
        </Button>
      </div>
    </template>
  </EmptyState>

  <!-- 机房卡片列表（grid 布局，每行 1-3 列） -->
  <div v-else class="grid grid-cols-1 gap-4 md:grid-cols-2 xl:grid-cols-3">
    <RoomCard
      v-for="room in rooms"
      :key="room.id"
      :room="room"
      :selectable="selectMode"
      :selected="selectedIds.has(room.id)"
      @changed="refreshRoom(room.id)"
      @toggle-select="toggleRoomSelect(room.id, $event)"
    />
  </div>

  <RoomDialog :open="createOpen" :room="null" @update:open="createOpen = $event" @saved="silentLoad" />
  <RoomImportDialog
    :open="importOpen"
    :existing-names="existingRoomNames"
    @update:open="importOpen = $event"
    @imported="silentLoad"
  />
</template>
