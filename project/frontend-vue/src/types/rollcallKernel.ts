/**
 * 滚榜内核的**对外类型契约**。
 *
 * 内核实现（components/rollcall/resolverKernel.ts）是逐字搬运的 JS 复刻代码，
 * 顶部有 @ts-nocheck —— 那会让它连自己的导出类型一起被屏蔽，所以契约单独
 * 放在这里，由 ResolverBoard.vue 等消费方引用。
 */
export interface ResolverKernelState {
  step: number
  total: number
  view: string
  auto: boolean
  speed: number
  /** 镜头当前聚焦的队/题（null = 还没开始）。回归脚本靠它判断焦点。 */
  cur: { team: string; problem: string } | null
}

export interface ResolverPlanStep {
  k: 'reveal' | 'row' | 'award'
  team: string
  problem?: string
  solved?: boolean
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
  }
  /** 开关颁奖停顿（会重算滚榜计划，步数随之变化） */
  setGiveAwards(on: boolean): void
  destroy(): void
}

export interface MountOptions {
  /** 显示内置 HUD 控制条。投屏时关掉，外层用自己的控制 UI。 */
  showHud?: boolean
  /**
   * 是否插入颁奖停顿。改动会重新生成滚榜计划（步数会变），
   * 所以它不是单纯的显示开关 —— 打开它会让 total 变大。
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
