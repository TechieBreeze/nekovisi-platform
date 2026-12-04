<script setup lang="ts">
import { cva, type VariantProps } from 'class-variance-authority'

import { cn } from '@/lib/utils'

const buttonVariants = cva(
  [
    'inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-md text-sm font-medium cursor-pointer',
    // hover / press / focus 三态反馈各不相同；位移只在允许动效时生效
    'transition-[color,background-color,border-color,box-shadow,transform] duration-150',
    'focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring',
    'disabled:pointer-events-none disabled:cursor-not-allowed disabled:opacity-50',
    'motion-safe:active:scale-[0.98]',
    '[&_svg]:pointer-events-none [&_svg]:size-4 [&_svg]:shrink-0',
  ].join(' '),
  {
    variants: {
      variant: {
        // 主按钮：实色 + 品牌色投影，hover 提亮、active 压暗
        default:
          'bg-primary text-primary-foreground shadow-sm shadow-primary/25 hover:bg-primary-hover hover:shadow-primary active:bg-primary-active',
        // destructive：实色 + 简单 hover 提亮
        destructive:
          'bg-destructive text-destructive-foreground shadow-sm hover:bg-destructive/90',
        // outline：卡片底 + 轻描边，hover 才落品牌浅底（不再整块填满主色）
        outline:
          'border border-border bg-card text-foreground shadow-xs hover:border-primary/40 hover:bg-primary-soft hover:text-primary',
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
