<script setup lang="ts">
import { ref } from 'vue'

import { ChevronDown, ChevronRight, Pencil, Plus, Trash2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { deleteRoom } from '@/api/rooms'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader } from '@/components/ui/card'
import { ConfirmDialog } from '@/components/common'
import type { Room } from '@/types/rooms'

import RoomDialog from './RoomDialog.vue'
import SeatEditor from './SeatEditor.vue'
import SeatLayoutEditor from './SeatLayoutEditor.vue'

const props = defineProps<{
  room: Room
}>()

const emit = defineEmits<{
  changed: []
}>()

const seatsOpen = ref(false)
const editOpen = ref(false)
const seatEditorOpen = ref(false)
const editorOpen = ref(false)
const deleteOpen = ref(false)
const deleting = ref(false)

async function handleDelete() {
  deleting.value = true
  try {
    await deleteRoom(props.room.id)
    toast.success(`机房「${props.room.name}」已删除`)
    emit('changed')
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '删除失败，请重试')
  } finally {
    deleting.value = false
    deleteOpen.value = false
  }
}
</script>

<template>
  <Card class="transition-shadow duration-150 hover:shadow-md">
    <CardHeader class="flex flex-row items-center justify-between space-y-0 pb-2">
      <div class="flex min-w-0 items-center gap-3">
        <h3 class="truncate text-[15px] font-semibold text-foreground">{{ room.name }}</h3>
        <Badge variant="secondary">{{ room.seat_count }} 个座位</Badge>
      </div>
      <div class="flex shrink-0 items-center gap-0.5">
        <Button
          variant="ghost"
          size="icon"
          class="size-8"
          aria-label="添加座位"
          @click="seatEditorOpen = true"
        >
          <Plus class="size-4" />
        </Button>
        <Button
          variant="ghost"
          size="icon"
          class="size-8"
          aria-label="编辑机房"
          @click="editOpen = true"
        >
          <Pencil class="size-4" />
        </Button>
        <Button
          variant="ghost"
          size="icon"
          class="size-8 text-destructive hover:text-destructive"
          aria-label="删除机房"
          @click="deleteOpen = true"
        >
          <Trash2 class="size-4" />
        </Button>
      </div>
    </CardHeader>

    <CardContent class="px-5 pb-5 pt-0">
      <div v-if="room.seats.length > 0" class="space-y-2">
        <Button
          variant="outline"
          size="sm"
          class="w-full"
          @click="editorOpen = true"
        >
          <ChevronRight class="size-3.5" />
          打开布局编辑器（{{ room.seats.length }} 个座位）
        </Button>
        <div class="rounded-md bg-muted p-2 text-[11px] text-muted-foreground">
          <span class="font-mono">{{ room.seats.slice(0, 8).map((s) => s.label).join(', ') }}{{ room.seats.length > 8 ? ` 等 ${room.seats.length} 个` : '' }}</span>
        </div>
      </div>
      <p v-else class="text-[13px] text-muted-foreground">暂无座位，点击 + 添加</p>
    </CardContent>
  </Card>

  <RoomDialog :open="editOpen" :room="room" @update:open="editOpen = $event" @saved="emit('changed')" />
  <SeatEditor
    :open="seatEditorOpen"
    :room="room"
    @update:open="seatEditorOpen = $event"
    @saved="emit('changed')"
  />
  <SeatLayoutEditor
    :open="editorOpen"
    :room-id="room.id"
    :initial-seats="room.seats"
    @update:open="editorOpen = $event"
    @changed="emit('changed')"
  />

  <ConfirmDialog
    :open="deleteOpen"
    :title="`删除机房「${room.name}」`"
    description="确认删除该机房及其所有座位？"
    :warning="'删除后无法恢复。已关联比赛的座位分配不受影响。'"
    danger-level="danger"
    confirm-text="确认删除"
    :loading="deleting"
    @update:open="deleteOpen = $event"
    @confirm="handleDelete"
  />
</template>
