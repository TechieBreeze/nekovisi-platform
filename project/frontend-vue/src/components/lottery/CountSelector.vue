<script setup lang="ts">
// 抽取人数选择器（05 §12 底部控制）：预设 1/2/3/5 + 自定义
import { ref, watch } from 'vue'

import { Input } from '@/components/ui/input'
import { cn } from '@/lib/utils'

const props = defineProps<{
  value: number
  max: number
}>()

const emit = defineEmits<{
  'update:value': [count: number]
}>()

const presets = [1, 2, 3, 5]
const customMode = ref(false)

watch(
  () => props.max,
  () => {
    if (props.value > props.max) emit('update:value', Math.max(1, props.max))
  },
)

function pick(n: number) {
  customMode.value = false
  emit('update:value', n)
}

function onCustomInput(v: string) {
  const num = Number(v)
  const clamped = Math.min(Math.max(Number.isNaN(num) ? 1 : num, 1), Math.max(props.max, 1))
  emit('update:value', clamped)
}
</script>

<template>
  <div class="flex items-center gap-3" role="radiogroup" aria-label="抽取人数">
    <span class="text-sm text-muted-foreground">抽取人数</span>
    <div class="flex gap-2">
      <button
        v-for="n in presets"
        :key="n"
        type="button"
        role="radio"
        :aria-checked="!customMode && value === n"
        :disabled="n > max"
        :class="
          cn(
            'rounded-md px-3 py-1.5 text-sm font-medium transition-colors',
            !customMode && value === n
              ? 'bg-primary text-primary-foreground'
              : 'bg-muted text-muted-foreground hover:bg-accent',
            n > max && 'cursor-not-allowed opacity-40',
          )
        "
        @click="pick(n)"
      >
        {{ n }}
      </button>
      <Input
        v-if="customMode"
        :model-value="String(value)"
        type="number"
        min="1"
        :max="Math.max(max, 1)"
        class="h-8 w-16 text-sm"
        aria-label="自定义抽取人数"
        @update:model-value="onCustomInput"
      />
      <button
        v-else
        type="button"
        class="rounded-md bg-muted px-3 py-1.5 text-sm font-medium text-muted-foreground transition-colors hover:bg-accent"
        @click="customMode = true"
      >
        自定义
      </button>
    </div>
  </div>
</template>
