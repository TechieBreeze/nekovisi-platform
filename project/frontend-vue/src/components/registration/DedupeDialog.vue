<script setup lang="ts">
// 数据去重 Dialog（05 §3.2 重设计：从工具栏内联面板抽离为独立 Dialog）
// 字段 chips 选择 → 查找 → 结果表 → 确认删除 N 条（确认走 ConfirmDialog danger 级）
import { computed, ref, watch } from 'vue'

import { Search } from 'lucide-vue-next'

import { ConfirmDialog } from '@/components/common'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import type { RegistrationRecord } from '@/types/registration'
import type { FieldDef } from '@/types/templates'

const props = defineProps<{
  open: boolean
  fields: FieldDef[]
  records: RegistrationRecord[]
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  delete: [ids: number[]]
}>()

type Scope = 'within-source' | 'cross-source'

const dedupeFields = ref<string[]>([])
const scope = ref<Scope>('within-source')
const duplicates = ref<Array<{ key: string; records: RegistrationRecord[] }>>([])
const searched = ref(false)
const confirmOpen = ref(false)
const deleting = ref(false)

watch(
  () => props.open,
  (open) => {
    if (open) {
      dedupeFields.value = []
      scope.value = 'within-source'
      duplicates.value = []
      searched.value = false
    }
  },
)

function toggleField(key: string) {
  const i = dedupeFields.value.indexOf(key)
  if (i >= 0) dedupeFields.value.splice(i, 1)
  else dedupeFields.value.push(key)
  duplicates.value = []
  searched.value = false
}

function findDuplicates() {
  if (dedupeFields.value.length === 0 || !props.records) return
  const groups: Record<string, RegistrationRecord[]> = {}
  for (const r of props.records) {
    const fieldKey = dedupeFields.value.map((f) => String(r.data[f] ?? '').trim()).join('||')
    // 去重键全空的行不参与
    if (dedupeFields.value.every((f) => !String(r.data[f] ?? '').trim())) continue
    const groupKey = scope.value === 'within-source' ? `${r.source}|||${fieldKey}` : fieldKey
    if (!groups[groupKey]) groups[groupKey] = []
    groups[groupKey].push(r)
  }
  duplicates.value = Object.entries(groups)
    .filter(([, recs]) => recs.length > 1)
    .map(([key, recs]) => ({ key, records: recs }))
  searched.value = true
}

const totalToDelete = computed(() =>
  duplicates.value.reduce((sum, g) => sum + g.records.length - 1, 0),
)

const fieldLabels = computed(() =>
  props.fields.filter((f) => dedupeFields.value.includes(f.key)).map((f) => f.label),
)

function requestDelete() {
  confirmOpen.value = true
}

function confirmDelete() {
  const ids: number[] = []
  for (const group of duplicates.value) {
    const sorted = [...group.records].sort((a, b) => b.id - a.id)
    for (let i = 1; i < sorted.length; i++) ids.push(sorted[i].id)
  }
  if (ids.length === 0) return
  deleting.value = true
  // 实际删除由父级执行；成功后父级会关闭本对话框
  emit('delete', ids)
}
</script>

