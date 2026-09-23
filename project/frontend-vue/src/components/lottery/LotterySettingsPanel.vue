<script setup lang="ts">
// 抽奖设置面板（05 §12 左栏）：名单来源（报名表/手动）、报名表与字段选择、允许重复
import { computed, ref, watch } from 'vue'

import { listForms, listRecords } from '@/api/registration'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Switch } from '@/components/ui/switch'
import { Textarea } from '@/components/ui/textarea'
import type { LotterySource } from '@/composables/useLottery'
import type { RegistrationForm } from '@/types/registration'

const props = defineProps<{
  source: LotterySource
  contestId: string | null
  allowRepeat: boolean
  /** 是否加载中（名单来源变化时父级控制） */
  loading?: boolean
}>()

const emit = defineEmits<{
  'update:source': [value: LotterySource]
  'update:contestId': [value: string | null]
  'update:allowRepeat': [value: boolean]
  'update:names': [value: string[]]
}>()

// ─── 报名表列表 ────────────────────────────────────────────────
const forms = ref<RegistrationForm[]>([])
const formsError = ref('')
const nameField = ref('')

async function loadForms() {
  formsError.value = ''
  try {
    forms.value = await listForms()
  } catch (err) {
    formsError.value = (err as Error).message
  }
}
void loadForms()

const currentForm = computed(() =>
  props.contestId ? forms.value.find((f) => String(f.id) === props.contestId) : undefined,
)

// 切换报名表时重置字段选择
watch(
  () => props.contestId,
  () => {
    nameField.value = ''
  },
)

// ─── 报名记录 → 名单 ───────────────────────────────────────────
const recordsLoading = ref(false)
const recordsError = ref('')

watch(
  () => [props.source, props.contestId, nameField.value] as const,
  async ([source, contestId, field]) => {
    if (source !== 'contest' || !contestId || !field) return
    recordsLoading.value = true
    recordsError.value = ''
    try {
      const records = await listRecords(Number(contestId))
      const names = records
        .map((r) => String(r.data?.[field] ?? ''))
        .map((s) => s.trim())
        .filter(Boolean)
      emit('update:names', names)
    } catch (err) {
      recordsError.value = (err as Error).message
      emit('update:names', [])
    } finally {
      recordsLoading.value = false
    }
  },
  { immediate: true },
)

// ─── 手动名单 ──────────────────────────────────────────────────
const manualText = ref('')

watch(
  () => props.source,
  (source) => {
    if (source === 'manual' && manualText.value) {
      applyManual()
    }
  },
)

function applyManual() {
  const names = manualText.value
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean)
  emit('update:names', names)
}

function onManualInput(text: string) {
  manualText.value = text
  applyManual()
}
</script>

<template>
  <div class="space-y-5">
    <!-- 名单来源 -->
    <div class="space-y-2">
      <Label class="text-xs font-medium uppercase tracking-wide text-muted-foreground">名单来源</Label>
      <Select
        :model-value="source"
        :options="[
          { value: 'contest', label: '从报名表加载' },
          { value: 'manual', label: '手动输入' },
        ]"
        @update:model-value="emit('update:source', $event as LotterySource)"
      />
    </div>

    <!-- 报名表选择 -->
    <div v-if="source === 'contest'" class="space-y-3">
      <div class="space-y-2">
        <Label class="text-xs font-medium text-muted-foreground">报名表</Label>
        <Select
          :model-value="contestId ?? ''"
          placeholder="选择报名表"
          :options="forms.map((f) => ({ value: String(f.id), label: f.name }))"
          @update:model-value="emit('update:contestId', $event || null)"
        />
        <p v-if="formsError" class="text-xs text-destructive">报名表加载失败：{{ formsError }}</p>
      </div>

      <div v-if="currentForm && currentForm.fields.length > 0" class="space-y-2">
        <Label class="text-xs font-medium text-muted-foreground">姓名字段</Label>
        <Select
          :model-value="nameField"
          placeholder="选择字段"
          :options="currentForm.fields.map((f) => ({ value: f.key, label: f.label }))"
          @update:model-value="nameField = $event"
        />
      </div>

      <p v-if="recordsLoading" class="text-xs text-muted-foreground">加载名单中...</p>
      <p v-else-if="recordsError" class="text-xs text-destructive">{{ recordsError }}</p>
      <p v-else-if="contestId && nameField && !loading" class="text-xs text-muted-foreground">
        已从报名表加载名单
      </p>
    </div>

    <!-- 手动输入 -->
    <div v-else class="space-y-2">
      <Label class="text-xs font-medium text-muted-foreground">名单（每行一个）</Label>
      <Textarea
        :model-value="manualText"
        placeholder="张三&#10;李四&#10;王五"
        :rows="10"
        class="resize-none text-sm"
        @update:model-value="onManualInput"
      />
    </div>

    <!-- 允许重复 -->
    <div class="flex items-center justify-between py-2">
      <div class="space-y-0.5">
        <Label class="text-sm">允许重复</Label>
        <p class="text-xs text-muted-foreground">关闭时已抽中不再出现</p>
      </div>
      <Switch
        :model-value="allowRepeat"
        @update:model-value="emit('update:allowRepeat', Boolean($event))"
      />
    </div>
  </div>
</template>
