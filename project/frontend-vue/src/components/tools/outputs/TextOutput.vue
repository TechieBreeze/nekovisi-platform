<script setup lang="ts">
// text 输出：mono 文本，支持极简 Markdown 渲染（当内容含常见 md 标记时）
import { computed } from 'vue'

import { renderMarkdown } from '@/lib/markdown'

const props = defineProps<{ content: string }>()

const looksLikeMarkdown = computed(() => /(^|\n)\s*(#{1,4}\s|[-*+]\s|\d+\.\s|```|!\[|\*\*)/.test(props.content))

const rendered = computed(() => renderMarkdown(props.content))
</script>

<template>
  <div class="rounded-lg border bg-card p-4">
    <pre
      v-if="!looksLikeMarkdown"
      class="max-h-[480px] overflow-auto whitespace-pre-wrap font-mono text-[13px] leading-relaxed"
      data-testid="tool-text-output"
    >{{ content }}</pre>
    <div
      v-else
      v-html="rendered"
      class="max-h-[480px] overflow-auto text-foreground [&_code]:text-[13px]"
      data-testid="tool-text-output"
    />
  </div>
</template>
