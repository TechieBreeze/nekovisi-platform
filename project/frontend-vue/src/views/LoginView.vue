<script setup lang="ts">
import { ref } from 'vue'
import {
  AlertCircle,
  ClipboardList,
  Eye,
  EyeOff,
  Loader2,
  Monitor,
  PackageCheck,
  Trophy,
} from 'lucide-vue-next'
import { useRoute, useRouter } from 'vue-router'

import { ApiError } from '@/api/http'
import ThemeToggle from '@/components/layout/ThemeToggle.vue'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const username = ref('')
const password = ref('')
const showPassword = ref(false)
const error = ref('')
const loading = ref(false)

const capabilities = [
  {
    step: '01',
    title: '报名与名单编排',
    desc: '多来源合并去重、分组加星与增量补录',
    icon: ClipboardList,
  },
  {
    step: '02',
    title: '机房 2D 可视化排座',
    desc: '支持顺序/隔位/随机排座及可视化手动调座换座',
    icon: Monitor,
  },
  {
    step: '03',
    title: 'Polygon 与 DOMjudge 题包同步',
    desc: '压缩包与 Polygon API 拉取，自动转换并推送 OJ',
    icon: PackageCheck,
  },
  {
    step: '04',
    title: '账号核验、榜单与现场滚榜',
    desc: '赛前批量推送核验，赛后实时拉榜与投屏滚榜',
    icon: Trophy,
  },
]

// 仅允许站内路径回跳，防开放重定向
const redirectPath =
  typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/')
    ? route.query.redirect
    : '/'

