<script setup lang="ts">
// 榜单表（05 §8.6 ScoreboardTable）：ICPC 惯例配色 + 金/银/铜行浅底（令牌化，亮暗适配）
import { computed } from 'vue'

import { cn } from '@/lib/utils'
import type { ScoreboardData } from '@/types/contest'

import ProblemCell from './ProblemCell.vue'

const props = defineProps<{
  scoreboard: ScoreboardData
}>()

const MEDAL_LABELS: Record<string, string> = {
  gold: '🥇 金奖',
  silver: '🥈 银奖',
  bronze: '🥉 铜奖',
}

const medalRowClass = (medal: string | null | undefined): string =>
  medal === 'gold'
    ? 'bg-medal-gold-muted'
    : medal === 'silver'
      ? 'bg-medal-silver-muted'
      : medal === 'bronze'
        ? 'bg-medal-bronze-muted'
        : ''

const medalCounts = computed(() => ({
  gold: props.scoreboard.rows.filter((r) => r.medal === 'gold').length,
  silver: props.scoreboard.rows.filter((r) => r.medal === 'silver').length,
  bronze: props.scoreboard.rows.filter((r) => r.medal === 'bronze').length,
}))

defineExpose({ medalCounts })
</script>

<template>
  <div class="max-h-[600px] overflow-auto rounded-xl border border-border/80 bg-card shadow-sm">
    <table class="w-full text-[13px]">
      <thead class="sticky top-0 z-10 bg-muted/90 backdrop-blur-sm">
        <tr class="border-b border-border/80">
          <th scope="col" class="w-12 px-3 py-2 text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">#</th>
          <th scope="col" class="px-3 py-2 text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">队伍</th>
          <th scope="col" class="px-3 py-2 text-left text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">学校</th>
          <th scope="col" class="w-16 px-3 py-2 text-center text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">解题</th>
          <th scope="col" class="w-16 px-3 py-2 text-center text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">罚时</th>
          <th scope="col" class="w-16 px-3 py-2 text-center text-[11px] font-semibold uppercase tracking-wider text-muted-foreground">奖项</th>
          <th scope="col"
            v-for="p in scoreboard.problems"
            :key="p.id"
            class="w-14 px-2 py-2 text-center text-[11px] font-semibold uppercase tracking-wider text-muted-foreground"
            :title="p.name"
          >
            {{ p.label }}
          </th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="row in scoreboard.rows"
          :key="row.team_id"
          :class="
            cn(
              'border-b transition-colors duration-100 last:border-0 hover:bg-muted/30',
              row.starred ? 'opacity-75' : medalRowClass(row.medal),
            )
          "
        >
          <td class="px-3 py-1.5 font-mono">
            <span v-if="row.starred" class="font-semibold text-warning" title="打星参赛，不计正式排名">*</span>
            <span v-else>{{ row.rank ?? '—' }}</span>
          </td>
          <td class="px-3 py-1.5 font-medium">
            <span>{{ row.team_name }}</span>
            <span
              v-if="row.starred"
              class="ml-1.5 rounded border border-warning/35 bg-warning-muted px-1.5 py-0.5 text-[10px] font-medium text-warning"
            >
              ★ 打星
            </span>
            <span v-if="row.group" class="ml-1.5 rounded bg-muted px-1.5 py-0.5 text-[11px] font-normal text-muted-foreground">{{ row.group }}</span>
          </td>
          <td class="px-3 py-1.5 text-muted-foreground">{{ row.organization }}</td>
          <td class="px-3 py-1.5 text-center font-semibold">{{ row.num_solved }}</td>
          <td class="px-3 py-1.5 text-center text-muted-foreground">{{ row.total_time }}</td>
          <td class="px-3 py-1.5 text-center text-xs">
            <span v-if="row.starred" class="text-muted-foreground">打星</span>
            <span v-else-if="row.medal" :class="cn('font-medium', row.medal === 'gold' && 'text-medal-gold', row.medal === 'silver' && 'text-medal-silver', row.medal === 'bronze' && 'text-medal-bronze')">
              {{ MEDAL_LABELS[row.medal] }}
            </span>
          </td>
          <td v-for="p in scoreboard.problems" :key="p.id" class="px-2 py-1.5 text-center">
            <ProblemCell :result="row.problems.find((x) => x.problem_id === p.id)" />
          </td>
        </tr>
      </tbody>
    </table>
  </div>
</template>
