<script setup lang="ts">
// 复制按钮：点击复制值，成功后短暂显示对勾并 toast
import { ref } from 'vue'
import { Check, Copy } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import { Button } from '@/components/ui/button'

const props = withDefaults(
  defineProps<{
    value: string
    label?: string
  }>(),
  { label: '复制' },
)

const copied = ref(false)
let timer: ReturnType<typeof setTimeout> | undefined

async function copy() {
  try {
    await navigator.clipboard.writeText(props.value)
  } catch {
    // happy-dom / 非安全上下文回退
    const ta = document.createElement('textarea')
    ta.value = props.value
    document.body.appendChild(ta)
    ta.select()
    document.execCommand('copy')
    document.body.removeChild(ta)
  }
  copied.value = true
  toast.success(`已复制${props.label}`)
  if (timer) clearTimeout(timer)
  timer = setTimeout(() => (copied.value = false), 1500)
}
</script>

<template>
  <Button
    variant="ghost"
    size="icon"
    class="size-6 text-muted-foreground hover:text-foreground"
    :aria-label="`复制${label}`"
    :title="`复制${label}`"
    @click.stop="copy"
  >
    <Check v-if="copied" class="size-3.5 text-success" />
    <Copy v-else class="size-3.5" />
  </Button>
</template>