async function onSubmit() {
  error.value = ''
  if (!username.value.trim() || !password.value) {
    error.value = '请输入用户名和密码'
    return
  }

  loading.value = true
  try {
    await auth.login({ username: username.value.trim(), password: password.value })
    router.replace(redirectPath)
  } catch (e) {
    error.value =
      e instanceof ApiError
        ? e.detail || '登录失败，请检查用户名和密码'
        : '网络异常，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="relative grid min-h-full bg-background lg:grid-cols-[1.05fr_1fr]">
    <!-- 左侧品牌与工作流面板（桌面端） -->
    <aside
      aria-label="平台简介"
      class="relative hidden overflow-hidden bg-brand-gradient px-12 py-10 text-white lg:flex lg:flex-col lg:justify-between"
    >
      <!-- 装饰层：点阵 + 两团柔光，纯背景不参与交互 -->
      <div class="pointer-events-none absolute inset-0 bg-dot-grid opacity-55" aria-hidden="true" />
      <div
        class="pointer-events-none absolute -left-24 -top-24 size-96 rounded-full bg-white/15 blur-3xl"
        aria-hidden="true"
      />
      <div
        class="pointer-events-none absolute -bottom-32 -right-20 size-[28rem] rounded-full bg-black/25 blur-3xl"
        aria-hidden="true"
      />

      <div class="relative flex items-center gap-2.5">
        <span
          class="flex size-8 items-center justify-center rounded-lg bg-white/15 text-sm font-bold text-white ring-1 ring-white/30"
          aria-hidden="true"
        >
          N
        </span>
        <span class="text-base font-semibold tracking-tight">Nekovisi 平台</span>
        <span class="rounded-full bg-white/12 px-2 py-0.5 font-mono text-[11px] text-white/90 ring-1 ring-white/20">
          v0.1.0
        </span>
      </div>

      <div class="relative max-w-lg space-y-8">
        <div class="space-y-3">
          <p class="font-mono text-xs uppercase tracking-[0.2em] text-white/80">
            ACM Contest Operations
          </p>
          <h2 class="text-[28px] font-semibold leading-snug tracking-tight">
            从报名到滚榜的一体化办赛工作台
          </h2>
          <p class="text-sm leading-relaxed text-white/85">
            面向高校程序设计竞赛组织团队，覆盖赛前编排、机房排座、题包转换与赛后颁奖全流程。
          </p>
        </div>

        <ol class="grid grid-cols-2 gap-3">
          <li
            v-for="item in capabilities"
            :key="item.step"
            class="rounded-xl bg-white/10 p-4 ring-1 ring-white/15 backdrop-blur-sm"
          >
            <div class="flex items-center justify-between">
              <span class="font-mono text-xs font-semibold tabular-nums text-white/75">
                {{ item.step }}
              </span>
              <component :is="item.icon" class="size-4 text-white/80" aria-hidden="true" />
            </div>
            <p class="mt-2.5 text-[13px] font-semibold leading-snug">{{ item.title }}</p>
            <p class="mt-1 text-xs leading-relaxed text-white/80">{{ item.desc }}</p>
          </li>
        </ol>
      </div>

      <p class="relative text-xs text-white/75">
        © 2026 Nekovisi · ContestHelper
      </p>
    </aside>

    <!-- 右侧登录主区域 -->
    <main class="relative flex flex-col justify-between px-6 py-8 sm:px-10">
      <div class="flex items-center justify-between lg:justify-end">
        <div class="flex items-center gap-2 lg:hidden">
          <span
            class="flex size-7 items-center justify-center rounded-lg bg-brand-gradient text-xs font-bold text-white"
            aria-hidden="true"
          >
            N
          </span>
          <span class="text-sm font-semibold tracking-tight text-foreground">Nekovisi 平台</span>
        </div>
        <ThemeToggle />
      </div>

      <div class="mx-auto w-full max-w-[400px] py-8">
        <div class="rounded-2xl border border-border/80 bg-card p-6 shadow-md sm:p-8">
          <div class="space-y-1.5">
            <h1 class="text-xl font-semibold tracking-tight text-foreground">登录工作台</h1>
            <p class="text-[13px] text-muted-foreground">使用管理员账号登录以管理比赛与机房资源</p>
          </div>

          <form class="mt-6 space-y-4" novalidate @submit.prevent="onSubmit">
            <div
              v-if="error"
              id="login-error"
              role="alert"
              class="flex items-start gap-2 rounded-lg border border-destructive/25 bg-destructive-muted px-3 py-2.5 text-[13px] text-destructive"
            >
              <AlertCircle class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
              <span>{{ error }}</span>
            </div>

            <div class="space-y-1.5">
              <Label for="username">
                用户名
                <span class="text-destructive" aria-hidden="true">*</span>
              </Label>
              <Input
                id="username"
                v-model="username"
                placeholder="请输入用户名"
                autocomplete="username"
                required
                class="h-10"
                :aria-invalid="error !== '' && !username.trim()"
                :aria-describedby="error ? 'login-error' : undefined"
                :disabled="loading"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="password">
                密码
                <span class="text-destructive" aria-hidden="true">*</span>
              </Label>
              <div class="relative">
                <Input
                  id="password"
                  v-model="password"
                  :type="showPassword ? 'text' : 'password'"
                  placeholder="请输入密码"
                  autocomplete="current-password"
                  required
                  class="h-10 pr-10"
                  :aria-invalid="error !== '' && !password"
                  :aria-describedby="error ? 'login-error' : undefined"
                  :disabled="loading"
                />
                <button
                  type="button"
                  class="absolute right-1.5 top-1/2 flex size-7 -translate-y-1/2 items-center justify-center rounded-md text-muted-foreground transition-colors hover:bg-accent hover:text-foreground focus-visible:outline-2 focus-visible:outline-offset-1 focus-visible:outline-ring"
                  :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                  :aria-pressed="showPassword"
                  @click="showPassword = !showPassword"
                >
                  <EyeOff v-if="showPassword" class="size-4" aria-hidden="true" />
                  <Eye v-else class="size-4" aria-hidden="true" />
                </button>
              </div>
            </div>

            <Button type="submit" size="lg" class="mt-2 w-full shadow-primary" :disabled="loading">
              <Loader2 v-if="loading" class="size-4 animate-spin" aria-hidden="true" />
              {{ loading ? '登录中…' : '登录' }}
            </Button>
          </form>
        </div>
      </div>

      <p class="text-center text-xs text-muted-foreground lg:hidden">
        © 2026 Nekovisi · ContestHelper
      </p>
      <div class="hidden lg:block" aria-hidden="true" />
    </main>
  </div>
</template>
