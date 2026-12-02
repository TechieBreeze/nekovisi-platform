<script setup lang="ts">
// 新建报名表 Dialog（05 §3.1：名称 + FieldEditor）
// 内置模板已下架（2026-10-03）：移除 TemplateSelector，仅保留名称输入 + 字段编辑器
import { ref } from 'vue'

import { toast } from 'vue-sonner'

import { createForm } from '@/api/registration'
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
import FieldEditor from '@/components/templates/FieldEditor.vue'
import type { FieldDef } from '@/types/templates'

const props = defineProps<{
  open: boolean
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  created: []
}>()

const name = ref('')
const fields = ref<FieldDef[]>([])
const creating = ref(false)

function reset() {
  name.value = ''
  fields.value = []
}

function handleOpenChange(open: boolean) {
  if (!open) reset()
  emit('update:open', open)
}

async function handleSubmit() {
  if (!name.value.trim()) {
    toast.error('请输入报名表名称')
    return
  }
  if (fields.value.length === 0) {
    toast.error('请至少添加一个字段')
    return
  }
  if (fields.value.some((f) => !f.label.trim())) {
    toast.error('所有字段名称不能为空')
    return
  }
  creating.value = true
  try {
    await createForm({ name: name.value.trim(), fields: fields.value })
    toast.success('报名表已创建')
    emit('created')
    handleOpenChange(false)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '创建失败，请重试')
  } finally {
    creating.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent class="max-w-2xl">
      <DialogHeader>
        <DialogTitle>新建报名表</DialogTitle>
        <DialogDescription>填写报名表名称并选择字段模板。</DialogDescription>
      </DialogHeader>

      <div class="max-h-[65vh] space-y-4 overflow-y-auto pr-1">
        <div class="space-y-1.5">
          <Label for="form-name">报名表名称</Label>
          <Input id="form-name" v-model="name" placeholder="例如：2024 校赛报名" />
        </div>
        <div class="space-y-1.5">
          <Label>字段定义</Label>
          <FieldEditor v-model="fields" />
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="creating" @click="handleOpenChange(false)">取消</Button>
        <Button :disabled="creating" @click="handleSubmit">
          {{ creating ? '创建中...' : '创建' }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

