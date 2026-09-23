<script setup lang="ts">
// 颁奖入口 /award（导航直链）：选择比赛 → 打开全屏颁奖页
// 有榜单数据的比赛更靠前（finished 状态优先）。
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
    const rank = (s: string) => (s === 'finished' ? 0 : s === 'running' ? 1 : 2)
    return rank(a.status) - rank(b.status)
  }),
)
</script>

<template>
  <div class="space-y-6">
    <PageHeader title="颁奖" desc="选择一场比赛，以全屏幻灯片展示获奖队伍（组 × 奖牌 × 轮次）" />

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
          @click="router.push(`/award/${contest.id}`)"
        >
          打开颁奖
          <ArrowRight class="size-3.5" />
        </Button>
      </div>
    </div>
  </div>
</template>
