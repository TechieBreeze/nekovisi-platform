<script setup lang="ts">
// 从模板加载字段（移植自 React TemplateSelector）
import { onMounted, ref } from 'vue'

import { listTemplates } from '@/api/templates'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import type { FieldDef, FieldTemplate } from '@/types/templates'

const emit = defineEmits<{
  select: [fields: FieldDef[]]
}>()

const templates = ref<FieldTemplate[]>([])
const value = ref('')

onMounted(async () => {
  try {
    templates.value = await listTemplates()
  } catch {
    templates.value = []
  }
})

function handleChange(v: string) {
  const id = Number(v)
  const tpl = templates.value.find((t) => t.id === id)
  if (tpl) emit('select', tpl.fields.map((f) => ({ ...f })))
  value.value = ''
}
</script>

<template>
  <div class="space-y-1.5">
    <Label>从模板加载</Label>
    <Select
      :model-value="value"
      placeholder="选择模板..."
      :options="templates.map((t) => ({ value: String(t.id), label: `${t.name}${t.is_builtin ? ' (内置)' : ''}` }))"
      @update:model-value="handleChange"
    />
  </div>
</template>