<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-2xl">
      <DialogHeader>
        <DialogTitle>数据去重</DialogTitle>
        <DialogDescription>
          选择字段组合作为唯一标识，系统将查找重复项并保留每组最新一条
        </DialogDescription>
      </DialogHeader>

      <div class="space-y-3">
        <!-- 字段 chips -->
        <div class="flex flex-wrap gap-2">
          <button
            v-for="f in fields"
            :key="f.key"
            type="button"
            :class="
              dedupeFields.includes(f.key)
                ? 'bg-primary text-primary-foreground shadow-sm'
                : 'bg-muted text-muted-foreground hover:bg-muted/70'
            "
            class="inline-flex items-center gap-1 rounded-full px-3 py-1 text-xs font-medium transition-colors"
            @click="toggleField(f.key)"
          >
            <span v-if="dedupeFields.includes(f.key)">✓</span>
            {{ f.label }}
          </button>
        </div>

        <!-- 范围 + 查找 -->
        <div v-if="dedupeFields.length > 0" class="flex flex-wrap items-center gap-3">
          <div class="flex items-center gap-1.5">
            <span class="text-xs text-muted-foreground">范围：</span>
            <button
              type="button"
              :class="scope === 'within-source' ? 'bg-primary text-primary-foreground' : 'bg-muted text-muted-foreground'"
              class="rounded px-2.5 py-1 text-xs transition-colors"
              @click="scope = 'within-source'; duplicates = []; searched = false"
            >
              同一来源内
            </button>
            <button
              type="button"
              :class="scope === 'cross-source' ? 'bg-primary text-primary-foreground' : 'bg-muted text-muted-foreground'"
              class="rounded px-2.5 py-1 text-xs transition-colors"
              @click="scope = 'cross-source'; duplicates = []; searched = false"
            >
              跨来源
            </button>
          </div>
          <p class="text-xs text-muted-foreground">
            去重键：{{ fieldLabels.join(' + ') || '—' }}
            <span v-if="scope === 'within-source'">（仅在同一来源内查找重复）</span>
            <span v-else>（跨所有来源查找重复）</span>
          </p>
          <Button size="sm" class="h-7 text-xs" @click="findDuplicates">
            <Search class="size-3.5" />
            查找重复
          </Button>
        </div>

        <!-- 无重复 -->
        <div v-if="searched && duplicates.length === 0" class="rounded-md bg-success-muted px-3 py-2.5 text-sm text-success">
          ✓ 未找到重复数据
        </div>

        <!-- 结果 -->
        <div v-if="duplicates.length > 0">
          <div class="flex items-center justify-between rounded-t-md bg-destructive-muted px-4 py-2.5">
            <p class="text-[13px]">
              <span class="font-semibold text-destructive">{{ duplicates.length }}</span> 组重复，
              <span class="font-semibold text-destructive">{{ totalToDelete }}</span> 条将被删除
            </p>
            <div class="flex gap-2">
              <Button variant="outline" size="sm" class="h-7 text-xs" @click="duplicates = []; searched = false">
                取消
              </Button>
              <Button
                variant="destructive"
                size="sm"
                class="h-7 text-xs"
                :disabled="totalToDelete === 0"
                @click="requestDelete"
              >
                确认删除 {{ totalToDelete }} 条
              </Button>
            </div>
          </div>

          <div class="max-h-[240px] overflow-y-auto rounded-b-md border border-t-0">
            <table class="w-full text-[13px]">
              <thead class="sticky top-0 bg-muted/80">
                <tr>
                  <th scope="col"
                    v-for="key in dedupeFields"
                    :key="key"
                    class="px-3 py-2 text-left text-xs font-medium text-muted-foreground"
                  >
                    {{ fields.find((f) => f.key === key)?.label ?? key }}
                  </th>
                  <th scope="col" class="px-3 py-2 text-left text-xs font-medium text-muted-foreground">来源</th>
                  <th scope="col" class="w-14 px-3 py-2 text-center text-xs font-medium text-muted-foreground">重复</th>
                  <th scope="col" class="px-3 py-2 text-left text-xs font-medium text-muted-foreground">保留</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="(g, i) in duplicates.slice(0, 50)" :key="i" class="border-t hover:bg-destructive-muted/40">
                  <td v-for="key in dedupeFields" :key="key" class="px-3 py-1.5 text-[13px]">
                    {{ String(g.records[0].data[key] ?? '') }}
                  </td>
                  <td class="px-3 py-1.5 text-[13px] text-muted-foreground">
                    {{ [...new Set(g.records.map((r) => r.source))].filter(Boolean).join(', ') || '—' }}
                  </td>
                  <td class="px-3 py-1.5 text-center text-[13px] font-medium text-destructive">
                    ×{{ g.records.length }}
                  </td>
                  <td class="px-3 py-1.5 text-[13px] text-muted-foreground">
                    {{ [...g.records].sort((a, b) => b.id - a.id)[0].source || '—' }}
                  </td>
                </tr>
              </tbody>
            </table>
            <p v-if="duplicates.length > 50" class="border-t py-2 text-center text-xs text-muted-foreground">
              还有 {{ duplicates.length - 50 }} 组未显示
            </p>
          </div>
        </div>
      </div>

      <!-- 确认删除（ConfirmDialog danger 级） -->
      <ConfirmDialog
        :open="confirmOpen"
        :title="`确认删除 ${totalToDelete} 条重复记录`"
        danger-level="danger"
        :warning="'将保留每组最新一条，其余重复记录及其关联数据将被删除，此操作不可撤销。'"
        confirm-text="确认删除"
        :loading="deleting"
        @update:open="confirmOpen = $event"
        @confirm="confirmDelete"
      />
    </DialogContent>
  </Dialog>
</template>
