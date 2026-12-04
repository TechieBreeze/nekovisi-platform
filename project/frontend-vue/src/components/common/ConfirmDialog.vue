<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { TriangleAlert } from 'lucide-vue-next'

import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'

/**
 * 危险操作分级确认对话框（04 组件体系 §4.2）
 * - default：普通确认（primary 按钮）—— 普通删除（模板）、退出未保存
 * - danger：红色主按钮 + 后果一句 —— 删除机房/比赛/批量删除
 * - irreversible：红色主按钮 + 后果文本 + 输入确认词后才可确认 —— 归档等不可逆操作
 */
const props = withDefaults(
  defineProps<{
    open: boolean
    title: string
    /** 对话框顶部描述（muted） */
    description?: string
    /** 后果一句（danger/irreversible 展示为红色提示块） */
    warning?: string
    dangerLevel?: 'default' | 'danger' | 'irreversible'
    confirmText?: string
    cancelText?: string
    /** irreversible 时要求输入的确认词，输入匹配前确认按钮禁用 */
    confirmWord?: string
    loading?: boolean
  }>(),
  {
    description: '',
    warning: '',
    dangerLevel: 'default',
    confirmText: '确认',
    cancelText: '取消',
    confirmWord: '',
    loading: false,
  },
)

const emit = defineEmits<{
  confirm: []
  cancel: []
  'update:open': [value: boolean]
}>()

const typedWord = ref('')

watch(
  () => props.open,
  (open) => {
    if (open) typedWord.value = ''
  },
)

const canConfirm = computed(() => {
  if (props.dangerLevel === 'irreversible') return typedWord.value === props.confirmWord
  return true
})

function handleConfirm() {
  if (!canConfirm.value || props.loading) return
  emit('confirm')
}

function handleCancel() {
  emit('cancel')
  emit('update:open', false)
}

function onOpenChange(open: boolean) {
  emit('update:open', open)
}
</script>

<template>
  <Dialog :open="open" @update:open="onOpenChange">
    <DialogContent class="max-w-md">
      <DialogHeader>
        <DialogTitle>{{ title }}</DialogTitle>
        <DialogDescription :class="!description && 'sr-only'">
          {{ description || '请确认是否执行此操作' }}
        </DialogDescription>
      </DialogHeader>

      <div v-if="dangerLevel !== 'default' && warning" class="space-y-2">
        <div class="flex items-start gap-2 rounded-lg border border-destructive/20 bg-destructive-muted px-3 py-2.5 text-[13px] leading-relaxed text-destructive">
          <TriangleAlert class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
          <span>{{ warning }}</span>
        </div>
        <div
          v-if="dangerLevel === 'irreversible'"
          class="space-y-1.5 rounded-lg border border-destructive/30 bg-card px-3 py-2.5"
        >
          <p class="text-[13px] text-muted-foreground">
            此操作不可逆，请输入
            <span class="font-mono font-semibold text-destructive">{{ confirmWord }}</span>
            以确认：
          </p>
          <Input
            v-model="typedWord"
            :placeholder="confirmWord"
            class="font-mono"
            :aria-label="`输入 ${confirmWord} 以确认`"
            @keydown.enter.prevent="handleConfirm"
          />
        </div>
      </div>

      <DialogFooter>
        <Button variant="outline" :disabled="loading" @click="handleCancel">
          {{ cancelText }}
        </Button>
        <Button
          :variant="dangerLevel === 'default' ? 'default' : 'destructive'"
          :disabled="!canConfirm || loading"
          @click="handleConfirm"
        >
          {{ confirmText }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
