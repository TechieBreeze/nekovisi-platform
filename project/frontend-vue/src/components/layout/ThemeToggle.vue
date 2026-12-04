<script setup lang="ts">
import { useColorMode } from '@vueuse/core'
import { Moon, Sun } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'

const mode = useColorMode({
  attribute: 'class',
  selector: 'html',
  modes: { light: '', dark: 'dark' },
  storageKey: 'nekovisi-theme',
  initialValue: 'light',
})

function toggle() {
  mode.value = mode.value === 'dark' ? 'light' : 'dark'
}
</script>

<template>
  <Button
    variant="ghost"
    size="icon"
    class="size-8"
    :aria-label="mode === 'dark' ? '切换到亮色模式' : '切换到暗色模式'"
    :title="mode === 'dark' ? '切换到亮色模式' : '切换到暗色模式'"
    @click="toggle"
  >
    <Sun v-if="mode === 'dark'" class="size-4" />
    <Moon v-else class="size-4" />
  </Button>
</template>
