<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'

import { Eye, EyeOff, Plug, Plus, Server, Trash2 } from 'lucide-vue-next'
import { toast } from 'vue-sonner'

import {
  activateOjConfig,
  createOjConfig,
  deleteOjConfig,
  listOjConfigs,
  testOjConnection,
  updateOjConfig,
} from '@/api/oj'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardHeader } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { cn } from '@/lib/utils'
import { ConfirmDialog, EmptyState, ErrorState } from '@/components/common'
import PageHeader from '@/components/layout/PageHeader.vue'
import SkeletonList from '@/components/common/SkeletonList.vue'
import type { OjConfig } from '@/types/oj'

const configs = ref<OjConfig[]>([])
const loading = ref(true)
const errorMessage = ref('')

const selectedId = ref<number | null>(null)
const creating = ref(false)

const name = ref('')
const baseUrl = ref('')
const username = ref('')
const password = ref('')
const showPassword = ref(false)

const saving = ref(false)
const testing = ref(false)
const testResult = ref<{ ok: boolean; message: string } | null>(null)

const deleteOpen = ref(false)
const deleting = ref(false)

const selected = computed(() => configs.value.find((c) => c.id === selectedId.value) ?? null)

async function load() {
  loading.value = true
  errorMessage.value = ''
  try {
    configs.value = await listOjConfigs()
    // 默认选中激活实例，其次第一个
    const active = configs.value.find((c) => c.is_active)
    if (active) {
      selectConfig(active.id)
    } else if (configs.value.length > 0) {
      selectConfig(configs.value[0].id)
    } else {
      creating.value = false
      selectedId.value = null
    }
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '加载 OJ 配置失败，请检查网络后重试'
  } finally {
    loading.value = false
  }
}

onMounted(load)

function selectConfig(id: number) {
  selectedId.value = id
  creating.value = false
  const c = configs.value.find((x) => x.id === id)
  if (c) {
    name.value = c.name
    baseUrl.value = c.base_url
    username.value = c.username
    password.value = ''
    testResult.value = null
  }
}

function startCreate() {
  creating.value = true
  selectedId.value = null
  name.value = ''
  baseUrl.value = ''
  username.value = ''
  password.value = ''
  testResult.value = null
}

const urlError = computed(() => {
  if (!baseUrl.value) return ''
  return /^https?:\/\//.test(baseUrl.value) ? '' : '必须以 http:// 或 https:// 开头'
})

const formValid = computed(() => {
  const baseOk = !!name.value.trim() && !!baseUrl.value.trim() && !urlError.value && !!username.value.trim()
  if (creating.value) return baseOk && !!password.value
  return baseOk
})

async function handleSave() {
  if (!formValid.value) return
  saving.value = true
  try {
    if (creating.value) {
      const created = await createOjConfig({
        name: name.value.trim(),
        base_url: baseUrl.value.trim(),
        username: username.value.trim(),
        password: password.value,
        oj_type: 'domjudge',
      })
      toast.success('OJ 配置已添加')
      await load()
      selectConfig(created.id)
    } else if (selected.value) {
      const payload: { name: string; base_url: string; username: string; password?: string } = {
        name: name.value.trim(),
        base_url: baseUrl.value.trim(),
        username: username.value.trim(),
      }
      if (password.value) payload.password = password.value
      await updateOjConfig(selected.value.id, payload)
      toast.success('OJ 配置已更新')
      await load()
      selectConfig(selected.value.id)
    }
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '保存失败，请重试')
  } finally {
    saving.value = false
  }
}

async function handleTest() {
  if (!selected.value) return
  testing.value = true
  testResult.value = null
  try {
    const raw = await testOjConnection(selected.value.id)
    if (raw.ok) {
      const data = raw.data as { domjudge?: { version?: string }; name?: string } | undefined
      const version = data?.domjudge?.version || data?.name || 'OK'
      testResult.value = { ok: true, message: `连接成功 — ${version}` }
    } else {
      testResult.value = { ok: false, message: raw.error || '连接失败' }
    }
  } catch (err) {
    testResult.value = { ok: false, message: err instanceof Error ? err.message : '连接失败' }
  } finally {
    testing.value = false
  }
}

async function handleActivate() {
  if (!selected.value) return
  try {
    await activateOjConfig(selected.value.id)
    toast.success(`已激活「${selected.value.name}」`)
    await load()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '激活失败，请重试')
  }
}

async function handleDelete() {
  if (!selected.value) return
  deleting.value = true
  try {
    await deleteOjConfig(selected.value.id)
    toast.success('OJ 配置已删除')
    deleteOpen.value = false
    selectedId.value = null
    creating.value = false
    name.value = ''
    baseUrl.value = ''
    username.value = ''
    password.value = ''
    await load()
  } catch (err) {
    toast.error(err instanceof Error ? err.message : '删除失败，请重试')
  } finally {
    deleting.value = false
  }
}
</script>

