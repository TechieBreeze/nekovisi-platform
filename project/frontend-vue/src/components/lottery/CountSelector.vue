<script setup lang="ts">
// 抽取人数选择器：与主站分段控制保持完全一致的克制几何与语义令牌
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
const customMode = ref(!presets.includes(props.value))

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
    <span class="text-xs font-medium text-muted-foreground">抽取人数</span>
    <div class="flex items-center gap-1 rounded-md border border-border bg-muted p-1">
      <button
        v-for="n in presets"
        :key="n"
        type="button"
        role="radio"
        :aria-checked="!customMode && value === n"
        :disabled="n > max"
        :class="
          cn(
            'min-w-8 rounded-sm px-2.5 py-1 text-sm font-medium tabular-nums transition-colors',
            !customMode && value === n
              ? 'bg-card text-foreground shadow-sm'
              : 'text-muted-foreground hover:text-foreground',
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
        class="h-7 w-16 bg-card text-center text-sm"
        aria-label="自定义抽取人数"
        @update:model-value="onCustomInput"
      />
      <button
        v-else
        type="button"
        class="rounded-sm px-2.5 py-1 text-xs font-medium text-muted-foreground transition-colors hover:text-foreground"
        @click="customMode = true"
      >
        自定义
      </button>
    </div>
  </div>
</template>
