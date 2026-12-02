<script setup lang="ts">
import { computed, ref } from 'vue'

import { toast } from 'vue-sonner'

import { addSeats, replaceSeats } from '@/api/rooms'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogFooter,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { Textarea } from '@/components/ui/textarea'
import type { Room } from '@/types/rooms'

const props = defineProps<{
  open: boolean
  room: Room
  /** true=全量替换，false=追加 */
  replace?: boolean
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  saved: []
}>()

const mode = ref<'rule' | 'manual'>('rule')
const prefix = ref('')
const start = ref('1')
const end = ref('60')
const manualText = ref('')
const saving = ref(false)

const totalCount = computed(() => {
  if (mode.value === 'rule') {
    const s = Number.parseInt(start.value, 10)
    const e = Number.parseInt(end.value, 10)
    if (Number.isNaN(s) || Number.isNaN(e) || e < s) return 0
    return e - s + 1
  }
  return manualText.value
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean).length
})

/** 规则模式预览（最多 10 条） */
const preview = computed(() => {
  if (mode.value !== 'rule' || !prefix.value.trim() || !start.value || !end.value) return []
  const s = Number.parseInt(start.value, 10)
  const e = Number.parseInt(end.value, 10)
  if (Number.isNaN(s) || Number.isNaN(e) || e < s || e - s + 1 > 500) return []
  const width = String(e).length
  return Array.from({ length: Math.min(e - s + 1, 10) }, (_, i) =>
    `${prefix.value.trim()}${String(s + i).padStart(width, '0')}`,
  )
})

async function handleSubmit() {
  if (mode.value === 'rule') {
    const s = Number.parseInt(start.value, 10)
    const e = Number.parseInt(end.value, 10)
    if (!prefix.value.trim() || Number.isNaN(s) || Number.isNaN(e)) {
      toast.error('请填写完整的规则参数')
      return
    }
    if (totalCount.value > 500) {
      toast.error('单次最多生成 500 个座位')
      return
    }
    saving.value = true
    try {
      const fn = props.replace ? replaceSeats : addSeats
      await fn(props.room.id, { mode: 'rule', prefix: prefix.value.trim(), start: s, end: e })
      toast.success(`已${props.replace ? '替换' : '添加'} ${totalCount.value} 个座位`)
      emit('saved')
      emit('update:open', false)
    } catch (err) {
      toast.error(err instanceof Error ? err.message : '操作失败，请重试')
    } finally {
      saving.value = false
    }
    return
  }

  const labels = manualText.value
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean)
  if (labels.length === 0) {
    toast.error('请输入至少一个座位号')
    return
  }
  if (labels.length > 500) {
    toast.error('单次最多生成 500 个座位')
    return
  }
  saving.value = true
  try {
    const fn = props.replace ? replaceSeats : addSeats
    await fn(props.room.id, { mode: 'manual', labels })
    toast.success(`已${props.replace ? '替换' : '添加'} ${labels.length} 个座位`)
    emit('saved')
    emit('update:open', false)
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '操作失败，请重试')
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-lg">
      <DialogHeader>
        <DialogTitle>{{ replace ? '替换座位' : '生成座位' }} — {{ room.name }}</DialogTitle>
        <DialogDescription>按行列参数批量生成机房座位编号。</DialogDescription>
      </DialogHeader>

      <Tabs v-model="mode" class="w-full" default-value="rule">
        <TabsList class="grid w-full grid-cols-2">
          <TabsTrigger value="rule">规则生成</TabsTrigger>
          <TabsTrigger value="manual">手动输入</TabsTrigger>
        </TabsList>

        <TabsContent value="rule" class="space-y-3">
          <div class="grid grid-cols-3 gap-3">
            <div class="space-y-1">
              <Label for="seat-prefix">前缀</Label>
              <Input id="seat-prefix" v-model="prefix" placeholder="A" />
            </div>
            <div class="space-y-1">
              <Label for="seat-start">起始</Label>
              <Input id="seat-start" v-model="start" type="number" min="0" />
            </div>
            <div class="space-y-1">
              <Label for="seat-end">结束</Label>
              <Input id="seat-end" v-model="end" type="number" min="0" />
            </div>
          </div>
          <div v-if="preview.length > 0" class="rounded-md bg-muted p-3">
            <p class="mb-1 text-[13px] text-muted-foreground">
              预览（共 {{ totalCount }} 个）：
            </p>
            <p class="break-all font-mono text-xs text-foreground">
              {{ preview.join(', ') }}{{ totalCount > 10 ? ', ...' : '' }}
            </p>
          </div>
        </TabsContent>

        <TabsContent value="manual" class="space-y-2">
          <Label for="seat-manual">每行一个座位号</Label>
          <Textarea
            id="seat-manual"
            v-model="manualText"
            placeholder="A01&#10;A02&#10;A03"
            :rows="8"
            class="font-mono"
          />
          <p v-if="totalCount > 0" class="text-[13px] text-muted-foreground">
            共 {{ totalCount }} 个座位
          </p>
        </TabsContent>
      </Tabs>

      <DialogFooter>
        <Button variant="outline" :disabled="saving" @click="emit('update:open', false)">
          取消
        </Button>
        <Button :disabled="totalCount === 0 || saving" @click="handleSubmit">
          确认{{ replace ? '替换' : '添加' }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>