<template>
  <PageHeader title="OJ 配置" desc="管理 DOMjudge 实例与 API 凭证，激活的实例用于比赛账号推送">
  </PageHeader>

  <SkeletonList v-if="loading" :count="2" />
  <ErrorState v-else-if="errorMessage" :message="errorMessage" @retry="load" />

  <EmptyState
    v-else-if="configs.length === 0"
    :icon="Server"
    title="暂无 OJ 配置"
    description="添加 DOMjudge 实例后，比赛才能同步账号。点击「添加 OJ 实例」开始。"
  >
    <template #action>
      <Button @click="startCreate">
        <Plus class="size-4" />
        添加 OJ 实例
      </Button>
    </template>
  </EmptyState>

  <div v-else class="grid gap-6 lg:grid-cols-[320px_1fr]">
    <!-- 左栏：实例列表 -->
    <div class="space-y-3">
      <div class="space-y-1">
        <button
          v-for="c in configs"
          :key="c.id"
          type="button"
          :class="
            cn(
              'flex w-full items-center justify-between gap-2 rounded-lg border px-3 py-2.5 text-left transition-colors duration-150',
              selectedId === c.id
                ? 'border-primary/40 bg-primary-muted/60'
                : 'border-border bg-card hover:bg-accent',
            )
          "
          @click="selectConfig(c.id)"
        >
          <span class="min-w-0">
            <span class="block truncate text-sm font-medium text-foreground">{{ c.name }}</span>
            <span class="block font-mono text-xs text-muted-foreground">{{ c.oj_type }}</span>
          </span>
          <Badge v-if="c.is_active" variant="success">● 已激活</Badge>
          <span v-else class="text-xs text-muted-foreground">未激活</span>
        </button>
      </div>
      <Button variant="outline" class="w-full" @click="startCreate">
        <Plus class="size-4" />
        添加 OJ 实例
      </Button>
    </div>

    <!-- 右栏：选中实例表单 -->
    <Card>
      <CardHeader class="border-b bg-muted/30">
        <div class="flex items-center justify-between gap-3">
          <div class="min-w-0">
            <h2 class="text-[15px] font-semibold text-foreground">
              {{ creating ? '新增实例' : selected?.name ?? '选择实例' }}
            </h2>
            <p class="mt-0.5 text-xs text-muted-foreground">
              {{ creating ? '填写实例信息并保存' : '编辑实例信息与凭证' }}
            </p>
          </div>
          <div class="flex shrink-0 items-center gap-2">
            <Button
              v-if="selected && !selected.is_active"
              variant="outline"
              size="sm"
              class="h-8 text-xs"
              @click="handleActivate"
            >
              激活
            </Button>
            <Button
              v-if="selected"
              variant="ghost"
              size="icon"
              class="size-8 text-destructive hover:text-destructive"
              aria-label="删除实例"
              @click="deleteOpen = true"
            >
              <Trash2 class="size-4" />
            </Button>
          </div>
        </div>
      </CardHeader>
      <CardContent class="space-y-4 p-5">
        <div class="space-y-2">
          <Label for="oj-name">名称</Label>
          <Input id="oj-name" v-model="name" placeholder="例如：校赛 DOMjudge" maxlength="100" />
        </div>
        <div class="space-y-2">
          <Label for="oj-url">Base URL</Label>
          <Input
            id="oj-url"
            v-model="baseUrl"
            placeholder="https://domjudge.example.com"
            class="font-mono"
          />
          <p v-if="urlError" class="text-[13px] text-destructive">{{ urlError }}</p>
        </div>
        <div class="space-y-2">
          <Label for="oj-user">用户名</Label>
          <Input id="oj-user" v-model="username" placeholder="admin" />
        </div>
        <div class="space-y-2">
          <Label for="oj-pass">密码</Label>
          <div class="relative">
            <Input
              id="oj-pass"
              v-model="password"
              :type="showPassword ? 'text' : 'password'"
              placeholder="••••••••"
              class="pr-10 font-mono"
            />
            <button
              type="button"
              class="absolute right-2 top-1/2 -translate-y-1/2 rounded p-1 text-muted-foreground hover:text-foreground"
              :aria-label="showPassword ? '隐藏密码' : '显示密码'"
              @click="showPassword = !showPassword"
            >
              <EyeOff v-if="showPassword" class="size-4" />
              <Eye v-else class="size-4" />
            </button>
          </div>
          <p v-if="creating" class="text-[13px] text-muted-foreground">新建实例必须填写密码</p>
          <p v-else class="text-[13px] text-muted-foreground">留空则不修改密码</p>
        </div>

        <!-- 测试连接结果 -->
        <div
          v-if="testResult"
          :class="
            cn(
              'rounded-md px-3 py-2 text-[13px]',
              testResult.ok ? 'bg-success-muted text-success' : 'bg-destructive-muted text-destructive',
            )
          "
        >
          {{ testResult.message }}
        </div>

        <div class="flex flex-wrap items-center gap-2 border-t pt-4">
          <Button
            variant="outline"
            size="sm"
            :disabled="!selected || testing"
            @click="handleTest"
          >
            <Plug class="size-3.5" />
            {{ testing ? '测试中…' : '测试连接' }}
          </Button>
          <div class="flex-1" />
          <Button :disabled="!formValid || saving" @click="handleSave">
            {{ creating ? '添加' : '保存' }}
          </Button>
        </div>
      </CardContent>
    </Card>
  </div>

  <ConfirmDialog
    :open="deleteOpen"
    :title="`删除 OJ 配置「${selected?.name ?? ''}」`"
    description="删除后将无法恢复，已推送的账号不受影响。"
    :warning="'删除后不可恢复。使用该实例的比赛将无法再推送账号。'"
    danger-level="danger"
    confirm-text="确定删除"
    :loading="deleting"
    @update:open="deleteOpen = $event"
    @confirm="handleDelete"
  />
</template>
