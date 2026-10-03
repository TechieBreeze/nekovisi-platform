<script setup lang="ts">
// 编辑字段 Dialog（05 §3.2：增删改报名表列定义，修改后已有数据不丢失）
import { ref, watch } from 'vue'

import { toast } from 'vue-sonner'

import { updateForm } from '@/api/registration'
import { toastErrorUnlessFrozen } from '@/lib/frozenError'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import FieldEditor from '@/components/templates/FieldEditor.vue'
import type { FieldDef } from '@/types/templates'

const props = defineProps<{
  open: boolean
  formId: number
  formName: string
  fields: FieldDef[]
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  saved: []
}>()

const fields = ref<FieldDef[]>([])
const saving = ref(false)

watch(
  () => props.open,
  (open) => {
    if (open) fields.value = props.fields.map((f) => ({ ...f }))
  },
  { immediate: true },
)

function handleOpenChange(open: boolean) {
  if (!open) fields.value = props.fields.map((f) => ({ ...f }))
  emit('update:open', open)
}

async function handleSave() {
  if (fields.value.length === 0) {
    toast.error('至少需要一个字段')
    return
  }
  if (fields.value.some((f) => !f.label.trim())) {
    toast.error('字段名称不能为空')
    return
  }
  saving.value = true
  try {
    await updateForm(props.formId, { fields: fields.value })
    toast.success('字段已更新')
    emit('saved')
    handleOpenChange(false)
  } catch (err) {
    toastErrorUnlessFrozen(err, '更新失败，请重试')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent class="max-w-2xl">
      <DialogHeader>
        <DialogTitle>编辑字段 — {{ formName }}</DialogTitle>
        <DialogDescription>增删改报名表的列定义。修改后已有数据不会丢失。</DialogDescription>
      </DialogHeader>

      <div class="max-h-[60vh] overflow-y-auto pr-1">
        <FieldEditor v-model="fields" />
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="saving" @click="handleOpenChange(false)">取消</Button>
        <Button :disabled="saving" @click="handleSave">
          {{ saving ? '保存中...' : '保存' }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
