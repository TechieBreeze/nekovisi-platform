<script setup lang="ts">
// 单元格内联编辑（04 §3.4 / 05 §3.2）：点击进入、blur/Enter 保存、Esc 取消
// 按字段类型渲染：text/textarea/number/select/multiselect/date
import { nextTick, ref } from 'vue'

import { Checkbox } from '@/components/ui/checkbox'
import { Input } from '@/components/ui/input'
import { Select } from '@/components/ui/select'
import { Textarea } from '@/components/ui/textarea'
import type { FieldDef } from '@/types/templates'

const props = defineProps<{
  modelValue: unknown
  field: FieldDef
  /** 报名表被归档比赛冻结时为 true：只读展示，不允许进入编辑态 */
  readonly?: boolean
}>()

const emit = defineEmits<{
  save: [value: unknown]
}>()

const saved = ref<unknown>(props.modelValue)
const editing = ref(false)
const draft = ref<unknown>(props.modelValue)
const inputEl = ref<HTMLElement | null>(null)

/** 组件 ref 取根 DOM（Input/Textarea/Select 均为单根） */
function setInputRef(el: unknown) {
  inputEl.value = (el as { $el?: HTMLElement } | null)?.$el ?? (el as HTMLElement | null)
}

function startEdit() {
  // 冻结表不允许进入编辑态（后端会 400；这里连输入框都不给）
  if (props.readonly) return
  draft.value = saved.value
  editing.value = true
  void nextTick(() => {
    const el = inputEl.value
    if (!el) return
    el.focus()
    // 文本类输入全选便于直接覆盖；date 不选
    if (el instanceof HTMLInputElement && el.type !== 'date') el.select()
    else if (el instanceof HTMLTextAreaElement) el.select()
  })
}

function same(a: unknown, b: unknown): boolean {
  if (Array.isArray(a) && Array.isArray(b)) {
    return a.length === b.length && a.every((v, i) => v === b[i])
  }
  return String(a ?? '') === String(b ?? '')
}

function commit() {
  if (!editing.value) return
  editing.value = false
  if (!same(draft.value, saved.value)) {
    saved.value = draft.value
    emit('save', draft.value)
  }
}

function cancel() {
  draft.value = saved.value
  editing.value = false
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Enter' && props.field.type !== 'textarea') {
    e.preventDefault()
    commit()
  } else if (e.key === 'Escape') {
    e.preventDefault()
    cancel()
  }
}

function formatDisplay(value: unknown): string {
  if (value === null || value === undefined || value === '') return ''
  if (Array.isArray(value)) return value.join(', ')
  return String(value)
}
</script>

<template>
  <!-- 展示态 -->
  <div
    v-if="!editing"
    :role="readonly ? undefined : 'button'"
    :tabindex="readonly ? undefined : 0"
    class="flex min-h-7 items-center rounded px-1.5 py-1 transition-colors focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring"
    :class="readonly ? 'cursor-not-allowed' : 'cursor-text hover:bg-muted/60'"
    :title="readonly ? '该报名表已被归档比赛冻结' : undefined"
    @click="startEdit"
    @keydown.enter.prevent="startEdit"
  >
    <span v-if="formatDisplay(saved) !== ''" class="truncate">{{ formatDisplay(saved) }}</span>
    <span v-else class="text-muted-foreground/70">—</span>
  </div>

  <!-- 编辑态 -->
  <template v-else>
    <Select
      v-if="field.type === 'select'"
      :ref="setInputRef" data-cell-input="true"
      :model-value="String(draft ?? '')"
      class="h-8"
      :options="[{ value: '', label: '请选择' }, ...(field.options ?? []).map((o) => ({ value: o, label: o }))]"
      @update:model-value="draft = $event"
      @blur="commit"
      @keydown="onKeydown"
    />

    <div
      v-else-if="field.type === 'multiselect'"
      class="flex flex-wrap items-center gap-1.5 rounded-md border border-input bg-background p-1.5"
      @click.stop
    >
      <label
        v-for="opt in field.options ?? []"
        :key="opt"
        class="flex cursor-pointer items-center gap-1.5 rounded-full bg-muted px-2.5 py-1 text-xs text-muted-foreground data-[checked=true]:bg-primary-muted data-[checked=true]:text-foreground"
        :data-checked="Array.isArray(draft) && draft.includes(opt)"
      >
        <Checkbox
          :model-value="Array.isArray(draft) && draft.includes(opt)"
          class="size-3.5"
          @update:model-value="(checked: boolean | 'indeterminate') => {
            const ok = checked === true
            const cur = Array.isArray(draft) ? [...(draft as string[])] : []
            if (ok) cur.push(opt)
            else {
              const idx = cur.indexOf(opt)
              if (idx >= 0) cur.splice(idx, 1)
            }
            draft = cur
          }"
        />
        {{ opt }}
      </label>
      <button
        type="button"
        class="ml-auto rounded px-1.5 py-0.5 text-xs font-medium text-primary hover:bg-primary-muted"
        @click="commit"
      >
        确定
      </button>
    </div>

    <Input
      v-else-if="field.type === 'number'"
      :ref="setInputRef" data-cell-input="true"
      type="number"
      class="h-8"
      :model-value="String(draft ?? '')"
      :min="field.min ?? undefined"
      :max="field.max ?? undefined"
      @update:model-value="draft = $event === '' ? '' : Number($event)"
      @blur="commit"
      @keydown="onKeydown"
    />

    <Input
      v-else-if="field.type === 'date'"
      :ref="setInputRef" data-cell-input="true"
      type="date"
      class="h-8"
      :model-value="String(draft ?? '')"
      @update:model-value="draft = $event"
      @blur="commit"
      @keydown="onKeydown"
    />

    <Textarea
      v-else-if="field.type === 'textarea'"
      :ref="setInputRef" data-cell-input="true"
      class="min-h-16 text-[13px]"
      :model-value="String(draft ?? '')"
      :maxlength="field.maxLength ?? undefined"
      @update:model-value="draft = $event"
      @blur="commit"
      @keydown="onKeydown"
    />

    <Input
      v-else
      :ref="setInputRef" data-cell-input="true"
      type="text"
      class="h-8"
      :model-value="String(draft ?? '')"
      :maxlength="field.maxLength ?? undefined"
      @update:model-value="draft = $event"
      @blur="commit"
      @keydown="onKeydown"
    />
  </template>
</template>
