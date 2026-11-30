<script setup lang="ts">
// 颁奖入口 /award（导航直链）：选择比赛 + 每批上台队数 → 打开「玉白鎏金」全屏颁奖页
import { computed, onMounted, ref } from 'vue'
import { ArrowRight, Trophy } from 'lucide-vue-next'
import { useRouter } from 'vue-router'

import { listContests } from '@/api/contests'
import { EmptyState, ErrorState, SkeletonList } from '@/components/common'
import PageHeader from '@/components/layout/PageHeader.vue'
import { Button } from '@/components/ui/button'
import { CONTEST_STATUS_LABELS, type ContestListItem } from '@/types/contest'

const router = useRouter()
const contests = ref<ContestListItem[]>([])
const loading = ref(true)
const error = ref('')
const perRound = ref<number>(3)

const BATCH_OPTIONS = [
  { value: 1, label: '每次 1 队（单队特写）' },
  { value: 3, label: '每批 3 队' },
  { value: 4, label: '每批 4 队' },
  { value: 6, label: '每批 6 队' },
  { value: 0, label: '整档全部展示' },
]

async function load() {
  loading.value = true
  error.value = ''
  try {
    contests.value = await listContests()
  } catch (err) {
    error.value = (err as Error).message
  } finally {
    loading.value = false
  }
}

onMounted(load)

const sorted = computed(() =>
  [...contests.value].sort((a, b) => {
    const rank = (s: string) => (s === 'archived' ? 0 : s === 'finished' ? 1 : s === 'running' ? 2 : 3)
    return rank(a.status) - rank(b.status)
  }),
)

function openAward(contestId: number) {
  const query = perRound.value > 0 ? { perRound: String(perRound.value) } : undefined
  void router.push({ path: `/award/${contestId}`, query })
}
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="颁奖" desc="选择一场比赛并设置每批上台人数，以「玉白鎏金」礼堂全屏模式依次颁发铜、银、金奖" />

    <!-- 每批上台人数快捷选择 -->
    <div class="flex flex-wrap items-center gap-2 rounded-lg border bg-card px-4 py-3 text-sm">
      <span class="font-medium text-muted-foreground">默认每批上台人数：</span>
      <button
        v-for="opt in BATCH_OPTIONS"
        :key="opt.value"
        type="button"
        class="rounded-full border px-3 py-1 text-xs font-medium transition-colors"
        :class="
          perRound === opt.value
            ? 'border-primary bg-primary text-primary-foreground'
            : 'border-border bg-background text-foreground hover:bg-accent'
        "
        @click="perRound = opt.value"
      >
        {{ opt.label }}
      </button>
      <span class="ml-auto text-xs text-muted-foreground">
        进入颁奖大屏后也可在底部悬浮栏随时切换每批人数
      </span>
    </div>

    <SkeletonList v-if="loading" :count="3" />

    <ErrorState v-else-if="error" :message="error" @retry="load" />

    <EmptyState
      v-else-if="contests.length === 0"
      title="暂无比赛"
      description="创建比赛并拉取榜单、配置奖牌后，即可在这里展示颁奖。"
    />

    <div v-else class="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
      <div
        v-for="contest in sorted"
        :key="contest.id"
        class="flex items-center gap-3 rounded-lg border bg-card p-4 transition-colors hover:border-primary/40 hover:bg-accent/40"
      >
        <span class="flex size-10 shrink-0 items-center justify-center rounded-md bg-warning-muted text-warning">
          <Trophy class="size-5" />
        </span>
        <div class="min-w-0 flex-1">
          <p class="truncate font-medium text-foreground">{{ contest.name }}</p>
          <p class="mt-0.5 text-xs text-muted-foreground">
            {{ CONTEST_STATUS_LABELS[contest.status] }} · {{ contest.registration_count }} 人报名
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          class="gap-1"
          @click="openAward(contest.id)"
        >
          打开颁奖
          <ArrowRight class="size-3.5" />
        </Button>
      </div>
    </div>
  </div>
</template>
