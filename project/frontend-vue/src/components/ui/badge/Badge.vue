<script setup lang="ts">
import { cva, type VariantProps } from 'class-variance-authority'

import { cn } from '@/lib/utils'

const badgeVariants = cva(
  'inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-xs font-medium transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring',
  {
    variants: {
      variant: {
        default: 'border-transparent bg-primary text-primary-foreground shadow-xs',
        secondary: 'border-transparent bg-secondary text-secondary-foreground',
        outline: 'border-border bg-card text-foreground',
        // 语义徽标：浅底 + 同色系细描边，文字对比度 ≥ 4.5:1（见 style.css 令牌）
        success: 'border-success/20 bg-success-muted text-success',
        warning: 'border-warning/25 bg-warning-muted text-warning',
        destructive: 'border-destructive/20 bg-destructive-muted text-destructive',
        info: 'border-info/20 bg-info-muted text-info',
        neutral: 'border-border/70 bg-muted text-muted-foreground',
      },
    },
    defaultVariants: {
      variant: 'default',
    },
  },
)

type BadgeVariants = VariantProps<typeof badgeVariants>

withDefaults(
  defineProps<{
    variant?: BadgeVariants['variant']
  }>(),
  { variant: 'default' },
)
</script>

<template>
  <span :class="cn(badgeVariants({ variant }), $attrs.class)">
    <slot />
  </span>
</template>
