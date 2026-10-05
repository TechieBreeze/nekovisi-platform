<script setup lang="ts">
/**
 * ResolverBoard —— ICPC Resolver 播放面板（Vue 3 包装）。
 *
 * 这是一个**薄壳**：样式和动画全部在 resolverKernel.ts 里（原样搬运，
 * 未做修改），本组件只负责生命周期和对外命令通道。
 *
 * 为什么不用 v-for/computed 渲染：内核是命令式的 rAF 帧循环，每帧直接写
 * DOM。60 队 × 13 题每帧走 Vue diff 会毁掉动画手感。
 *
 * ── 关键语义（用户明确要求）──────────────────────────────
 * · **完整榜单**：所有队伍始终在榜上，零解题队伍也占一行，绝不隐藏。
 *   「跳过」仅指不占步进步数（它们不在 pending 队列里），
 *   不是从榜上消失。
 * · **步进队列 = 封榜后的提交**：封榜后提交但最终没过的队伍照样占步数
 *   （教练要一条条念过去），只有「从未提交」的队伍天然不在队列。
 *   这两项由后端产出的 pending 队列保证，组件不做任何过滤。
 * ──────────────────────────────────────────────────────────
 */
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'

import { mountResolver } from './resolverKernel'
import type { ResolverKernel, ResolverKernelState } from '@/types/rollcallKernel'
import type { ResolverContestData } from '@/types/rollcall'

import '@/components/rollcall/resolver.css'

export type ResolverCommandName =
  | 'advance' | 'reverse' | 'begin' | 'toggleAuto'
  | 'speedUp' | 'speedDown' | 'toggleInfo' | 'toggleLegend'
  | 'setGiveAwards' | 'applySettings'

export interface ResolverCommand {
  name: ResolverCommandName
  /** 每次 +1，watch 用它判断「是新命令」而不是「对象变了」 */
  seq: number
  /**
   * 命令载荷。视图切换用 'splash'|'board'|'award'|'toggle'；
   * setGiveAwards 用字符串 'true'/'false'（IPC 通道传的是字符串）。
   * applySettings 用 JSON：{"showInfo":bool,"showLegend":bool,"speed":number}
   */
  payload?: string
}

const props = withDefaults(defineProps<{
  data: ResolverContestData
  /** 内置 HUD 控制条。投屏时建议关掉，外层用自己的控制面板 */
  showHud?: boolean
  /** 是否插入颁奖停顿。会改变步数，改动需重开或下发 setGiveAwards 命令 */
  giveAwards?: boolean
  initialView?: 'splash' | 'board' | 'award'
  /** 数据来源角标，挂在表头条 Name 右侧 */
  sourceLabel?: string
  /** 外部下发命令（外层按钮 / 快捷键） */
  command?: ResolverCommand
  /** 状态回传（步数 / 视图 / 自动播放 / 速度），内核已节流 */
  onState?: (s: ResolverKernelState) => void
}>(), { showHud: true, giveAwards: true, initialView: 'board' })

const rootRef = ref<HTMLElement | null>(null)
let kernel: ResolverKernel | null = null

function doMount() {
  if (!rootRef.value) return null
  return mountResolver(rootRef.value, props.data, {
    showHud: props.showHud,
    giveAwards: props.giveAwards,
    initialView: props.initialView,
    sourceLabel: props.sourceLabel,
    onState: props.onState,
  })
}

/** 把外部命令转给内核 */
function dispatch(c: ResolverCommand | undefined) {
  if (!c || !kernel) return
  switch (c.name) {
    case 'advance': kernel.advance(); break
    case 'reverse': kernel.reverse(); break
    case 'begin': kernel.begin(); break
    case 'toggleAuto': kernel.setAuto(!kernel.getState().auto); break
    case 'speedUp': kernel.speedUp(); break
    case 'speedDown': kernel.speedDown(); break
    case 'toggleInfo': kernel.toggleInfo(); break
    case 'toggleLegend': kernel.toggleLegend(); break
    case 'setGiveAwards': kernel.setGiveAwards(c.payload !== 'false'); break
    // 载荷是 JSON 字符串（跨标签页只能传可结构化克隆的值）。
    // 解析失败就整个忽略：半套设置比不改更糟（图例关了但速度还是 1×，
    // 观众看不出来，操作者却以为已经切过去了）。
    case 'applySettings': {
      if (!c.payload) break
      try {
        const o = JSON.parse(c.payload) as {
          showInfo?: boolean; showLegend?: boolean; speed?: number
        }
        kernel.applySettings(o)
      } catch {
        // 忽略：内核保持原状
      }
      break
    }
  }
}

onMounted(() => { kernel = doMount() })

// 换比赛 / 换缓存槽 → 数据整体变了 → 重挂
watch(() => props.data, () => {
  kernel?.destroy()
  kernel = doMount()
})

// 命令：只认 seq 递增，避免重复派发同一个对象
watch(() => props.command?.seq, () => dispatch(props.command))

// HUD 开关是挂载期参数，切它需要重挂
watch(() => props.showHud, () => {
  kernel?.destroy()
  kernel = doMount()
})

onBeforeUnmount(() => { kernel?.destroy(); kernel = null })

defineExpose({
  advance: () => kernel?.advance(),
  reverse: () => kernel?.reverse(),
  begin: () => kernel?.begin(),
  getState: () => kernel?.getState(),
  getPlan: () => kernel?.getPlan(),
  getDebug: () => kernel?.getDebug(),
  /** 播放台用它在挂载后把持久化设置一次性套上去 */
  applySettings: (o: { showInfo?: boolean; showLegend?: boolean; speed?: number }) =>
    kernel?.applySettings(o),
})
</script>

<template>
  <div ref="rootRef" class="resolver-root" />
</template>

<style scoped>
/* 面板本身只负责占满容器；一切视觉都在 resolver.css（全局引入）。
   刻意不写 background/颜色 —— scoped 规则会带属性选择器，优先级高于
   全局样式表，会压掉内核写在挂载点上的 CSS 变量（--rb-*）。 */
.resolver-root {
  position: fixed;
  inset: 0;
  overflow: hidden;
}
</style>
