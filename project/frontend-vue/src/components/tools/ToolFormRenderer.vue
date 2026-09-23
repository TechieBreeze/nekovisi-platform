<script setup lang="ts">
// 工具表单渲染器（05 §2）：按 manifest.inputs 声明式渲染
// text/number/select/checkbox/textarea/file；必填与 min/max 校验内联（提交时触发）。
import { computed, ref, watch } from 'vue'
import { Loader2, Upload } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import { cn } from '@/lib/utils'
import type { ManifestInput, ToolFormValues } from '@/types/tool'

const props = withDefaults(
  defineProps<{
    inputs: ManifestInput[]
    modelValue: ToolFormValues
    /** 提交中（按钮 loading + 禁用） */
    submitting?: boolean
    submitText?: string
  }>(),
  { submitting: false, submitText: '运行工具' },
)

const emit = defineEmits<{
  'update:modelValue': [value: ToolFormValues]
  submit: []
}>()

// ─── 校验 ──────────────────────────────────────────────────────
const errors = ref<Record<string, string>>({})

function validate(): boolean {
  const next: Record<string, string> = {}
  for (const input of props.inputs) {
    const value = props.modelValue[input.name]
    if (input.type === 'file') {
      if (input.required && value == null) next[input.name] = '请选择文件'
      continue
    }
    if (input.type === 'checkbox') continue
    const raw = String(value ?? '')
    if (input.required && raw.trim() === '') {
      next[input.name] = '此字段必填'
      continue
    }
    if (input.type === 'number' && raw !== '') {
      const num = Number(value)
      if (input.min !== undefined && num < input.min) next[input.name] = `最小值为 ${input.min}`
      else if (input.max !== undefined && num > input.max) next[input.name] = `最大值为 ${input.max}`
    }
  }
  errors.value = next
  return Object.keys(next).length === 0
}

function setField(name: string, value: unknown) {
  emit('update:modelValue', { ...props.modelValue, [name]: value })
  if (errors.value[name]) {
    const next = { ...errors.value }
    delete next[name]
    errors.value = next
  }
}

function handleSubmit() {
  if (props.submitting) return
  if (validate()) emit('submit')
}

// ─── 文件字段 ──────────────────────────────────────────────────
const draggingField = ref<string | null>(null)

function onFileInput(input: ManifestInput, e: Event) {
  const el = e.target as HTMLInputElement
  if (el.files && el.files.length > 0) setField(input.name, el.files[0])
}

function onFileDrop(input: ManifestInput, e: DragEvent) {
  draggingField.value = null
  const files = e.dataTransfer?.files
  if (files && files.length > 0) setField(input.name, files[0])
}

const fileValueName = (input: ManifestInput) => {
  const v = props.modelValue[input.name]
  return v instanceof File ? v.name : v ? String(v) : ''
}

// select 选项容错（{label,value} 或 {value,label}）
function optionLabel(opt: { label?: string; value?: string }): string {
  return opt.label ?? opt.value ?? ''
}
</script>

<template>
  <form class="space-y-4" @submit.prevent="handleSubmit">
    <div v-for="input in inputs" :key="input.name" class="space-y-1.5">
      <!-- checkbox：行内布局 -->
      <div v-if="input.type === 'checkbox'" class="flex items-center gap-2 pt-1">
        <Checkbox
          :id="input.name"
          :checked="!!modelValue[input.name]"
          @update:model-value="(v: boolean | 'indeterminate') => setField(input.name, v === true)"
        />
        <Label :for="input.name" class="font-normal">
          {{ input.label }}
          <span v-if="input.required" class="ml-0.5 text-destructive">*</span>
        </Label>
      </div>

      <template v-else>
        <Label :for="input.name">
          {{ input.label }}
          <span v-if="input.required" class="ml-0.5 text-destructive">*</span>
        </Label>
        <p v-if="input.description" class="text-xs text-muted-foreground">{{ input.description }}</p>

        <!-- text / number -->
        <Input
          v-if="input.type === 'text' || input.type === 'number'"
          :id="input.name"
          :type="input.type"
          :min="input.min"
          :max="input.max"
          :placeholder="input.placeholder"
          :model-value="String(modelValue[input.name] ?? '')"
          :class="cn(errors[input.name] && 'border-destructive')"
          @update:model-value="(v: string) => setField(input.name, input.type === 'number' ? (v === '' ? '' : Number(v)) : v)"
        />

        <!-- select -->
        <Select
          v-else-if="input.type === 'select'"
          :model-value="(modelValue[input.name] as string) ?? ''"
          placeholder="请选择..."
          :options="(input.options ?? []).map((o) => ({ value: o.value ?? '', label: optionLabel(o) }))"
          @update:model-value="(v: string) => setField(input.name, v)"
        />

        <!-- textarea -->
        <Textarea
          v-else-if="input.type === 'textarea'"
          :id="input.name"
          :rows="input.rows ?? 4"
          :placeholder="input.placeholder"
          :model-value="String(modelValue[input.name] ?? '')"
          :class="cn(errors[input.name] && 'border-destructive')"
          @update:model-value="(v: string) => setField(input.name, v)"
        />

        <!-- file -->
        <div
          v-else-if="input.type === 'file'"
          class="flex cursor-pointer flex-col items-center justify-center rounded-md border-2 border-dashed p-5 text-center transition-colors"
          :class="
            cn(
              draggingField === input.name && 'border-primary bg-primary-muted/40',
              errors[input.name] ? 'border-destructive' : 'border-input hover:border-primary/50',
            )
          "
          @dragenter.prevent="draggingField = input.name"
          @dragover.prevent
          @dragleave.prevent="draggingField = null"
          @drop.prevent="onFileDrop(input, $event)"
        >
          <input
            :id="input.name"
            type="file"
            :accept="input.accept"
            class="hidden"
            @change="onFileInput(input, $event)"
          />
          <label :for="input.name" class="flex w-full cursor-pointer flex-col items-center gap-1.5">
            <Upload class="size-5 text-muted-foreground" />
            <span class="text-sm text-muted-foreground">
              {{ fileValueName(input) || (draggingField === input.name ? '释放文件到此处' : '拖拽文件到此处，或点击选择') }}
            </span>
            <span v-if="input.accept" class="text-xs text-muted-foreground/70">支持格式：{{ input.accept }}</span>
          </label>
        </div>
      </template>

      <p v-if="errors[input.name]" class="text-xs text-destructive">{{ errors[input.name] }}</p>
    </div>

    <!-- 主操作：固定在表单右下 -->
    <div class="flex justify-end pt-2">
      <Button type="submit" :disabled="submitting">
        <Loader2 v-if="submitting" class="size-4 animate-spin" />
        {{ submitting ? '执行中...' : submitText }}
      </Button>
    </div>
  </form>
</template>
