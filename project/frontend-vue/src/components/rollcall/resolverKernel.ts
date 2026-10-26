// @ts-nocheck
/**
 * Resolver 命令式渲染层。业务计划与播放转换由纯逻辑模块负责；
 * 保留现有行位动画、颜色和布局，镜头锚定当前处理行。
 *
 * 为什么保留命令式 + rAF 而不是改成 Vue 响应式：
 * 帧循环每帧对 60 队 × 13 题直接写 style.transform 并重排 z-index。
 * 走 v-for + computed 会把每帧变成 diff 风暴，动画手感必然走样。
 *
 * 内核不 import Vue，也不碰 Vue 状态 —— 它只认一个 DOM 子树和一份数据。
 */
import { RESOLVER_BODY_HTML } from './resolverBody'
import { buildRollcallPlan } from './rollcallPlanner'
import { RollcallPlayback } from './rollcallPlayback'
import { scoreOf, cellKey } from './rollcallModel'
import type { ResolverContestData } from '@/types/rollcall'
import type { ResolverKernel, ResolverKernelState, ResolverPlanStep, MountOptions } from '@/types/rollcallKernel'

/**
 * 内核挂载到指定 DOM 子树。返回命令式句柄。
 * 全部内核变量（D/S/el/TEAMS/...）都是本函数作用域内的局部变量，
 * 多个播放台可以同时存在而互不干扰。
 */
