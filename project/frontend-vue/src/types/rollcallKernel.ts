/**
 * 滚榜内核的**对外类型契约**。
 *
 * 业务模块使用严格类型；命令式渲染器仍有 @ts-nocheck。
 * 对外契约放在这里，由播放状态和 Vue 消费方共同使用。
 */
export type RollcallMedal = 'gold' | 'silver' | 'bronze'
export interface RollcallAnnouncement {
  id: string
  team: string
  kind: 'first' | 'medal'
  rank: number
  solved: number
  penalty: number
  medal: RollcallMedal | null
  problems: string[]
  organizationChampion?: string
}

export interface ResolverKernelState {
  step: number
  total: number
  view: string
  auto: boolean
  speed: number
  /** 镜头当前聚焦的队/题（null = 还没开始）。回归脚本靠它判断焦点。 */
  cur: { team: string; problem: string } | null
  currentRow?: number
  phase?: 'ready' | 'moving' | 'award' | 'complete'
  complete?: boolean
  counts?: { rows: number; reveals: number; awards: number }
}

export interface ResolverPlanStep {
  k: 'reveal' | 'row' | 'award'
  team: string
  problem?: string
  solved?: boolean
  id: string
  row: number
  fts?: boolean
  why?: 'first' | 'medal'
  result?: NonNullable<import('./rollcall').ProblemResult>
  announcement?: RollcallAnnouncement
}

export interface ResolverKernel {
  advance(): void
  reverse(): void
  begin(): void
  setAuto(on: boolean): void
  setView(v: 'splash' | 'board' | 'award'): void
  toggleInfo(): void
  toggleLegend(): void
  speedUp(): void
  speedDown(): void
  /**
   * 显式设置「图例 / what-if / 速度」。
   *
   * 与 toggle 系列、speedUp 系列的区别：那几个是**翻转/递进**语义（内部状态
   * 单向推导），只能用于「用户点了一下」。要把持久化下来的值套到重开的
   * 播放台上必须用这个 —— 用 toggle 的话重开一次就翻转一次，刷新两次
   * 又翻回去了。
   */
  applySettings(o: { showInfo?: boolean; showLegend?: boolean; speed?: number }): void
  getState(): ResolverKernelState
  /** 预生成的滚榜计划（用于配置页预览步数 / 校验覆盖率） */
  getPlan(): ResolverPlanStep[]
  /** 调试信息：当前名次表 + 规则自检结果 */
  getDebug(): {
    order: Array<{ rank: number; id: string; solved: number; penalty: number; lastSolve: number }>
    /** plan 末尾自检发现的漏揭晓数量（正常必须为 0） */
    planRevealGap: number
    planRevealMissing: string[]
    violation: null | { at: number; prev: unknown; cur: unknown }
    step: number
    planLength: number
    currentRow: number
    phase: 'ready' | 'moving' | 'award' | 'complete'
    complete: boolean
    finalized: string[]
    revealed: string[]
    announced: string[]
    scrollTarget: number
  }
  /** 公告开关只影响可见停顿，不改变业务游标和揭晓结果。 */
  setGiveAwards(on: boolean): void
  destroy(): void
}

export interface MountOptions {
  /** 显示内置 HUD 控制条。投屏时关掉，外层用自己的控制 UI。 */
  showHud?: boolean
  /**
   * 是否展示公告。完整业务计划保持不变，total 按可见停顿计算。
   */
  giveAwards?: boolean
  initialView?: 'splash' | 'board' | 'award'
  /**
   * 数据来源角标，显示在表头条 Name 右侧。投屏时观众需要知道屏幕上这份榜
   * 来自哪个槽位/哪场比赛 —— 40 支队同屏时队名本身不携带这个信息。
   */
  sourceLabel?: string
  /** 状态变化回调（已做节流，签名不变才触发） */
  onState?: (s: ResolverKernelState) => void
}
