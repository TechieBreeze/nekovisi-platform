<script setup lang="ts">
import { cn } from '@/lib/utils'

withDefaults(
  defineProps<{
    type?: string
    modelValue?: string
    placeholder?: string
    disabled?: boolean
    autocomplete?: string
  }>(),
  { type: 'text' },
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

function onInput(event: Event) {
  emit('update:modelValue', (event.target as HTMLInputElement).value)
}
</script>

<template>
  <input
    :type="type"
    :value="modelValue"
    :placeholder="placeholder"
    :disabled="disabled"
    :autocomplete="autocomplete"
    :class="
      cn(
        'flex h-9 w-full rounded-md border border-input bg-card px-3 py-1 text-sm shadow-xs transition-[color,box-shadow,border-color]',
        'placeholder:text-muted-foreground',
        'hover:border-border-strong',
        // 焦点环用 outline：自动填充态（style.css）占用 box-shadow，两者互不覆盖
        'focus-visible:border-primary focus-visible:outline-2 focus-visible:outline-offset-0 focus-visible:outline-ring',
        'disabled:cursor-not-allowed disabled:opacity-50',
        $attrs.class,
      )
    "
    @input="onInput"
  />
</template>