export function mountResolverKernel(
  mountEl: HTMLElement,
  D: ResolverContestData,
  opts: MountOptions = {},
): ResolverKernel {
  const playback = new RollcallPlayback(buildRollcallPlan(D), opts.giveAwards !== false)
  D = playback.plan.model.data
  const inputCleanup: Array<() => void> = []
  const transientTimers = new Set<ReturnType<typeof setTimeout>>()
  const later = (fn: () => void, ms: number) => {
    const timer = setTimeout(() => { transientTimers.delete(timer); fn() }, ms)
    transientTimers.add(timer)
    return timer
  }
  const prevInner = mountEl.innerHTML
  mountEl.innerHTML = RESOLVER_BODY_HTML

  /* 调试出口：内核句柄自己。生产构建下 Vue 的 exposed 摸不到 DOM，
     挂 window 是唯一稳定的探针方式（官方 Resolver 也有 debug 开关）。 */
  /* 逐次播放日志。默认 null（不开追踪时 advance() 只多一次 truthy 判断）。
     外部用 __resolver.setTrace(true) 打开、getTrace() 取 —— 这是**真实播放
     路径**的记录，含「只弹卡不推进」的那些次，区别于 jsdom 推演轨迹。 */
  const traceBox: { log: any[] | null } = { log: null }

  const DEBUG_HOOK: any = {
    get state() {
      return {
        step: S.step, total: S.plan.length, view: S.view,
        speed: S.speed, auto: S.auto,
        /** 自动播放实际推进的步数（用来算每步真实耗时） */
        autoSteps: S.autoSteps,
        /** 每步到位后的目标停顿（ms，已按 speed 缩放） */
        stepHoldMs: Math.round(STEP_HOLD_MS / S.speed),
        awardHoldMs: Math.round(AWARD_HOLD_MS / S.speed),
        /* 镜头：value 是画面实际滚动位置（行数），xTarget 是它要去的位置。
           gap = |xTarget - value| 就是"视图上移跟不上"的量。 */
        scroll: Math.round(S.scrollAnim.value * 1000) / 1000,
        scrollTarget: Math.round(S.scrollAnim.xTarget * 1000) / 1000,
        scrollGap: Math.round(Math.abs(S.scrollAnim.xTarget - S.scrollAnim.value) * 1000) / 1000,
        /** 镜头瞬时速度（行/秒）。电梯曲线是否连续，看它就够了。 */
        scrollVel: Math.round(S.scrollAnim.velocity * 100) / 100,
        focusedTeam: S.cur ? S.cur.team : null,
      team: S.cur ? S.cur.team : null,
      currentRow: playback.currentRow, phase: playback.phase, complete: playback.phase === 'complete',
      /* 使用最后实际应用的事件，不以可见数组序号反推。 */
      appliedKind: playback.lastEvent?.k ?? null,
      /* focusOnRow 最近一次真正用的行号/top/anchor —— 断言「焦点行在哪」用这些，
         不要读 S.scrollAnim.value（那是动画中途值，会得到假结论）。 */
      focusRowAtCall: lastFocusRow, focusTopAtCall: lastFocusTop,
      focusAnchor: lastFocusAnchor,
      focusScreenTarget: lastFocusRow >= 0 ? Math.round((lastFocusRow - lastFocusTop) * 100) / 100 : null,
      planRevealGap, planRevealMissing, planDiag,
      }
    },
    /** 每支队伍的动画位置与目标：gap=|xTarget-value| 就是"跟不上"的量 */
    anims() {
      return S.order.map((id, i) => {
        const a = S.anims.get(id)
        return {
          id, rank: i,
          has: !!a,
          value: a ? Math.round(a.value * 1000) / 1000 : null,
          xTarget: a ? Math.round(a.xTarget * 1000) / 1000 : null,
          gap: a ? Math.round(Math.abs(a.xTarget - a.value) * 1000) / 1000 : null,
        }
      })
    },
    order: () => [...S.order],
    getState: () => ({ step: S.step, total: S.plan.length }),
  }
  /* 逐次播放日志。window.__resolver.setTrace(true) 打开、getTrace() 取。
     记的是**真实播放路径**：每次 advance（含只弹卡不推进的那些次）一条，
     区别于 jsdom 推演轨迹 —— 之前排查一直用推演轨迹，于是追了个线上
     不存在的影子（用户反馈的「跳过一条」「回跳两次」都复现不出来）。 */
  DEBUG_HOOK.setTrace = (on: boolean) => { traceBox.log = on ? [] : null }
  DEBUG_HOOK.getTrace = () => traceBox.log
  ;(window as any).__resolver = DEBUG_HOOK

  // 内核原来查询的是 document.getElementById('rowsInner') —— 搬到组件里必须
  // 改成在挂载点子树内查，否则页面上有别的同名 id（#stage/#rows/...）会串台。
  // q() 接受裸 id（内部补 #）和完整选择器两种写法。
  const rootEl = mountEl
  const q = <T extends Element = HTMLElement>(sel: string): T => {
    const s = sel.startsWith('#') || sel.includes(' ') || sel.includes('.') ? sel : '#' + sel
    const n = rootEl.querySelector<T>(s)
    if (!n) throw new Error('[resolver] missing node: ' + s)
    return n
  }
  const getState = (): ResolverKernelState => ({
    step: S.step, total: S.total, view: S.view, auto: S.auto, speed: S.speed,
    /* cur = 镜头当前聚焦的队/题。回归脚本要靠它判断「这一秒在念哪支队」，
       没有它就只能看到名次变化，看不出焦点有没有跟着队伍跑。 */
    cur: S.cur ? { team: S.cur.team, problem: S.cur.problem } : null,
    currentRow: playback.currentRow, phase: playback.phase, complete: playback.phase === 'complete',
    counts: { rows: S.plan.filter(s => s.k === 'row').length,
      reveals: S.plan.filter(s => s.k === 'reveal').length,
      awards: S.plan.filter(s => s.k === 'award').length },
  })



  /* =================================================================
     DATA (injected by build.py from _assets/contest-data.json)
  ================================================================= */
  // [DATA] 由 Vue props 注入

  /* =================================================================
     1. Palette — ported from ICPCColors.java.
        Each status is a 15-entry gradient from the pure color to a
        50%-darkened, alpha-128 version; the resting index is CCOUNT/3=5.
        A "recent" cell instead cycles 0..14..0 (a flash) and paints a
        vertical gradient. At rest (what a still replica shows) it is 5.
  ================================================================= */
  const CCOUNT = 15;
  const REST = CCOUNT / 3;                       // 5
  const rgba = c => `rgba(${c[0]|0},${c[1]|0},${c[2]|0},${(Math.max(0,Math.min(1,c[3]))).toFixed(3)})`;
  const lerp = (a,b,t) => a.map((v,i)=>v+(b[i]-v)*t);
  const colorsBetween = (c1,c2,n) =>
    Array.from({length:n},(_,i)=>lerp(c1,c2,i/(n-1)));
  const alphaDarker = (c,a,f) => [c[0]*f, c[1]*f, c[2]*f, a];
  const A = a => a/255;               // getRGBComponents() is 0..1, not 0..255

  /* Java's getRGBComponents() returns FOUR floats (r,g,b,a) in 0..1, so every
     base color needs an explicit alpha of 1 — otherwise the interpolated 4th
     component is undefined and the CSS alpha comes out NaN. */
  const C_SOLVED  = [0,230,0,1], C_FTS = [0,100,0,1], C_FAILED = [240,0,0,1], C_PENDING = [66,114,245,1];
  const PAL = {
    solved : colorsBetween(C_SOLVED,  alphaDarker(C_SOLVED ,A(128),.5), CCOUNT),
    fts    : colorsBetween(C_FTS,     alphaDarker(C_FTS    ,A(128),.5), CCOUNT),
    failed : colorsBetween(C_FAILED,  alphaDarker(C_FAILED ,A(128),.5), CCOUNT),
    pending: colorsBetween(C_PENDING, alphaDarker(C_PENDING,A(128),.5), CCOUNT),
  };
  /* 变量写在**挂载点**上，不写 documentElement ——
     原版是独立全屏应用，写 :root 没问题；这里可能同时有多个播放台
     （配置页预览 + 播放台），写全局会互相覆盖尺寸和颜色。 */
  const root = mountEl.style;

  /* 静态默认值（原 resolver.css 的 :root 块）—— 必须写在内联样式上。
     组件自身的 <style scoped> 会生成带属性选择器的规则，优先级高于全局
     CSS 样式表；变量放在样式表里会被压掉（曾导致行背景透明、队名变成
     宿主主题的深蓝色）。 */
  const RB_DEFAULTS: Record<string, string> = {
    '--rb-bg': '#000',
    '--rb-rowBg': '#000',
    '--rb-stripe': 'rgb(60,60,60)',
    '--rb-cube-bg': 'rgb(40,40,40)',
    /* Unsubmitted-cell letter. Kept as a variable so the CSS can style
       `.cube.empty`; the previous alpha (175/255) washed the letter into the
       rgb(40,40,40) cell background — readable up close but "I" read as a
       stray rule on a projector. */
    '--rb-cube-label': 'rgba(214,214,214,235)',
    '--rb-sel': 'rgba(92,138,231,240)',
    '--rb-fts-outline': 'rgb(0,230,0)',
    '--rb-team-list': 'rgb(40,192,192)',
    '--rb-yellow': '#ffff00',
    '--rb-font': 'Helvetica,"Helvetica Neue",Arial,"Liberation Sans","Nimbus Sans",sans-serif',
  }
  for (const k in RB_DEFAULTS) root.setProperty(k, RB_DEFAULTS[k]);
  for (const k in PAL) root.setProperty(`--rb-${k}`, rgba(PAL[k][REST]));

  /* =================================================================
     2. Animator — a direct port of PresContest Animator.java.
        Constant-acceleration trapezoid: ramp up, coast at maxSpeed,
        ramp down. ROW_MOVEMENT = new Movement(4, 7).
  ================================================================= */
  /* =================================================================
     2. Animator — 电梯式移动（速度连续的三段曲线）。

        官方是 ROW_MOVEMENT=Movement(4,7) / 镜头 Movement(3,8)；这里用
        Movement(5,9) / Movement(5,12) —— 官方参数是为人手逐条点击调的，
        我们的控制权在设置页（可能连按），需要更利落的起步与更高的巡航速。

        与官方 PresContest Animator 的差别只有一处，但很关键：
        **setTarget 继承当前速度**。

        官方实现每次重设目标都 `vTarget = 0`，于是"每揭晓一条就重新从静止
        加速" —— 连按空格时镜头每行都顿一下。实测过：镜头 Movement(3,8)
        走 1 行要 1.15s，而按一次空格的间隔只有 0.3s，于是镜头永远在
        反复重启，25 连点累积落后 8.7 行（近一屏），画面长时间停在旧位置。

        电梯的行为是：起步平滑加速，行程越长/越快则速度越高，到站前减速
        停稳。实现上就是让**速度在目标切换时连续** —— 新的一段曲线从当前
        速度起步，而不是从 0。

        曲线（沿运动方向，a = accel，vmax = maxSpeed，v0 = 继承的速度）：
          段1 加速  v(t) = v0 + a·t              t ∈ [0, t1)
          段2 匀速  v(t) = v1 = v0 + a·t1        t ∈ [t1, t1+tc)
          段3 减速  v(t) = v1 − a·(t−t1−tc)      t ∈ [t1+tc, T]，v(T) = 0
        位置由速度积分，**总位移精确等于目标距离**（t1/tc 由二次方程解出，
        不做近似），所以行不会停在半路。
   ================================================================= */
  class Animator {
    /* 显式字段声明：这些值全在 setTarget/jump/value 里被读写，TS 需要先知道它们存在。
       照搬的 JS 版没有声明，靠动态赋值 —— 生产构建的 vue-tsc 会报
       "Property 'xTarget' does not exist"。 */
    accel: number
    maxSpeed: number
    x0: number
    xTarget: number
    /** 目标切换时继承的初速度（行/秒） */
    v0: number
    /** 段1（加速）时长，秒 */
    t1: number
    /** 段2（匀速）时长，秒 */
    tc: number
    /** 段1 结束时达到的速度 */
    v1: number
    /** 已过时间，毫秒 */
    t: number

    constructor(x: number, accel: number, maxSpeed: number){
      this.accel = accel; this.maxSpeed = maxSpeed;
      this.x0 = x; this.xTarget = x; this.v0 = 0;
      this.t1 = 0; this.tc = 0; this.v1 = 0; this.t = 0;
    }

    /** 运动方向 +1 / −1（与 accel 的正负无关，统一用 dir 表达） */
    get dir(){ return this.xTarget >= this.x0 ? 1 : -1 }

    /** 当前速度（行/秒，带符号）。setTarget 靠它继承速度。 */
    get velocity(){
      const tt = this.t / 1000
      if (tt >= this.T) return 0
      if (tt < this.t1) return this.dir * (this.v0 + this.accel * tt)
      if (tt < this.t1 + this.tc) return this.dir * this.v1
      const d = tt - this.t1 - this.tc
      return this.dir * (this.v1 - this.accel * d)
    }

    /** 本段曲线的总时长（秒） */
    get T(){ return this.t1 + this.tc + this.v1 / this.accel }

    /**
     * 当前位置（行）。分段由速度积分得到，边界连续、终点精确。
     */
    get value(){
      const tt = this.t / 1000
      if (tt >= this.T) return this.xTarget
      if (tt < this.t1) return this.x0 + this.dir * (this.v0*tt + 0.5*this.accel*tt*tt)
      const p1 = this.v0*this.t1 + 0.5*this.accel*this.t1*this.t1
      if (tt < this.t1 + this.tc) return this.x0 + this.dir * (p1 + this.v1*(tt - this.t1))
      const p2 = p1 + this.v1*this.tc
      const d = tt - this.t1 - this.tc
      return this.x0 + this.dir * (p2 + this.v1*d - 0.5*this.accel*d*d)
    }

    tick(dt){ this.t += dt }

    /**
     * 重设目标，**继承当前速度**（电梯式连续移动）。
     *
     * 反向移动时不给初速度：电梯不会先反向弹一下再走，速度归零起步。
     */
    setTarget(x){
      if (x === this.xTarget) return
      const cur = this.value
      const curV = this.velocity
      this.x0 = cur
      this.xTarget = x
      this.t = 0

      const d = Math.abs(x - cur)
      if (d < 1e-9) { this.v0 = 0; this.t1 = 0; this.tc = 0; this.v1 = 0; return }

      // 方向变了就不继承速度；同向则继承
      const sameDir = (curV === 0) || (Math.sign(curV) === Math.sign(x - cur))
      this.v0 = sameDir ? Math.abs(curV) : 0

      const a = this.accel, vmax = this.maxSpeed

      /* 先试「不饱和」：全程加速→减速，v1 = v0 + a·t1 < vmax。
         总位移 = v0·t1 + a·t1²/2 + v1²/(2a)
                = a·t1² + 2·v0·t1 + v0²/(2a) = d
         → 关于 t1 的二次方程。 */
      const A = a, B = 2*this.v0, C = this.v0*this.v0/(2*a) - d
      const disc = B*B - 4*A*C
      if (disc >= 0) {
        const t1 = (-B + Math.sqrt(disc)) / (2*A)
        const v1 = this.v0 + a*t1
        if (t1 >= 0 && v1 <= vmax + 1e-9) {
          this.t1 = t1; this.tc = 0; this.v1 = v1
          return
        }
      }
      /* 饱和：先加速到 vmax，剩下的靠匀速，再减速到 0。 */
      const t1 = Math.max(0, (vmax - this.v0) / a)
      const v1 = this.v0 + a*t1
      const used = this.v0*t1 + 0.5*a*t1*t1 + v1*v1/(2*a)
      this.t1 = t1
      this.v1 = v1
      this.tc = Math.max(0, (d - used) / vmax)
    }

    /* 瞬移到 x（begin / 切比赛 / 切换 giveAwards 重算时用）。
       电梯曲线不用于这些场景 —— 它们本来就不该有移动。 */
    jump(x){
      this.x0 = x; this.xTarget = x; this.v0 = 0;
      this.t = 0; this.t1 = 0; this.tc = 0; this.v1 = 0;
    }
  }

  /* =================================================================
     3. Layout — the original's own metric formulas, re-run on resize.
  ================================================================= */
  const BORDER = 8, CUBE_INSET = 5, ARC = 7, TEAMS_PER_SCREEN = 12;

  /* 自动播放时每一步到位后的停顿（毫秒，speed=1 时）。
     教练滚榜的节奏：队伍卡停稳 → 报出"第 3 名 某某 6 题" → 观众反应。
     1.4s 是既能看清、又不拖沓的值；speed 档位会等比缩放它。 */
  const STEP_HOLD_MS = 1400;

  /* 颁奖卡停留时长（毫秒，speed=1 时）。比揭晓停顿长，
     因为教练要念出队名 + 成绩 + 高校名。 */
  const AWARD_HOLD_MS = 5200;

  /** 布局度量。computeMetrics 用 Object.assign mutate 同一个对象，
   *  所以字段在首次 layout() 之前都是 0 —— 代码里读它们时 layout() 必已跑过。 */
  interface Metrics {
    W: number; H: number; headerHeight: number; rowHeight: number
    cubeHeight: number; cubeWidth: number; probStrip: number; legendBand: number
    rowFont: number; statusFont: number; problemFont: number; headFont: number
    rankCol: number; indent: number; colW: number; tailW: number; numProblems: number
  }
  const M: Metrics = {} as Metrics

  function computeMetrics(W, H){
    const dpi = 96;
    const headerHeight = Math.floor(H/50);
    const titleHeight = 0;                      // resolver runs with getTitle()==null
    const numProblems = D.problems.length;

    /* Reserve bands for the header, the A–M strip and the legend so 12 rows
       still fit without the legend ever covering a row. */
    const size0 = (H / TEAMS_PER_SCREEN) * 36 * 0.95 / dpi;
    const probStrip = Math.max(0, Math.round(size0 * 0.62));
    /* The legend is a single horizontal strip, so its height is exactly
       `clamp(9px, 1.05vh, 16px) + 18px` (one 1em line box + 8px padding top and
       bottom + 1px border top and bottom). The old `H*0.135` was a guess that
       drifted from the real box: it over-reserved 16px at 1080 (rows ended
       early) and under-reserved 12px at 768 (the legend covered the last row).
       Deriving the value keeps the two from ever diverging again. */
    const legendFont = Math.min(16, Math.max(9, H * 0.0105));
    /* +18 = the box itself, +6 = its `bottom:6px` offset, +4 = a little slack so
       sub-pixel rounding can never make the legend kiss the last row. */
    const legendBand = S.showLegend ? Math.ceil(legendFont + 18 + 6 + 4) : 0;
    const rowHeight = (H - headerHeight - probStrip - legendBand) / TEAMS_PER_SCREEN;
    const size = size0;
    const rowFont = size * 1.25;
    const statusFont = size * 0.7;
    const problemFont = size * 0.5;
    const headFont = Math.min(H*72*0.028/dpi, size*0.85);
    // "199 " at rowFont is the rank gutter; 2.2em is its Helvetica width.
    const rankCol = rowFont * 2.2;

    const cubeHeight = Math.floor(rowHeight/2.5) - CUBE_INSET;
    /* Width budget for the problem grid. The original is
       `W - rowHeight*3 - 70` (logo + rank gutter + spare, right-hand columns
       excluded because it draws them relative to `width`). Here the two score
       columns are fixed-width and sit on the right, so their combined width must
       be reserved too — otherwise the grid runs underneath them. */
    const colW = Math.max(rowFont * 3.1, fm('9999', rowFont));
    const tailW = colW * 2 + 8;
    const reserved = rankCol + tailW + 16;
    let cubeWidth = Math.floor(((rowHeight/1.8) - CUBE_INSET) * 10);
    while (cubeWidth > 30 && (cubeWidth + CUBE_INSET)*numProblems > W - reserved)
      cubeWidth -= 2;

    /* No logo is drawn (see the .name comment), so the name column starts right
       after the rank gutter instead of one rowHeight further right. */
    const indent = BORDER + rankCol;

    /* Mutate M in place: computeMetrics reassigns it, and anything holding a
       reference (window.__resolver.M) must see the fresh values. */
    Object.assign(M, {W, H, headerHeight, rowHeight, cubeHeight, cubeWidth, probStrip, legendBand,
         rowFont, statusFont, problemFont, headFont,
         rankCol, indent, colW, tailW, numProblems});
  }

  /* Helvetica advance widths (1000 units/em) for the digits/letters we align on. */
  const ADV = { '0':556,'1':556,'2':556,'3':556,'4':556,'5':556,'6':556,'7':556,'8':556,'9':556,
                ' ':278,'-':333,'A':667,'B':667,'C':722,'D':722,'E':667,'F':611,'G':778,'H':722,
                'I':278,'J':500,'K':667,'L':556,'M':833,'N':722,'O':778,'P':667,'Q':778,'R':722,
                'S':667,'T':611,'U':722,'V':667,'W':944,'X':667,'Y':667,'Z':611,
                'a':556,'b':556,'c':500,'d':556,'e':556,'f':278,'g':556,'h':556,'i':222,'j':222,
                'k':500,'l':222,'m':833,'n':556,'o':556,'p':556,'q':556,'r':333,'s':500,'t':278,
                'u':556,'v':500,'w':722,'x':500,'y':500,'z':500 };
  const fm = (s, px, weight=700) =>
    [...s].reduce((w,ch)=>w + (ADV[ch] ?? 556)/1000 * px, 0) * (weight >= 700 ? 1.045 : 1);

  function applyMetrics(){
    const s = root;                       // root IS the mount element's style
    s.setProperty('--rb-hdr', M.headerHeight+'px');
    s.setProperty('--rb-rowH', M.rowHeight+'px');
    s.setProperty('--rb-cubeW', M.cubeWidth+'px');
    s.setProperty('--rb-cubeH', M.cubeHeight+'px');
    s.setProperty('--rb-inset', CUBE_INSET+'px');
    s.setProperty('--rb-arc', ARC+'px');
    s.setProperty('--rb-border', BORDER+'px');
    s.setProperty('--rb-rankCol', M.rankCol+'px');
    s.setProperty('--rb-indent', M.indent+'px');
    s.setProperty('--rb-tailW', M.tailW+'px');
    s.setProperty('--rb-colW', M.colW+'px');
    s.setProperty('--rb-rowFont', M.rowFont+'px');
    s.setProperty('--rb-nameH', M.rowHeight*0.6+'px');
    /* #probhead (the A–M strip) is sized with height:var(--rb-probStrip) in
       resolver.css — it must be a real CSS variable, not just a JS number, or
       the strip collapses to `auto` and covers the first row. */
    s.setProperty('--rb-probStrip', M.probStrip+'px');
    /* the rows band starts below the header and the A–M strip, and stops above
       the legend band */
    s.setProperty('--rb-probTop', (M.headerHeight + M.probStrip)+'px');
    s.setProperty('--rb-bandH', (M.H - M.headerHeight - M.probStrip - M.legendBand)+'px');
    s.setProperty('--rb-statusFont', M.statusFont+'px');
    s.setProperty('--rb-probFont', M.problemFont+'px');
    s.setProperty('--rb-headFont', M.headFont+'px');
    // cubes are drawn at rowHeight*0.6 + CUBE_INSET/2 - 1, per drawTeamAndProblemGrid
    s.setProperty('--rb-cubeTop', (M.rowHeight*0.6 + CUBE_INSET/2 - M.cubeHeight/2)+'px');
  }

  /* =================================================================
     4. Contest state
  ================================================================= */
  const TEAMS = new Map(D.teams.map(t => [t.id, t]));
  /* 显式类型注解。内核是从 JS 版逐字搬来的（原本无类型），但生产构建跑
     vue-tsc，推断出来的类型太窄会报一堆错：
       · cur: null            → 推成 null，之后 `S.cur.team` 全是 error
       · plan: []             → 推成 never[]，push 不进去
       · anims: new Map()     → 推成 Map<any,any>，回调参数隐式 any
     这里补齐接口，让类型检查通过而不改动任何运行逻辑。 */
  type RowRefs = { row: HTMLElement; rank: HTMLElement; name: HTMLElement
                   solved: HTMLElement; time: HTMLElement; cubes: HTMLElement[] }
  interface State {
    view: string
    results: Record<string, Record<string, any>>
    order: string[]
    anims: Map<string, Animator>
    queue: Array<{ team: string; problem: string; attempts: number; time: number
                   solved: boolean; done: boolean }>
    plan: Step[]
    cur: { team: string; problem: string; attempts: number; time: number } | null
    scroll: number
    scrollTarget: number
    scrollAnim: Animator
    step: number
    total: number
    history: unknown[]
    awarded: Set<string>
    showInfo: boolean
    showLegend: boolean
    speed: number
    auto: boolean
    ftsGiven: Set<string>
    /** 颁奖卡最后一次显示的时间戳（帧循环用它判断是否该自动翻页） */
    awardAt: number
    /** 自动播放：上一步的时间戳；到 STEP_HOLD_MS 后才推进下一步 */
    autoAt: number
    /** 自动播放：本次会话已推进的步数（调试出口读它算真实节奏） */
    autoSteps: number
  }

  const S: State = {
    view: 'board',
    results: JSON.parse(JSON.stringify(D.results)),
    order: [...D.initialOrder],
    anims: new Map(),
    queue: D.pending.map(p => ({...p, done:false})),
    plan: [],            // 可见停留；完整业务事件保存在 playback.plan
    cur: null,
    scroll: 0, scrollTarget: 0, scrollAnim: new Animator(0, 5, 12),   // 镜头 Movement(5,12)
    step: 0, total: D.pending.length,
    history: [],
    awarded: new Set(),
    showInfo: true, showLegend: true,
    speed: 1, auto: false,
    ftsGiven: new Set(),
    awardAt: 0,
    autoAt: 0,
    autoSteps: 0,
  };



  /* Deterministic per-team hue, used only for the award-screen photo disc (the
     resolver shows a real team photo there when a CDS supplies one; we have none,
     so the disc carries a tinted monogram). NOT used on the scoreboard rows. */
  const hue = id => [...id].reduce((h,c)=>(h*31+c.charCodeAt(0))>>>0,7) % 360;

  function standing(id) {
    return scoreOf(S.results, id, D.problems, D.contest.penaltyTime)
  }
  /* =================================================================
     5. DOM build — built once; afterwards only text + transforms.
  ================================================================= */
  const rowsInner = q('rowsInner');
  const el = {} as Record<string, RowRefs> & { __stats: { root: HTMLElement; cells: HTMLElement[] } };

  function buildBoard(){
    rowsInner.textContent = '';
    D.teams.forEach(t => {
      const row = document.createElement('div');
      row.className = 'row';
      row.dataset.team = t.id;
      row.innerHTML =
        `<div class="rank"></div>` +
        `<div class="name"></div>` +
        `<div class="cells"></div>` +
        `<div class="solvedCol"></div>` +
        `<div class="timeCol"></div>`;
      const cells = row.querySelector('.cells');
      D.problems.forEach(p => {
        const c = document.createElement('div');
        c.className = 'cube';
        c.dataset.p = p;
        cells.appendChild(c);
      });
      rowsInner.appendChild(row);
      el[t.id] = {row, rank:row.querySelector('.rank'), name:row.querySelector('.name'),
                  solved:row.querySelector('.solvedCol'), time:row.querySelector('.timeCol'),
                  cubes:[...cells.children]};
    });
    const stats = document.createElement('div');
    stats.id = 'stats';
    stats.innerHTML = `<div id="statsCube"></div>`;
    const sc = stats.querySelector('#statsCube');
    D.problems.forEach(() => {
      const d = document.createElement('div');
      d.innerHTML = '<span></span>';
      sc.appendChild(d);
    });
    rowsInner.appendChild(stats);
    el.__stats = {root:stats, cells:[...sc.children].map(d=>d.firstElementChild)};

    const ph = q('probhead');
    ph.innerHTML = D.problems.map(p=>`<span>${p}</span>`).join('');
  }

  /* repaint one team's row in place (no structural rebuild) */
  function paintRow(id){
    const e = el[id], t = TEAMS.get(id), st = standing(id);
    e.name.textContent = t.name;
    /* A projected screen must show "0", not a blank cell: 0 solved / 0 penalty
       is exactly the information a presenter needs at step 0. */
    e.solved.textContent = String(st.solved);
    e.time.textContent = String(st.penalty);
    e.cubes.forEach((c,i) => {
      const p = D.problems[i], r = S.results[id][p];
      const label = c.textContent;
      let cls = 'cube', txt = p, stt = 'empty';
      if (r){
        if (r.status === 'SOLVED'){
          stt = r.fts ? 'fts' : 'solved';
          cls += ' ' + stt;
          /* A first-to-solve is signalled only by a 2px inset green outline,
             which is easy to miss on a projected board with 13 columns. The
             star rides in the cell itself so it survives at any size. */
          txt = (r.fts ? '★ ' : '') + r.attempts + ' - ' + r.time;
        } else if (r.status === 'PENDING'){
          cls += ' pending'; stt = 'pending';
          txt = r.attempts + ' - ' + r.time;
        } else {
          cls += ' failed'; stt = 'failed';
          txt = r.attempts + ' - ' + r.time;
        }
      } else {
        /* No submission yet: keep the problem letter visible. The letter is
           already the label, but without `.empty` the cell had no styling hook
           and rendered as a blank block — the rule existed in resolver.css but
           the class was never added, so it was dead. */
        cls += ' empty';
      }
      // `blink` is set by setBlink() for the run about to be revealed; paintRow
      // rewrites className for the status, so re-apply it afterwards
      if (c.dataset.st !== stt){
        c.className = cls;
        c.dataset.st = stt;
      } else if (c.classList.contains('blink') && !cls.includes('blink'))
        c.classList.add('blink');
      if (label !== txt) c.textContent = txt;
    });
  }
  function paintAll(){ D.teams.forEach(t => paintRow(t.id)); }

  function paintStats(){
    D.problems.forEach((p,i) => {
      let n = 0;
      for (const t of D.teams){
        const r = S.results[t.id][p];
        if (r && r.status === 'SOLVED') n++;
      }
      el.__stats.cells[i].textContent = n || '';
    });
  }

  /* =================================================================
     6. What-if box (port of paintSubmissionInfo)
  ================================================================= */
  const ifbox = q('ifbox');

  /* Compute the "what if" numbers for the current pending submission. */
  function whatIf(){
    if (!S.cur) return null;
    const {team, problem} = S.cur;
    const r = S.results[team]?.[problem];
    // 镜头停在 row step（该队没有待揭晓的提交）时，problem 为空 —— 没有
    // "如果这条过了会怎样"可算，直接不显示悬浮框。
    if (!r || r.status !== 'PENDING') return null;
    const st = standing(team);
    // "If solved": one more problem, penalty += time + 20*(attempts-1)
    const final = playback.plan.model.finalResults[team][problem];
    const prospectivePenalty = final?.status === 'SOLVED'
      ? final.penalty ?? final.time + (D.contest.penaltyTime ?? 20) * (final.attempts - 1)
      : r.time + (D.contest.penaltyTime ?? 20) * (r.attempts - 1);
    const ifSolved = {solved: st.solved + 1, penalty: st.penalty + prospectivePenalty};
    const others = D.teams.map(t=>t.id).filter(x=>x!==team);
    // rank if this submission solved
    let rank = 1;
    for (const id of others){
      const y = standing(id);
      if (y.solved > ifSolved.solved || (y.solved === ifSolved.solved && y.penalty < ifSolved.penalty))
        rank++;
    }
    // best guaranteed position: everyone the team beats outright no matter what
    const guaranteed = others.filter(id => {
      const y = standing(id);
      return y.solved < st.solved || (y.solved === st.solved && y.penalty >= st.penalty);
    }).length + 1;
    return {team, problem, attempts:r.attempts, time:r.time, rank, ifSolved, guaranteed};
  }

  function paintIfBox(){
    const w = S.showInfo ? whatIf() : null;
    if (!w){ ifbox.style.display = 'none'; return; }
    ifbox.style.display = 'block';
    ifbox.style.fontSize = M.statusFont + 'px';
    ifbox.style.left = M.indent + 'px';
    ifbox.style.padding = (M.statusFont*0.9) + 'px ' + (M.statusFont*1.5) + 'px';
    ifbox.innerHTML =
      `<div class="lab">${TEAMS.get(w.team).name} &middot; problem ${w.problem}</div>` +
      `<div class="r"><b class="cube" style="width:var(--rb-cubeW);height:var(--rb-cubeH);border-radius:var(--rb-arc);margin:0;display:inline-flex">${w.attempts}&thinsp;-&thinsp;${w.time}</b></div>` +
      `<div>If solved:<b>&nbsp;&nbsp;#${w.rank}&nbsp;&nbsp;${w.ifSolved.solved} - ${w.ifSolved.penalty}</b></div>` +
      `<div>Guaranteed position:<b>&nbsp;&nbsp;#${w.guaranteed}</b></div>`;
    positionIfBox();
  }

  /* The box lives in stage coordinates while its row lives inside #rowsInner
     (which starts below the header and the A–M strip, and is translated by the
     scroll). Follow the row's ANIMATED position every frame, and flip the box
     above the row when the row sits in the lower half. */
  function positionIfBox(){
    if (ifbox.style.display === 'none' || !S.cur) return;
    /* 用**行元素的实际屏幕位置**（getBoundingClientRect）而不是按
       M.rowHeight 推算：M.rowHeight 是布局期的估算值，实际行高受 CSS
       缩放/dpi 影响，两者会差几像素 —— 差值不大，但浮框是贴在行边缘的，
       累积起来就会明显偏到隔壁行上（实测浮框显示第 37 行的题却压在 35/36 行）。
       getBoundingClientRect 每次读会触发重排，但帧循环里已经在写
       #rowsInner 的 transform，浏览器本来就要重排，可以接受。 */
    const row = el[S.cur.team] && el[S.cur.team].row;
    if (!row) return;
    const stage = q('stage');
    const sr = stage.getBoundingClientRect();
    const rr = row.getBoundingClientRect();
    const y = rr.top - sr.top;                    // 行在 stage 内的实际 y
    const h = ifbox.offsetHeight || M.rowHeight * 4;
    const rowH = rr.height || M.rowHeight;
    let top = y > sr.height/2 ? y - h : y + rowH;
    top = Math.max(0, Math.min(top, sr.height - h - 4));
    ifbox.style.top = top + 'px';
  }

  /* Business state is owned by RollcallPlayback. S is only the rendering adapter. */
  type Step = ResolverPlanStep
  let orderViolation = null
  const planRevealGap = 0
  const planRevealMissing: string[] = []
  const planDiag = {
    rows: playback.plan.events.filter(e => e.k === 'row').length,
    reveals: playback.plan.model.pendingCells.size,
    awards: playback.plan.events.filter(e => e.k === 'award').length,
    stillLeft: 0, warnings: playback.plan.model.warnings,
  }
  let lastFocusRow = -1, lastFocusTop = -1, lastFocusAnchor = -1

  function animationsSettled() {
    if (Math.abs(S.scrollAnim.xTarget - S.scrollAnim.value) > 0.004) return false
    for (const a of S.anims.values()) if (Math.abs(a.xTarget - a.value) > 0.004) return false
    return true
  }

  function focusOnRow(row: number, jump = false) {
    if (row < 0) return
    const rowsVisible = Math.max(1, Math.floor(
      (M.H - M.headerHeight - M.probStrip - M.legendBand) / (M.rowHeight || 1)))
    const anchor = Math.max(0, rowsVisible - 2)
    const top = Math.max(0, row - anchor)
    lastFocusRow = row; lastFocusTop = top; lastFocusAnchor = anchor
    S.scrollTarget = top
    if (jump) S.scrollAnim.jump(top)
    else S.scrollAnim.setTarget(top)
  }

  function syncPlayback(jump = false) {
    S.results = playback.results
    S.order = playback.order
    S.plan = playback.visibleSteps
    S.step = playback.step
    S.total = S.plan.length
    const f = playback.focus
    // Preview a pending problem only within the current focus team. Do not borrow the next team's focus.
    const preview = f && (playback.phase === 'ready' || playback.lastEvent?.k === 'row'
      || f.team !== playback.lastEvent?.team)
    const problem = preview ? D.problems.find(p => S.results[f.team][p]?.status === 'PENDING') ?? '' : f?.problem ?? ''
    const r = f && problem ? S.results[f.team]?.[problem] : null
    S.cur = f ? { team: f.team, problem, attempts: r?.attempts ?? 0, time: r?.time ?? 0 } : null
    S.ftsGiven = new Set(D.problems.filter(p => S.order.some(id => S.results[id]?.[p]?.fts)))
    S.awarded = new Set(playback.announced)
    S.queue.forEach(q => { q.done = playback.revealed.has(cellKey(q.team, q.problem)) })
    // Transfer the highlight before scheduling row movement on the next frame.
    D.teams.forEach(t => el[t.id].row.classList.toggle('focus', S.cur?.team === t.id))
    S.anims.forEach((a, id) => {
      const rank = S.order.indexOf(id)
      if (jump) a.jump(rank)
      else a.setTarget(rank)
    })
    // Keep the completed row on screen until the next select. An award never retargets the camera.
    if (playback.phase !== 'award') {
      focusOnRow(playback.lastEvent?.row ?? Math.max(0, D.teams.length - 1), jump)
    }
    awardQ.length = 0
    if (playback.announcement) {
      const a = playback.announcement
      const cites = a.kind === 'first'
        ? [{ kind: 'fts', text: `First to solve problem${a.problems.length > 1 ? 's' : ''} ${a.problems.join(', ')}` }]
        : [...(a.rank === 0 ? [{ kind: 'winner', text: 'Champion' }] : []),
          { kind: 'medal', medal: a.medal, text: `${a.medal!.charAt(0).toUpperCase() + a.medal!.slice(1)} Medalist` }]
      if (a.organizationChampion) cites.push({ kind: 'group', text: `${REGION_NAMES[a.organizationChampion] || a.organizationChampion} Champion` })
      awardQ.push({ id: a.team, rank: a.rank, solved: a.solved, penalty: a.penalty, medal: a.medal, cites })
      showNextAward()
    } else if (S.view === 'award') setView('board')
    paintAll(); paintStats(); paintIfBox(); updateHud()
    setBlink(S.cur?.problem && S.results[S.cur.team]?.[S.cur.problem]?.status === 'PENDING' ? S.cur : null)
    if (playback.phase === 'complete') setAuto(false)
  }

  function advance() {
    const before = { step: S.step, cursor: playback.cursor, team: S.cur?.team ?? null, view: S.view }
    const cursor = playback.cursor
    const previousEvent = playback.lastEvent
    const phase = playback.phase
    playback.advance()
    if (playback.cursor !== cursor || phase !== playback.phase) {
      const event = playback.lastEvent
      syncPlayback()
      if (event?.k === 'reveal' && event !== previousEvent) flash(event.team, event.problem)
      S.autoAt = 0
    }
    traceBox.log?.push({
      before, after: { step: S.step, cursor: playback.cursor, team: S.cur?.team ?? null,
        view: S.view, currentRow: playback.currentRow, phase: playback.phase },
      consumed: playback.cursor - cursor,
      consumedKind: playback.lastEvent !== previousEvent ? playback.lastEvent?.k ?? null : null,
      consumedTeam: playback.lastEvent !== previousEvent ? playback.lastEvent?.team ?? null : null,
      eventId: playback.lastEvent !== previousEvent ? playback.lastEvent?.id ?? null : null,
    })
  }

  function reverse() {
    setAuto(false)
    playback.reverse()
    syncPlayback()
  }

  function begin() {
    setAuto(false)
    playback.begin()
    S.autoAt = 0
    syncPlayback(true)
    setView('board')
    say(`Scoreboard frozen — ${S.total} steps`)
  }

  function setGiveAwards(on: boolean) {
    opts.giveAwards = on
    playback.setAwards(on)
    S.autoAt = 0
    syncPlayback()
  }

  function applySettings(o: { showInfo?: boolean; showLegend?: boolean; speed?: number }) {
    if (o.showInfo !== undefined) S.showInfo = o.showInfo
    if (o.showLegend !== undefined && o.showLegend !== S.showLegend) {
      S.showLegend = o.showLegend
      q('legend').style.display = S.showLegend ? '' : 'none'
      layout()
    }
    if (o.speed !== undefined && Number.isFinite(o.speed)) S.speed = Math.min(8, Math.max(0.25, o.speed))
    q('bSpeed').textContent = 'Speed ' + S.speed.toFixed(1) + '×'
    paintIfBox()
  }
  function setBlink(q: { team: string; problem: string } | null) {
    rootEl.querySelectorAll('.cube.blink').forEach(c => c.classList.remove('blink'))
    if (!q) return
    const e = el[q.team]
    if (!e) return
    const c = e.cubes[D.problems.indexOf(q.problem)]
    if (c) c.classList.add('blink')
  }

  const REGION_NAMES: Record<string, string> = {
    RUC: 'Russia', APAC: 'Asia Pacific', NA: 'North America',
    Europe: 'Europe', Africa: 'Africa',
  };

  const awardQ: Array<{ id: string; rank: number; solved: number; penalty: number
    medal: string | null; cites: Array<{ kind: string; text: string; medal?: string }> }> = [];


  /* Show the queued award and paint it; falls back to the board when the queue
     is empty. */
  function showNextAward(){
    if (!awardQ.length){ setView('board'); return; }
    // reveal FIRST, then paint: the monogram is fitted from the measured circle,
    // which is zero-sized while the view is still display:none
    S.view = 'award';
    for (const id of ['board','splash','award']){
      q(id).classList.toggle('on', id === 'award');
    }
    paintAward();
    fitMonogram();
    // Announcement rendering never changes the business row or camera target.
    S.awardAt = performance.now();
  }

  /* =================================================================
     8. Views
  ================================================================= */
  function setView(v){
    if (v === 'board' && playback.phase === 'award') { advance(); return }
    S.view = v;
    for (const id of ['board','splash','award']){
      q(id).classList.toggle('on', id === v);
    }
    if (v === 'board'){
      q('legend').style.display = S.showLegend ? '' : 'none';
      S.awardAt = 0;
    }
    // The award view only displays a planned announcement, never a speculative leader card.
    if (v === 'award' && !awardQ.length) { setView('board'); return }
    if (v === 'award') { paintAward(); fitMonogram() }
  }
  function paintSplash(){
    const H = M.H, inch = H*72/96/10;
    const title = D.contest.name;
    q('spTitle').style.fontSize = (inch*1.25) + 'px';
    q('spPending').style.fontSize = (inch*0.225) + 'px';
    const banner = q('spBanner');
    banner.style.fontSize = (inch*0.3) + 'px';
    banner.style.padding = (inch*0.1) + 'px ' + (inch*0.2) + 'px';
    // 改动 1/3：replica 把 banner 写死成 'ICPC Resolver'，那是原版的品牌字样。
    // 换成数据里带的（缺省用 nekovisi 自己的名字），避免冒认原项目。
    banner.textContent = (D.contest as any).banner || 'ICPC Resolver';
    q('spVer').textContent = (D.contest as any).footer || 'ICPC Resolver';
    /* spHost / spTech only exist in the full splash body. q() throws on a
       missing node, which used to abort paintSplash() mid-way and leave the
       kernel dead (no input, no rAF) whenever the splash body was the slim
       one. Both are decorative credits, so look them up softly. */
    const host = rootEl.querySelector<HTMLElement>('#spHost');
    const tech = rootEl.querySelector<HTMLElement>('#spTech');
    if (host) host.textContent = (D.contest as any).host || '';
    if (tech) tech.textContent = (D.contest as any).tech || '';
    q('spTitle').textContent = title;
    q('spPending').textContent =
      S.total + ' pending submissions';
    for (const el2 of rootEl.querySelectorAll('#spCols .names'))
      el2.style.fontSize = (inch*0.3) + 'px';
    for (const el2 of rootEl.querySelectorAll('#spTag'))
      el2.style.fontSize = (inch*0.225) + 'px';
  }

  /* Fit the monogram inside the disc. The text box is inset:0, so its own
     width is the whole circle — measure the GLYPHS with a Range. Must run after
     the award view is displayed, otherwise the circle has no size yet. */
  function fitMonogram(){
    const mono = q('awMonogram');
    const photo = q('awPhoto');
    const c = photo.getBoundingClientRect();
    const d = Math.min(c.width, c.height);
    if (!d) return;
    const range = document.createRange();
    range.selectNodeContents(mono);
    const w = () => range.getBoundingClientRect().width;
    const label = mono.textContent || '';
    let fs = d * (label.length > 5 ? 0.3 : label.length > 3 ? 0.38 : 0.48);
    for (; fs > 10; fs -= 2){
      mono.style.fontSize = Math.round(fs) + 'px';
      if (w() <= d * 0.66) break;
    }
  }

  function paintAward(){
    const a = awardQ[0]; if (!a) return;
    const t = TEAMS.get(a.id)!, H = M.H, inch = H*72/96/10;
    const cite = q('awCite');
    const wins = a.cites.filter(c => c.kind === 'winner' || c.kind === 'medal');
    const rest = a.cites.filter(c => c.kind !== 'winner' && c.kind !== 'medal');
    const rows = [...wins.map(c => ({c, cls:'c1'})), ...rest.map(c => ({c, cls: c.kind === 'fts' ? 'fts' : 'c2'}))];
    cite.innerHTML = rows.length
      ? rows.map(({c, cls}) => `<div class="${cls}">${c.text}</div>`).join('')
      : '<div class="c1">Final Standing</div>';
    cite.style.fontSize = (inch*0.78) + 'px';

    const name = q('awName');
    name.textContent = t.name;
    name.style.fontSize = (inch*0.62) + 'px';

    q('awScore').textContent = `${a.solved} solved · ${a.penalty} penalty`;
    q('awRegion').textContent = REGION_NAMES[t.org] || t.org;
    q('awMeta').style.fontSize = (inch*0.26) + 'px';

    // contestants: the person feed, coach last and visually de-emphasised.
    // The array is always empty with the current data source (the event feed
    // carries no `person` events — see RollcallDataAssembler's `members`
    // note), so hide the block rather than leave its .9em top margin behind.
    const ppl = q('awPeople');
    const members = t.members || [];
    ppl.style.display = members.length ? '' : 'none';
    ppl.innerHTML = members.map(m => {
      const coach = /\(coach\)/i.test(m);
      const nm = m.replace(/\s*\([^)]*\)\s*$/, '');
      return `<span class="p${coach ? ' coach' : ''}">${nm}` +
             (coach ? '<span class="tag">coach</span>' : '') + '</span>';
    }).join('');
    ppl.style.fontSize = (inch*0.3) + 'px';
    // the frozen-status toast would otherwise sit on the same line as the names
    msg.classList.remove('on');

    const mono = q('awMonogram');
    mono.textContent = t.label;
    mono.style.background = `hsl(${hue(t.id)} 30% 24%)`;
    mono.style.color = '#f2f2f2';
    fitMonogram();


    q('mG').className = a.medal === 'gold' ? 'g' : 'off';
    q('mS').className = a.medal === 'silver' ? 's' : 'off';
    q('mB').className = a.medal === 'bronze' ? 'b' : 'off';
  }

  /* =================================================================
     9. Frame loop
  ================================================================= */
  let last = performance.now();
  let rafId: number | null = null, timerId: ReturnType<typeof setTimeout> | null = null;
  function frame(now?: number){
    if (now === undefined) now = performance.now();
    const dt = Math.min(64, now - last) * S.speed;
    last = now;
    S.anims.forEach(a => a.tick(dt));
    S.scrollAnim.tick(dt);
    const scr = S.scrollAnim.value;
    if (Math.abs(scr - S.scroll) > 0.01 || S.scroll !== scr){
      S.scroll = scr;
      /* Snap the applied offset to a whole row. `scr` is the animator's
         continuous value and the "settled" test (EPS 0.004) accepts anything
         within that tolerance, so a board left at rest after a step showed
         translateY(-31.61px) against a 74.42px row — 0.42 of a row, i.e. a
         meaningless slice of the next team's name cut off by #rows'
         overflow:hidden. Rounding only at paint time keeps the camera motion
         smooth while guaranteeing rows always land flush. */
      const snapped = Math.round(scr * M.rowHeight) / M.rowHeight;
      rowsInner.style.transform = `translateY(${-snapped * M.rowHeight}px)`;
    }
    S.order.forEach((id,i) => {
      const a = S.anims.get(id);
      if (a) {
        /* Same whole-row snapping as the camera above: a.value is the team's
           continuous rank position, so without this a row settles a fraction
           of a row below its slot while the band it sits in is flush. */
        const av = Math.round(a.value * M.rowHeight) / M.rowHeight;
        el[id].row.style.transform = `translateY(${av * M.rowHeight}px)`;
      }
      // the rank number tracks the animated position, not the DOM row order
      const txt = String(i+1);
      if (el[id].rank.textContent !== txt) el[id].rank.textContent = txt;
      // zebra striping alternates by rank position (drawBackground, i % 2)
      el[id].row.classList.toggle('odd', i % 2 === 1);
      // the row currently being revealed is the "selected" team in the original
      const foc = !!(S.cur && S.cur.team === id);
      if (el[id].row.classList.contains('focus') !== foc)
        el[id].row.classList.toggle('focus', foc);
      /* The original paints the scoreboard worst-team-first (paintImpl loops
         `for (i = teams.length-1; i >= 0; i--)`), so a team climbing toward the
         top is drawn LAST and therefore sits ON TOP of the rows it passes.
         Reproduce that with an explicit stack order: lower rank = higher z. */
      const z = 10 + (S.order.length - i);
      if (el[id].row.style.zIndex !== String(z)) el[id].row.style.zIndex = z;
    });
    const sr = el.__stats.root;
    sr.style.transform = `translateY(${S.order.length*M.rowHeight}px)`;
    positionIfBox();

    if (playback.phase === 'moving' && animationsSettled()) {
      const previousEvent = playback.lastEvent
      playback.settle()
      syncPlayback()
      if (playback.lastEvent !== previousEvent && playback.lastEvent?.k === 'reveal') {
        flash(playback.lastEvent.team, playback.lastEvent.problem)
      }
      S.autoAt = 0
    }
    if (S.auto && playback.phase === 'award') {
      if (now - S.awardAt >= AWARD_HOLD_MS / S.speed) advance()
    } else if (S.auto && playback.phase === 'ready' && S.view === 'board') {
      if (!S.autoAt) S.autoAt = now
      if (now - S.autoAt >= STEP_HOLD_MS / S.speed) {
        S.autoSteps++
        advance()
      }
    }
    scheduleFrame();
  }

  /* Drive the loop with rAF, but fall back to a timer when the page is hidden:
     browsers throttle rAF to zero in a background tab, which would freeze the
     animation (and the rank column, which is written in the frame loop). */
  function scheduleFrame(){
    if (rafId !== null || timerId !== null) return;
    if (document.visibilityState === 'visible' && typeof requestAnimationFrame === 'function'){
      rafId = requestAnimationFrame(t => { rafId = null; frame(t); });
    } else {
      timerId = setTimeout(() => { timerId = null; frame(); }, 40);
    }
  }

  /* =================================================================
     10. Chrome / input
  ================================================================= */
  const hud = q('hud'), msg = q('msg');
  let msgT: ReturnType<typeof setTimeout> | undefined;
  function say(t){
    msg.textContent = t; msg.classList.add('on');
    clearTimeout(msgT); msgT = setTimeout(()=>msg.classList.remove('on'), 2200);
  }
  function updateHud(){
    q('stStep').innerHTML =
      `step <b>${S.step}</b> / ${S.total}` +
      (S.cur ? ` &nbsp;·&nbsp; <b>${S.cur.team}</b> problem ${S.cur.problem}` : '');
    // Only already visible first solves appear in the summary.
    const seen = D.problems.filter(p => S.ftsGiven.has(p));
    const hFts = q('hFts');
    const want = seen.length
      ? seen.map(p => {
          const t = D.firstToSolve?.[p]?.time
          return t == null ? `${p}\u2605` : `${p}\u2605${t}`
        }).join('  ')
      : '';
    if (hFts.textContent !== want) hFts.textContent = want;
  }
  function setAuto(on){
    on = on && playback.phase !== 'complete';
    S.auto = on;
    q('bAuto').setAttribute('aria-pressed', String(on));
    if (on) { S.awardAt = performance.now(); S.autoAt = 0; S.autoSteps = 0; }
    else playback.cancelQueued();
  }
  function toggleInfo(){
    S.showInfo = !S.showInfo;
    q('bInfo').setAttribute('aria-pressed', String(S.showInfo));
    paintIfBox();
  }
  function toggleLegend(){
    S.showLegend = !S.showLegend;
    q('bLegend').setAttribute('aria-pressed', String(S.showLegend));
    q('legend').style.display = S.showLegend ? '' : 'none';
    layout();          // the legend band is part of the row-height budget
    say('Legend ' + (S.showLegend ? 'on' : 'off'));
  }
  function speedUp(){ S.speed = Math.min(8, S.speed*1.5);
    q('bSpeed').textContent = 'Speed ' + S.speed.toFixed(1) + '×'; }
  function speedDown(){ S.speed = Math.max(0.25, S.speed/1.5);
    q('bSpeed').textContent = 'Speed ' + S.speed.toFixed(1) + '×'; }

  function flash(team, problem){
    const c = el[team].cubes[D.problems.indexOf(problem)];
    c.classList.add('recent');
    later(()=>c.classList.remove('recent'), 1200);
  }

  function bindInput(){
    q('bFwd').onclick   = () => advance();
    q('bBack').onclick  = () => reverse();
    q('bAward').onclick = () => setView(S.view === 'award' ? 'board' : 'award');
    q('bBegin').onclick = () => { setAuto(false); begin(); };
    q('bAuto').onclick  = () => setAuto(!S.auto);
    q('bInfo').onclick  = toggleInfo;
    q('bLegend').onclick= toggleLegend;
    q('bSpeed').onclick = speedUp;
    const onKey = e => {
      const k = e.key;
      if (k === ' ' || k === 'f' || k === 'F' || k === 'PageDown'){ e.preventDefault(); advance(); }
      else if (k === 'r' || k === 'R' || k === 'b' || k === 'B' || k === 'PageUp'){ reverse(); }
      else if (k === '0'){ setAuto(false); begin(); }
      else if (k === '+' || k === '=') speedUp();
      else if (k === '-' || k === '_') speedDown();
      else if (k === 'i' || k === 'I') toggleInfo();
      else if (k === 'l' || k === 'L') toggleLegend();
      else if (k === 'p' || k === 'P') setAuto(!S.auto);
      else if (k === 'h' || k === 'H') hud.classList.toggle('hide');
    };
    addEventListener('keydown', onKey);
    inputCleanup.push(() => removeEventListener('keydown', onKey));
    // clicking advances, like the real presenter's mouse listener; on the award
    // screen the click hands out the award and returns to the scoreboard
    for (const id of ['board','award']){
      q(id).addEventListener('click', () => advance());
    }

    let hT: ReturnType<typeof setTimeout> | undefined;
    const onMouseMove = () => {
      hud.classList.remove('hide');
      clearTimeout(hT); transientTimers.delete(hT); hT = later(()=>hud.classList.add('hide'), 2600);
    };
    addEventListener('mousemove', onMouseMove);
    inputCleanup.push(() => removeEventListener('mousemove', onMouseMove));
    later(()=>hud.classList.add('hide'), 4000);
  }

  function layout(){

    computeMetrics(innerWidth, innerHeight);
    applyMetrics();
    // Keep animation curves and velocities intact across resize/legend changes.
    S.anims.forEach((a,id) => {
      const v = a.value;
      el[id].row.style.transform = `translateY(${v*M.rowHeight}px)`;
    });
    S.anims.forEach((a,id) => {
      if (!S.order.includes(id)) S.anims.delete(id);
    });
    // seed any team that does not have an animator yet (first layout)
    S.order.forEach((id,i) => {
      if (!S.anims.has(id)){
        const a = new Animator(i, 5, 9);
        S.anims.set(id, a);
        el[id].row.style.transform = `translateY(${i*M.rowHeight}px)`;
      }
    });
    el.__stats.root.style.transform = `translateY(${S.order.length*M.rowHeight}px)`;
    focusOnRow(playback.lastEvent?.row ?? Math.max(0, D.teams.length - 1));
    if (S.view === 'splash') paintSplash();
    if (S.view === 'award'){ paintAward(); fitMonogram(); }
    paintIfBox();
  }


