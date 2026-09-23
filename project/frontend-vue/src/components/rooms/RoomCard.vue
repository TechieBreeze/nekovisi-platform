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

const props = defineProps<{
  room: Room
}>()

const emit = defineEmits<{
  changed: []
}>()

const seatsOpen = ref(false)
const editOpen = ref(false)
const seatEditorOpen = ref(false)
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
      <div v-if="room.seats.length > 0">
        <Button
          variant="ghost"
          size="sm"
          class="gap-1 px-0 text-muted-foreground"
          @click="seatsOpen = !seatsOpen"
        >
          <ChevronDown v-if="seatsOpen" class="size-3.5" />
          <ChevronRight v-else class="size-3.5" />
          {{ seatsOpen ? '收起座位列表' : '展开座位列表' }}
        </Button>
        <div v-if="seatsOpen" class="mt-2 rounded-md bg-muted p-3">
          <p class="break-all font-mono text-[13px] leading-relaxed text-foreground">
            {{ room.seats.map((s) => s.label).join(', ') }}
          </p>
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
