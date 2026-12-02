<script setup lang="ts">
import { ref, watch } from 'vue'

import { toast } from 'vue-sonner'

import { createRoom, updateRoom } from '@/api/rooms'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import type { Room } from '@/types/rooms'

const props = defineProps<{
  open: boolean
  /** 编辑模式传入；新建为 null */
  room?: Room | null
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  saved: []
}>()

const name = ref('')
const saving = ref(false)

watch(
  () => props.open,
  (open) => {
    if (open) name.value = props.room?.name ?? ''
  },
)

async function handleSubmit() {
  const trimmed = name.value.trim()
  if (!trimmed) return
  saving.value = true
  try {
    if (props.room) {
      await updateRoom(props.room.id, { name: trimmed })
      toast.success('机房已更新')
    } else {
      await createRoom({ name: trimmed })
      toast.success('机房已创建')
    }
    emit('saved')
    emit('update:open', false)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '操作失败，请重试')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-md">
      <DialogHeader>
        <DialogTitle>{{ room ? '编辑机房' : '添加机房' }}</DialogTitle>
        <DialogDescription>设置机房名称，创建后可在布局编辑器中排布座位。</DialogDescription>
      </DialogHeader>
      <form
        class="space-y-4"
        @submit.prevent="handleSubmit"
      >
        <div class="space-y-2">
          <Label for="room-name">机房名称</Label>
          <Input
            id="room-name"
            v-model="name"
            placeholder="例如：机房A"
            maxlength="100"
            autofocus
          />
        </div>
        <DialogFooter>
          <Button
            type="button"
            variant="outline"
            :disabled="saving"
            @click="emit('update:open', false)"
          >
            取消
          </Button>
          <Button type="submit" :disabled="!name.trim() || saving">
            {{ room ? '保存' : '创建' }}
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>
</template>
