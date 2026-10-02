<script setup lang="ts">
import { computed } from 'vue'

import { GripVertical, Plus, Trash2 } from 'lucide-vue-next'
import draggable from 'vuedraggable'

import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { Select } from '@/components/ui/select'
import type { FieldDef, FieldType } from '@/types/templates'

const FIELD_TYPES: Array<{ value: FieldType; label: string }> = [
  { value: 'text', label: '文本' },
  { value: 'textarea', label: '多行文本' },
  { value: 'number', label: '数字' },
  { value: 'select', label: '单选' },
  { value: 'multiselect', label: '多选' },
  { value: 'date', label: '日期' },
]

const props = defineProps<{
  modelValue: FieldDef[]
}>()

const emit = defineEmits<{
  'update:modelValue': [value: FieldDef[]]
}>()

const fields = computed<FieldDef[]>({
  get: () => props.modelValue,
  set: (v) => emit('update:modelValue', v),
})

function addField() {
  emit('update:modelValue', [
    ...props.modelValue,
    { key: `field_${Date.now()}`, label: '', type: 'text', required: false },
  ])
}

function removeField(index: number) {
  emit('update:modelValue', props.modelValue.filter((_, i) => i !== index))
}

function updateField(index: number, updates: Partial<FieldDef>) {
  emit(
    'update:modelValue',
    props.modelValue.map((f, i) => (i !== index ? f : { ...f, ...updates })),
  )
}
</script>

<template>
  <div class="space-y-2">
    <draggable
      v-model="fields"
      item-key="key"
      handle=".drag-handle"
      :animation="150"
      class="space-y-2"
    >
      <template #item="{ element, index }">
        <div class="flex items-center gap-2 rounded-md border border-border/60 bg-card px-2 py-1.5">
          <GripVertical class="drag-handle size-4 shrink-0 cursor-grab text-muted-foreground" />
          <Input
            :model-value="element.label"
            placeholder="字段名"
            class="h-8 min-w-0 flex-1"
            @update:model-value="updateField(index, { label: $event })"
          />
          <Select
            :model-value="element.type"
            class="h-8 shrink-0"
            :triggerClass="'h-8 w-24'"
            :options="FIELD_TYPES"
            @update:model-value="updateField(index, { type: $event as FieldType })"
          />
          <label
            class="flex shrink-0 cursor-pointer items-center gap-1.5 text-xs text-muted-foreground"
            :title="element.required ? '必填' : '非必填'"
          >
            <Checkbox
              :model-value="element.required"
              @update:model-value="updateField(index, { required: !!$event })"
            />
            <span aria-hidden="true" class="text-base leading-none">{{ element.required ? '✓' : '○' }}</span>
          </label>
          <Button
            variant="ghost"
            size="icon"
            class="size-8 shrink-0"
            aria-label="删除字段"
            @click="removeField(index)"
          >
            <Trash2 class="size-4 text-destructive" />
          </Button>
        </div>
      </template>
    </draggable>

    <Button variant="outline" size="sm" class="w-full" @click="addField">
      <Plus class="size-4" />
      添加字段
    </Button>
  </div>
</template>
