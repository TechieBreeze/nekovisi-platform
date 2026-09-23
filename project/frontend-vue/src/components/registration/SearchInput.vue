<script setup lang="ts">
// 防抖搜索框（04 组件体系 §3.2）：图标 + 清空按钮，300ms 防抖
import { onBeforeUnmount, ref, watch } from 'vue'

import { Search, X } from 'lucide-vue-next'

import { Input } from '@/components/ui/input'

const props = withDefaults(
  defineProps<{
    modelValue: string
    placeholder?: string
    delay?: number
    className?: string
  }>(),
  { placeholder: '搜索...', delay: 300 },
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

const local = ref(props.modelValue)
let timer: ReturnType<typeof setTimeout> | null = null

watch(
  () => props.modelValue,
  (v) => {
    if (v !== local.value) local.value = v
  },
)

watch(local, (v) => {
  if (timer) clearTimeout(timer)
  timer = setTimeout(() => emit('update:modelValue', v), props.delay)
})

onBeforeUnmount(() => {
  if (timer) clearTimeout(timer)
})

function clear() {
  local.value = ''
}
</script>

<template>
  <div class="relative" :class="className">
    <Search class="pointer-events-none absolute left-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
    <Input
      v-model="local"
      :placeholder="placeholder"
      class="h-9 pl-9 pr-8"
      aria-label="搜索"
    />
    <button
      v-if="local"
      type="button"
      aria-label="清空搜索"
      class="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-sm p-0.5 text-muted-foreground transition-colors hover:text-foreground"
      @click="clear"
    >
      <X class="size-3.5" />
    </button>
  </div>
</template>
