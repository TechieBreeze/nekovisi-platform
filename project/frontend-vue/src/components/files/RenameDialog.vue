<script setup lang="ts">
// 重命名对话框（文件/文件夹共用）
import { ref, watch } from 'vue'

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

const props = withDefaults(
  defineProps<{
    open: boolean
    currentName?: string
    loading?: boolean
  }>(),
  { currentName: '', loading: false },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  confirm: [newName: string]
}>()

const name = ref('')

watch(
  () => props.open,
  (open) => {
    if (open) name.value = props.currentName
  },
)

function handleConfirm() {
  const trimmed = name.value.trim()
  if (!trimmed || trimmed === props.currentName || props.loading) return
  emit('confirm', trimmed)
  emit('update:open', false)
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-md">
      <DialogHeader>
        <DialogTitle>重命名</DialogTitle>
        <DialogDescription>输入新的文件或文件夹名称。</DialogDescription>
      </DialogHeader>
      <div class="py-2">
        <Input
          v-model="name"
          placeholder="请输入新名称"
          aria-label="新名称"
          @keydown.enter.prevent="handleConfirm"
        />
      </div>
      <DialogFooter>
        <Button variant="outline" :disabled="loading" @click="emit('update:open', false)">取消</Button>
        <Button
          :disabled="!name.trim() || name.trim() === currentName || loading"
          @click="handleConfirm"
        >
          确认
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
