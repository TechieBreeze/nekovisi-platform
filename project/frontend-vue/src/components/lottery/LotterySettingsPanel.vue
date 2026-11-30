<script setup lang="ts">
// 抽奖设置面板（100% 消费主站语义令牌，亮暗主题统一；全部字段经 useLottery 持久化）
import { computed, ref, watch } from 'vue'
import { Tag } from 'lucide-vue-next'

import { listForms, listRecords } from '@/api/registration'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Select } from '@/components/ui/select'
import { Switch } from '@/components/ui/switch'
import { Textarea } from '@/components/ui/textarea'
import type { LotterySource } from '@/composables/useLottery'
import type { RegistrationForm } from '@/types/registration'

const props = defineProps<{
  source: LotterySource
  contestId: string | null
  nameField: string
  manualText: string
  prizeLabel: string
  allowRepeat: boolean
  loading?: boolean
}>()

const emit = defineEmits<{
  'update:source': [value: LotterySource]
  'update:contestId': [value: string | null]
  'update:nameField': [value: string]
  'update:manualText': [value: string]
  'update:prizeLabel': [value: string]
  'update:allowRepeat': [value: boolean]
  'update:names': [value: string[], opts?: { preserveResults?: boolean }]
}>()

const PRIZE_PRESETS = ['特等奖', '一等奖', '二等奖', '三等奖', '幸运奖']

// ─── 报名表列表 ────────────────────────────────────────────────
const forms = ref<RegistrationForm[]>([])
const formsError = ref('')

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

// ─── 报名记录 → 名单 ───────────────────────────────────────────
const recordsLoading = ref(false)
const recordsError = ref('')

watch(
  () => [props.source, props.contestId, props.nameField] as const,
  async ([source, contestId, field], oldVal) => {
    if (source !== 'contest' || !contestId || !field) return
    const isInitialHydrate = oldVal === undefined
    recordsLoading.value = true
    recordsError.value = ''
    try {
      const records = await listRecords(Number(contestId))
      const names = records
        .map((r) => String(r.data?.[field] ?? ''))
        .map((s) => s.trim())
        .filter(Boolean)
      emit('update:names', names, { preserveResults: isInitialHydrate })
    } catch (err) {
      recordsError.value = (err as Error).message
      if (!isInitialHydrate) emit('update:names', [])
    } finally {
      recordsLoading.value = false
    }
  },
  { immediate: true },
)

// ─── 手动名单 ──────────────────────────────────────────────────
watch(
  () => props.source,
  (source) => {
    if (source === 'manual' && props.manualText.trim()) {
      applyManual(props.manualText, true)
    }
  },
)

function applyManual(text: string, preserveResults = false) {
  const names = text
    .split('\n')
    .map((l) => l.trim())
    .filter(Boolean)
  emit('update:names', names, { preserveResults })
}

function onManualInput(text: string) {
  emit('update:manualText', text)
  applyManual(text, true)
}
</script>

<template>
  <div class="space-y-5">
    <!-- 本轮奖项标签（可选） -->
    <div class="space-y-2">
      <Label class="flex items-center gap-1.5 text-xs font-medium text-muted-foreground">
        <Tag class="size-3.5" />
        当前奖项（可选）
      </Label>
      <Input
        :model-value="prizeLabel"
        placeholder="例如：一等奖、幸运奖..."
        class="h-8 text-sm"
        @update:model-value="emit('update:prizeLabel', String($event))"
      />
      <div class="flex flex-wrap gap-1.5">
        <button
          v-for="p in PRIZE_PRESETS"
          :key="p"
          type="button"
          class="rounded-sm border px-2 py-0.5 text-[11px] font-medium transition-colors"
          :class="
            prizeLabel === p
              ? 'border-primary bg-primary-muted text-primary'
              : 'border-border bg-muted/40 text-muted-foreground hover:bg-muted hover:text-foreground'
          "
          @click="emit('update:prizeLabel', prizeLabel === p ? '' : p)"
        >
          {{ p }}
        </button>
      </div>
    </div>

    <div class="h-px bg-border" />

    <!-- 名单来源 -->
    <div class="space-y-2">
      <Label class="text-xs font-medium text-muted-foreground">名单来源</Label>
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
          @update:model-value="emit('update:nameField', $event)"
        />
      </div>

      <p v-if="recordsLoading" class="text-xs text-muted-foreground">加载名单中...</p>
      <p v-else-if="recordsError" class="text-xs text-destructive">{{ recordsError }}</p>
      <p v-else-if="contestId && nameField && !loading" class="text-xs text-success">
        已从报名表加载名单
      </p>
    </div>

    <!-- 手动输入 -->
    <div v-else class="space-y-2">
      <Label class="text-xs font-medium text-muted-foreground">名单（每行一个）</Label>
      <Textarea
        :model-value="manualText"
        placeholder="张三&#10;李四&#10;王五"
        :rows="8"
        class="resize-none text-sm"
        @update:model-value="onManualInput"
      />
    </div>

    <div class="h-px bg-border" />

    <!-- 允许重复 -->
    <div class="flex items-center justify-between py-1">
      <div class="space-y-0.5">
        <Label class="text-sm text-foreground">允许重复</Label>
        <p class="text-xs text-muted-foreground">关闭时已抽中不再出现</p>
      </div>
      <Switch
        :model-value="allowRepeat"
        @update:model-value="emit('update:allowRepeat', Boolean($event))"
      />
    </div>
  </div>
</template>
