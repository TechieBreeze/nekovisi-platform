<script setup lang="ts">
// 新建文件夹对话框（05 §9：左栏/右栏共用的新建入口）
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
    /** 创建位置（'' = 根目录） */
    parentPath?: string
    loading?: boolean
  }>(),
  { parentPath: '', loading: false },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  confirm: [name: string]
}>()

const name = ref('')

watch(
  () => props.open,
  (open) => {
    if (open) name.value = ''
  },
)

function handleConfirm() {
  if (!name.value.trim() || props.loading) return
  emit('confirm', name.value.trim())
  emit('update:open', false)
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-md">
      <DialogHeader>
        <DialogTitle>新建文件夹</DialogTitle>
        <DialogDescription>在当前目录下创建新的文件夹以归类资料。</DialogDescription>
      </DialogHeader>
      <div class="space-y-3 py-2">
        <p v-if="parentPath" class="text-xs text-muted-foreground">位置：{{ parentPath }}/</p>
        <Input
          v-model="name"
          placeholder="请输入文件夹名称"
          aria-label="文件夹名称"
          @keydown.enter.prevent="handleConfirm"
        />
      </div>
      <DialogFooter>
        <Button variant="outline" :disabled="loading" @click="emit('update:open', false)">取消</Button>
        <Button :disabled="!name.trim() || loading" @click="handleConfirm">确认</Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
