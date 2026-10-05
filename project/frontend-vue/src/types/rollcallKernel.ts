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
  getState(): ResolverKernelState
  /** 预生成的滚榜计划（用于配置页预览步数 / 校验覆盖率） */
  getPlan(): ResolverPlanStep[]
  /** 调试信息：当前名次表 + 规则自检结果 */
  getDebug(): {
    order: Array<{ rank: number; id: string; solved: number; penalty: number }>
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
  /** 状态变化回调（已做节流，签名不变才触发） */
  onState?: (s: ResolverKernelState) => void
}

/** 内核 DOM 骨架 —— 原样搬运，文案改为运行时填充。 */
const RESOLVER_BODY_HTML = `<div id="stage">

  <!-- ============================ SCOREBOARD ====================== -->
  <div class="view on" id="board">
    <div id="head">
      <span id="hRank">Rank</span>
      <span id="hName">Name</span>
      <span id="hSolved">Solved</span>
      <span id="hTime">Time</span>
    </div>
    <div id="rows"><div id="rowsInner"></div></div>
    <div id="probhead"></div>
    <div id="ifbox"></div>
    <div id="legend">
      <div class="li"><i class="fts"></i><span>First to Solve</span></div>
      <div class="li"><i class="solved"></i><span>Solved Problem</span></div>
      <div class="li"><i class="failed"></i><span>Rejected Submission</span></div>
      <div class="li"><i class="pending"></i><span>Pending Submission</span></div>
      <div class="li"><i class="none">-</i><span>No Submission</span></div>
    </div>
  </div>

  <!-- ============================= SPLASH ========================= -->
  <div class="view" id="splash">
    <div class="wrap">
      <div id="spTitle"></div>
      <div id="spPending"></div>
      <div id="spBanner"></div>
      <div id="spCols">
        <div class="col">
          <div id="spTag">主办</div>
          <div class="names" id="spHost"></div>
        </div>
        <div class="col right">
          <div id="spTag">技术支持</div>
          <div class="names" id="spTech"></div>
        </div>
      </div>
    </div>
    <div id="spVer"></div>
  </div>

  <!-- ============================= AWARD ========================== -->
  <div class="view" id="award">
      <div id="awPhoto"><div id="awMonogram"></div></div>
      <div id="awPanel">
        <div id="awCite"></div>
        <div id="awName"></div>
        <div id="awMeta"><span id="awScore"></span><span id="awRegion"></span></div>
        <div id="awPeople"></div>
      </div>
      <div id="awMedals">
        <i class="g" id="mG"></i><i class="s" id="mS"></i><i class="b" id="mB"></i>
      </div>
    </div>

  <div id="msg"></div>
</div>

<div id="hud">
  <button id="bBegin">&#124;&#9664; Begin</button>
  <button id="bBack">&#9664; Reverse</button>
  <button id="bFwd">Advance &#9654;</button>
  <button id="bSplash">Splash</button>
  <button id="bAward">Award</button>
  <button id="bAuto">Auto</button>
  <button id="bInfo" aria-pressed="true">What-if box</button>
  <button id="bLegend" aria-pressed="true">Legend</button>
  <button id="bSpeed">Speed 1.0&#215;</button>
  <div class="st" id="stStep"></div>
  <div class="sp"></div>
  <div class="st">
    <kbd>Space</kbd>/<kbd>click</kbd> step &middot; <kbd>R</kbd> reverse &middot;
    <kbd>0</kbd> begin &middot; <kbd>I</kbd> box &middot; <kbd>H</kbd> hud
  </div>
</div>`

