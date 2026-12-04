<script setup lang="ts">
import { computed } from 'vue'
import { Check, ChevronDown } from 'lucide-vue-next'
import {
  SelectContent,
  SelectItem,
  SelectItemIndicator,
  SelectPortal,
  SelectRoot,
  SelectTrigger,
  SelectValue,
  SelectViewport,
} from 'reka-ui'

import { cn } from '@/lib/utils'

interface Option {
  value: string
  label: string
  disabled?: boolean
  /**
   * 所属分组名。同一 group 的选项在下拉里会聚在一起并带分组标题。
   * 不传则不分组（保持原有扁平行为，现有调用方无需改动）。
   */
  group?: string
}

const props = withDefaults(
  defineProps<{
    modelValue?: string
    placeholder?: string
    options?: Option[]
    disabled?: boolean
    /** 触发器类名（覆盖默认宽度等） */
    triggerClass?: string
  }>(),
  { options: () => [] },
)

const emit = defineEmits<{
  'update:modelValue': [value: string]
}>()

const selected = computed({
  get: () => props.modelValue ?? '',
  set: (v: string) => emit('update:modelValue', v),
})

const selectedLabel = computed(() => {
  const hit = props.options.find((o) => o.value === props.modelValue)
  return hit?.label ?? ''
})

const isPlaceholder = computed(
  () => !props.modelValue || !props.options.some((o) => o.value === props.modelValue),
)

/**
 * 按 group 字段把 options 分组，保持原顺序。
 * 没有 group 的选项归到空组（渲染时不带标题，等价于原来的扁平列表）。
 * 这样既支持分组（滚榜设置页按比赛状态分组），又不影响现有调用方。
 */
const groupedOptions = computed(() => {
  const out: Array<{ group: string; items: Option[] }> = []
  const byName = new Map<string, { group: string; items: Option[] }>()
  for (const opt of props.options) {
    const name = opt.group ?? ''
    let bucket = byName.get(name)
    if (!bucket) {
      bucket = { group: name, items: [] }
      byName.set(name, bucket)
      out.push(bucket)
    }
    bucket.items.push(opt)
  }
  return out
})
const hasGroups = computed(() => groupedOptions.value.some((g) => g.group !== ''))
</script>

<template>
  <SelectRoot v-model="selected" :disabled="disabled">
    <!-- 触发器样式：优先 triggerClass，其次调用方直接写在 Select 标签上的 class -->
    <SelectTrigger
      data-testid="select-trigger"
      :class="
        cn(
          'group flex h-9 w-full items-center justify-between gap-1.5 rounded-md border border-input bg-card px-3 text-sm shadow-xs transition-[color,box-shadow,border-color] cursor-pointer disabled:cursor-not-allowed',
          'hover:border-border-strong hover:bg-accent/30',
          'data-[state=open]:border-primary data-[state=open]:ring-2 data-[state=open]:ring-ring/25',
          'focus-visible:outline-2 focus-visible:outline-offset-0 focus-visible:outline-ring',
          'disabled:cursor-not-allowed disabled:opacity-50',
          triggerClass ?? $attrs.class,
        )
      "
    >
      <SelectValue :placeholder="placeholder || '请选择...'">
        <span
          :class="isPlaceholder ? 'text-muted-foreground' : 'text-foreground'"
          class="truncate"
        >
          {{ selectedLabel || placeholder || '请选择...' }}
        </span>
      </SelectValue>
      <ChevronDown
        class="size-4 shrink-0 text-muted-foreground transition-transform duration-150 group-data-[state=open]:rotate-180"
      />
    </SelectTrigger>

    <SelectPortal>
      <SelectContent
        position="popper"
        :side-offset="4"
        align="start"
        class="z-50 max-h-64 min-w-[var(--reka-select-trigger-width)] overflow-hidden rounded-lg border bg-popover text-popover-foreground shadow-md data-[state=open]:animate-overlay-in"
      >
        <SelectViewport class="max-h-64 p-1">
          <template v-if="hasGroups">
            <div v-for="bucket in groupedOptions" :key="bucket.group">
              <div
                v-if="bucket.group"
                class="px-2.5 py-1.5 text-xs font-medium text-muted-foreground"
              >
                {{ bucket.group }}
              </div>
              <SelectItem
                v-for="opt in bucket.items"
                :key="opt.value"
                :value="opt.value"
                :disabled="opt.disabled"
                class="relative flex cursor-pointer select-none items-center gap-2 rounded-md px-2.5 py-1.5 text-sm outline-none transition-colors data-[highlighted]:bg-accent data-[highlighted]:text-accent-foreground data-[state=checked]:font-medium data-[disabled]:cursor-not-allowed data-[disabled]:opacity-50"
              >
                <span class="flex-1 truncate">{{ opt.label }}</span>
                <SelectItemIndicator>
                  <Check class="size-4 text-primary" />
                </SelectItemIndicator>
              </SelectItem>
            </div>
          </template>
          <SelectItem
            v-else
            v-for="opt in options"
            :key="opt.value"
            :value="opt.value"
            :disabled="opt.disabled"
            class="relative flex cursor-pointer select-none items-center gap-2 rounded-md px-2.5 py-1.5 text-sm outline-none transition-colors data-[highlighted]:bg-accent data-[highlighted]:text-accent-foreground data-[state=checked]:font-medium data-[disabled]:cursor-not-allowed data-[disabled]:opacity-50"
          >
            <span class="flex-1 truncate">{{ opt.label }}</span>
            <SelectItemIndicator>
              <Check class="size-4 text-primary" />
            </SelectItemIndicator>
          </SelectItem>
        </SelectViewport>
      </SelectContent>
    </SelectPortal>
  </SelectRoot>
</template>
