<script setup lang="ts">
// 临时探针页：验证 ResolverBoard 组件能否正常挂载与步进（验证后删除）
import { ref } from 'vue'

import ResolverBoard from '@/components/rollcall/ResolverBoard.vue'
import type { ResolverContestData } from '@/types/rollcall'

const data = ref<ResolverContestData>({
  contest: { name: 'ICPC World Finals 2026', subtitle: 'Baku', duration: 300 },
  problems: ['A', 'B', 'C', 'D', 'E'],
  teams: [
    { id: 'MSU', name: 'Moscow State University', org: 'RUC', label: 'MSU', members: ['Ivan Petrov', 'Nina Sokolova'] },
    { id: 'THU', name: 'Tsinghua University', org: 'APAC', label: 'THU', members: ['Wei Zhang', 'Li Na'] },
    { id: 'PKU', name: 'Peking University', org: 'APAC', label: 'PKU', members: ['Chen Hao', 'Liu Yang'] },
    { id: 'UCT', name: 'University of Cape Town', org: 'AFR', label: 'UCT', members: ['Aisha Khan'] },
  ],
  initialOrder: ['MSU', 'THU', 'PKU', 'UCT'],
  results: {
    MSU: {
      A: { status: 'SOLVED', attempts: 1, time: 12, fts: true },
      B: { status: 'SOLVED', attempts: 2, time: 30, fts: false },
      C: { status: 'PENDING', attempts: 2, time: 260, fts: false },
      D: null,
      E: { status: 'FAILED', attempts: 3, time: 240, fts: false },
    },
    THU: {
      A: { status: 'SOLVED', attempts: 2, time: 25, fts: false },
      B: null, C: null,
      D: { status: 'PENDING', attempts: 1, time: 280, fts: false },
      E: null,
    },
    PKU: {
      A: { status: 'SOLVED', attempts: 1, time: 40, fts: false },
      B: { status: 'FAILED', attempts: 2, time: 150, fts: false },
      C: null, D: null, E: null,
    },
    // 零解题队伍：从未提交过 —— 应在榜上，但不占步数
    UCT: { A: null, B: null, C: null, D: null, E: null },
  },
  pending: [
    { team: 'MSU', problem: 'C', attempts: 2, time: 260, solved: true },
    { team: 'THU', problem: 'D', attempts: 1, time: 280, solved: false },
  ],
  firstToSolve: { A: { team: 'MSU', time: 12 } },
})

const st = ref({ step: 0, total: 0, view: '', auto: false, speed: 1 })
const board = ref<InstanceType<typeof ResolverBoard> | null>(null)
// 验证脚本用：暴露 plan（覆盖率校验必须看 plan，不能看播放态的 .row.focus）
;(window as any).__plan = () => board.value?.getPlan() ?? []
</script>

<template>
  <div>
    <ResolverBoard
      ref="board"
      :data="data"
      :show-hud="false"
      initial-view="board"
      :on-state="(s: any) => (st = s)"
    />
  </div>
</template>
