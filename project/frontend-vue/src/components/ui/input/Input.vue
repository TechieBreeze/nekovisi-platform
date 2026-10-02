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
        'flex h-9 w-full rounded-md border border-input bg-transparent px-3 py-1 text-sm transition-colors',
        'placeholder:text-muted-foreground',
        'hover:border-primary/35',
        'focus-visible:border-primary/60 focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring',
        'disabled:cursor-not-allowed disabled:opacity-50',
        $attrs.class,
      )
    "
    @input="onInput"
  />
</template>
