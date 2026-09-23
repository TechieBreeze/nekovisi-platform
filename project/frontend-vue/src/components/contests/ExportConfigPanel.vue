<script setup lang="ts">
// 导出配置面板（05 §8.5）：导出类型 + 字段多选/拖拽排序 + 预览 + 按机房导出
import { computed, ref, watch } from 'vue'
import { Download, GripVertical, Plus, X } from 'lucide-vue-next'
import draggable from 'vuedraggable'

import { updateExportFields } from '@/api/contests'
import { Button } from '@/components/ui/button'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'

const SYSTEM_FIELDS = [
  { key: '__seat_label__', label: '座位号', source: '系统' },
  { key: '__username__', label: '账号', source: '系统' },
  { key: '__password__', label: '密码', source: '系统' },
]

const props = defineProps<{
  formFields: { key: string; label: string }[]
  savedFields: string[]
  contestId: number
  rooms: { id: number; name: string; hasAssignments: boolean }[]
  isExporting: boolean
}>()

const emit = defineEmits<{
  export: [format: 'excel' | 'pdf', fields: string[], roomIds: number[] | null]
}>()

const format = ref<'excel' | 'pdf'>('excel')
const activeFields = ref<string[]>(
  props.savedFields.length > 0 ? props.savedFields : [...SYSTEM_FIELDS, ...props.formFields].map((f) => f.label),
)

watch(
  () => props.savedFields,
  (saved) => {
    if (saved.length > 0) activeFields.value = saved
  },
)

const allFields = computed(() => [
  ...SYSTEM_FIELDS,
  ...props.formFields.map((f) => ({ key: f.key, label: f.label, source: '报名表' })),
])

const inactiveFields = computed(() => allFields.value.filter((f) => !activeFields.value.includes(f.label)))
const roomsWithData = computed(() => props.rooms.filter((r) => r.hasAssignments))

// 拖拽排序 / 增删后自动保存字段配置（防抖）
let saveTimer: ReturnType<typeof setTimeout> | undefined
watch(
  activeFields,
  () => {
    if (saveTimer) clearTimeout(saveTimer)
    saveTimer = setTimeout(() => {
      void updateExportFields(props.contestId, activeFields.value).catch(() => {})
    }, 400)
  },
  { deep: true },
)

function addField(label: string) {
  if (!activeFields.value.includes(label)) activeFields.value = [...activeFields.value, label]
}

function removeField(label: string) {
  activeFields.value = activeFields.value.filter((f) => f !== label)
}

function sourceOf(label: string): string {
  return allFields.value.find((f) => f.label === label)?.source ?? ''
}

function previewValue(label: string, row: number): string {
  const examples: Record<string, string[]> = {
    座位号: ['A01', 'A02', 'A03'],
    账号: ['contest001', 'contest002', 'contest003'],
    密码: ['xK7mNp', 'qR3vYt', 'hJ9wBc'],
  }
  if (examples[label]) return examples[label][row] ?? ''
  const placeholders: Record<string, string[]> = {
    姓名: ['张三', '李四', '王五'],
    学校: ['东华大学', '华东理工', '上海理工'],
    学号: ['2024001', '2024002', '2024003'],
    联系方式: ['138****1234', '139****5678', '137****9012'],
  }
  return placeholders[label]?.[row] ?? `${label}${row + 1}`
}

function doExport(roomIds: number[] | null) {
  emit('export', format.value, activeFields.value, roomIds)
}
</script>

<template>
  <div class="flex h-full flex-col gap-6">
    <!-- 格式选择 -->
    <div class="shrink-0 space-y-2">
      <Label class="text-sm font-semibold">导出格式</Label>
      <Select
        v-model="format"
        class="w-48"
        :options="[
          { value: 'excel', label: 'Excel (.xlsx)' },
          { value: 'pdf', label: 'PDF (.pdf)' },
        ]"
      />
    </div>

    <!-- 字段配置 + 预览 -->
    <div class="flex min-h-0 flex-1 flex-col gap-3">
      <div class="flex min-h-0 flex-1 flex-col">
        <Label class="shrink-0 text-sm font-semibold">导出列（拖拽排序，× 移除）</Label>
        <div class="mt-2 flex min-h-0 flex-1 gap-3">
          <!-- 可添加字段 -->
          <div class="w-28 shrink-0 space-y-1 overflow-auto border p-2">
            <span class="text-xs font-medium text-muted-foreground">可添加</span>
            <p v-if="inactiveFields.length === 0" class="text-xs text-muted-foreground">已全部添加</p>
            <button
              v-for="field in inactiveFields"
              :key="field.key"
              type="button"
              class="flex w-full items-center gap-1 px-2 py-1.5 text-left text-xs text-muted-foreground transition-colors hover:bg-muted hover:text-foreground"
              @click="addField(field.label)"
            >
              <Plus class="size-3 shrink-0" />
              <span class="truncate">{{ field.label }}</span>
            </button>
          </div>

          <!-- 已选字段（可拖拽排序） -->
          <div class="min-h-0 flex-1 overflow-y-auto overflow-x-hidden border bg-muted/30">
            <p v-if="activeFields.length === 0" class="py-4 text-center text-sm text-muted-foreground">请至少添加一个字段</p>
            <draggable v-else v-model="activeFields" item-key="label" handle=".drag-handle" :animation="150" class="divide-y">
              <template #item="{ element }">
                <div class="flex items-center gap-2 bg-card px-3 py-2 text-sm">
                  <GripVertical class="drag-handle size-3.5 shrink-0 cursor-grab text-muted-foreground" />
                  <span class="flex-1">
                    {{ element }}
                    <span class="ml-2 text-xs text-muted-foreground">{{ sourceOf(element) }}</span>
                  </span>
                  <button type="button" class="p-0.5 text-muted-foreground transition-colors hover:text-destructive" :aria-label="`移除 ${element}`" @click="removeField(element)">
                    <X class="size-3.5" />
                  </button>
                </div>
              </template>
            </draggable>
          </div>
        </div>
      </div>

      <!-- 预览 -->
      <div class="flex max-h-36 shrink-0 flex-col overflow-auto border">
        <div class="shrink-0 border-b bg-muted/30 px-3 py-1.5 text-xs text-muted-foreground">预览</div>
        <table class="w-full text-xs">
          <thead>
            <tr class="border-b bg-muted/30">
              <th v-for="label in activeFields" :key="label" class="whitespace-nowrap px-3 py-1.5 text-left font-medium text-muted-foreground">
                {{ label }}
              </th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="i in [0, 1, 2]" :key="i" class="border-b last:border-0">
              <td v-for="label in activeFields" :key="label" class="whitespace-nowrap px-3 py-1.5 text-muted-foreground">
                {{ previewValue(label, i) }}
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </div>

    <!-- 导出按钮 -->
    <div class="shrink-0 space-y-3">
      <Button :disabled="isExporting || activeFields.length === 0" @click="doExport(null)">
        <Download class="size-4" />
        {{ isExporting ? '导出中...' : '导出全部机房' }}
      </Button>

      <div v-if="roomsWithData.length > 0" class="space-y-2">
        <p class="text-xs text-muted-foreground">单独导出某个机房：</p>
        <div class="flex flex-wrap gap-2">
          <Button
            v-for="room in roomsWithData"
            :key="room.id"
            variant="outline"
            size="sm"
            :disabled="isExporting || activeFields.length === 0"
            @click="doExport([room.id])"
          >
            <Download class="size-3" />
            {{ room.name }}
          </Button>
        </div>
      </div>
    </div>
  </div>
</template>
