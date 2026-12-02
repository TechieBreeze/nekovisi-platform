<script setup lang="ts">
import { X } from 'lucide-vue-next'
import {
  DialogClose,
  DialogContent as RekaDialogContent,
  DialogOverlay,
  DialogPortal,
  type DialogContentEmits,
  type DialogContentProps,
} from 'reka-ui'

import { cn } from '@/lib/utils'

const props = defineProps<DialogContentProps>()
const emits = defineEmits<DialogContentEmits>()

/** 阻止点击遮罩/外部关闭（编辑场景框选会拖到 dialog 外） */
function onPointerDownOutside(e: Event) {
  e.preventDefault()
}
function onInteractOutside(e: Event) {
  e.preventDefault()
}
</script>

<template>
  <DialogPortal>
    <DialogOverlay
      class="fixed inset-0 z-50 bg-black/60 backdrop-blur-[2px]"
    />
    <RekaDialogContent
      v-bind="props"
      :class="
        cn(
          'fixed left-1/2 top-1/2 z-50 grid w-[calc(100vw-2rem)] max-w-lg -translate-x-1/2 -translate-y-1/2 gap-4 rounded-xl border bg-popover p-5 text-popover-foreground shadow-lg sm:w-full sm:p-6',
          $attrs.class,
        )
      "
      @pointer-down-outside="onPointerDownOutside"
      @interact-outside="onInteractOutside"
    >
      <slot />
      <DialogClose
        class="absolute right-4 top-4 rounded-md p-1 text-muted-foreground opacity-75 transition-opacity hover:opacity-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        aria-label="关闭"
      >
        <X class="size-4" aria-hidden="true" />
      </DialogClose>
    </RekaDialogContent>
  </DialogPortal>
</template>