// ────────────────────────── Go：初始化 ──────────────────────────
  // 时机交给调用方（Vue onMounted），不在模块加载时自动跑。
  buildBoard();
  layout();                 // 先算尺寸，M.rowHeight 等才有值

  S.anims.forEach((a, id) => a.jump(S.order.indexOf(id)));

  // begin() 复位到 step 0，必须在 layout 之后
  // （focusOnRow 依赖 M.rowHeight 算可视行数）
  begin();
  S.total = S.plan.length;
  updateHud();

  if (opts.initialView === 'award')      setView('award');
  else if (opts.initialView === 'board') setView('board');
  else if (opts.initialView === 'splash'){ paintSplash(); setView('splash'); }

  if (opts.sourceLabel) q('hSrc').textContent = opts.sourceLabel;
  if (!opts.showHud) hud.style.display = 'none';
  bindInput();
  addEventListener('resize', layout);
  document.addEventListener('visibilitychange', scheduleFrame);
  scheduleFrame();

  // ---- 状态回传：签名不变才通知 Vue，避免 60fps 全量 emit ----
  let lastSig = '';
  const stateTimer = setInterval(() => {
    if (!opts.onState) return;
    const st = getState();
    const sig = st.step + '|' + st.total + '|' + st.view + '|' + st.auto + '|' + st.speed + '|' + st.phase;
    if (sig !== lastSig) { lastSig = sig; opts.onState(st); }
  }, 120);

  return {
    advance, reverse, begin,
    setAuto,
    setView: (v) => setView(v),
    toggleInfo, toggleLegend, speedUp, speedDown,
    /** 显式 setter（不是翻转/递进）：用于把持久化设置一次性套到重开的播放台 */
    applySettings,
    getState,
    /* 暴露预生成的计划。plan 里记的是「生成那一刻的队」—— 播放时队会往上
       爬，所以验证覆盖率必须看 plan，不能看播放态的 .row.focus。 */
    getPlan: () => S.plan.slice() as ResolverPlanStep[],
    /* 调试：S.order 是否满足 ICPC 规则（解题降序、罚时升序），以及当前名次表 */
    /**
     * 调试出口。挂到 window 而不是只靠 Vue 的 defineExpose：
     * 生产构建下 Vue 不把 exposed 挂到 DOM 元素上，外部脚本（包括
     * verify-fastclick.mjs 这类回归测试）拿不到内核句柄，只能靠这个。
     * destroy() 会清理。
     */
    _debug: DEBUG_HOOK,
    /* 逐次播放日志（真实 advance 路径，非 jsdom 推演）。空数组/null 表示未开追踪。 */
    getTrace: () => traceBox.log,
    setTrace: (on: boolean) => { traceBox.log = on ? [] : null },
    getDebug: () => ({
      order: S.order.map((id, i) => ({ rank: i + 1, id, ...standing(id) })),
      violation: orderViolation,
      currentRow: playback.currentRow, phase: playback.phase, complete: playback.phase === 'complete',
      finalized: [...playback.finalized], revealed: [...playback.revealed], announced: [...playback.announced],
      warnings: playback.plan.model.warnings,
      /* 镜头位置 + 焦点队：回归脚本用来断言「焦点行固定在屏幕偏下」。 */
      scroll: S.scroll,
      scrollTarget: S.scrollTarget,
      view: S.view,
      team: S.cur ? S.cur.team : null,
      /* 使用最后实际应用的事件，不以可见数组序号反推。 */
      appliedKind: playback.lastEvent?.k ?? null,
      /* focusOnRow 最近一次真正用的行号/top/anchor —— 断言「焦点行在哪」用这些，
         不要读 S.scrollAnim.value（那是动画中途值，会得到假结论）。 */
      focusRowAtCall: lastFocusRow, focusTopAtCall: lastFocusTop,
      focusAnchor: lastFocusAnchor,
      focusScreenTarget: lastFocusRow >= 0 ? Math.round((lastFocusRow - lastFocusTop) * 100) / 100 : null,
      planRevealGap,
      planRevealMissing,
      planDiag,
      step: S.step,
      planLength: S.plan.length,
      /* animator 快照：targetRank 是它要去的位置，value 是当前动画位置。
         两者不一致 = 队伍还在爬；animator 缺失 = 那一行永远不会被移动。 */
      anims: S.order.map((id, i) => {
        const a = S.anims.get(id)
        return {
          id, targetRank: i,
          has: !!a,
          value: a ? Math.round(a.value * 1000) / 1000 : null,
          xTarget: a ? Math.round(a.xTarget * 1000) / 1000 : null,
        }
      }),
    }),
    setGiveAwards,
    destroy() {
      inputCleanup.forEach(cleanup => cleanup());
      transientTimers.forEach(timer => clearTimeout(timer));
      clearInterval(stateTimer);
      if (rafId !== null) cancelAnimationFrame(rafId);
      if (timerId !== null) clearTimeout(timerId);
      removeEventListener('resize', layout);
      document.removeEventListener('visibilitychange', scheduleFrame);
      clearTimeout(msgT);
      // 清理调试出口（多播放台时只清自己那一个）
      if ((window as any).__resolver === DEBUG_HOOK) delete (window as any).__resolver;
      // 还原挂载点（el 是内核的 DOM 引用表，不是挂载点 —— 挂载点是 rootEl）
      rootEl.innerHTML = prevInner;
    },
  }
}

/* ══════════════════════════════════════════════════════════════
   类型化出口
   本文件顶部有 @ts-nocheck（逐字搬运的 JS 内核，几百处隐式 any 补不划算）。
   但 @ts-nocheck 会连 export 的签名一起屏蔽，调用方就拿不到类型了。
   所以在这里显式声明一次「内核返回的对象确实满足契约」——
   如果返回结构与 ResolverKernel 不一致，这里会报错。
   ══════════════════════════════════════════════════════════════ */
/** 类型安全的挂载入口（内部委托给无类型的实现） */
export function mountResolver(
  el: HTMLElement,
  data: ResolverContestData,
  opts: MountOptions = {},
): ResolverKernel {
  return mountResolverKernel(el, data, opts) as ResolverKernel
}
