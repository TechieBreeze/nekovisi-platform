<script setup lang="ts">
import { cva, type VariantProps } from 'class-variance-authority'

import { cn } from '@/lib/utils'

const buttonVariants = cva(
  "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-md text-sm font-medium transition-colors focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring disabled:opacity-50 [&_svg]:pointer-events-none [&_svg]:size-4 [&_svg]:shrink-0 cursor-pointer disabled:cursor-not-allowed",
  {
    variants: {
      variant: {
        // 主按钮：实色 + 简单 hover 提亮
        default: 'bg-primary text-primary-foreground hover:bg-primary-hover active:bg-primary-active',
        // destructive：实色 + 简单 hover 提亮
        destructive: 'bg-destructive text-destructive-foreground hover:bg-destructive/90',
        // outline：primary 边框 + primary 文字 + hover 才落满底
        outline:
          'border border-input bg-transparent text-primary hover:bg-primary hover:text-primary-foreground hover:border-primary',
        // 次要按钮：极简
        secondary: 'bg-secondary text-secondary-foreground hover:bg-secondary/80',
        // 幽灵按钮：hover 才出底色
        ghost: 'hover:bg-accent hover:text-accent-foreground',
        link: 'text-primary underline-offset-4 hover:underline',
      },
      size: {
        default: 'h-9 px-4 py-2',
        sm: 'h-8 rounded-md px-3 text-xs',
        lg: 'h-10 rounded-md px-8',
        icon: 'h-9 w-9',
      },
    },
    defaultVariants: {
      variant: 'default',
      size: 'default',
    },
  },
)

type ButtonVariants = VariantProps<typeof buttonVariants>

withDefaults(
  defineProps<{
    variant?: ButtonVariants['variant']
    size?: ButtonVariants['size']
    type?: 'button' | 'submit' | 'reset'
    disabled?: boolean
  }>(),
  { type: 'button' },
)
</script>

<template>
  <button
    :type="type"
    :disabled="disabled"
    :class="cn(buttonVariants({ variant, size }), $attrs.class)"
  >
    <slot />
  </button>
</template>
