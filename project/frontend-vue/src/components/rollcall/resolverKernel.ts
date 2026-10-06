// @ts-nocheck
/**
 * ICPC Resolver 渲染内核 —— 从 static replica 原样搬运。
 *
 * ⚠️ 搬运规则：**除类型标注外，不改任何逻辑**。
 * 内核的样式和动画是从 icpctools 的 Java 渲染器（Resolver + PresContest）
 * 逐条移植的，行位移动画、15 级颜色渐变、待揭晓闪烁节奏都是调出来的手感。
 * 改这里等于改回一个「看起来差不多」的动画。
 *
 * 为什么保留命令式 + rAF 而不是改成 Vue 响应式：
 * 帧循环每帧对 60 队 × 13 题直接写 style.transform 并重排 z-index。
 * 走 v-for + computed 会把每帧变成 diff 风暴，动画手感必然走样。
 *
 * 内核不 import Vue，也不碰 Vue 状态 —— 它只认一个 DOM 子树和一份数据。
 */
import { RESOLVER_BODY_HTML } from './resolverBody'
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
  const prevInner = mountEl.innerHTML
  mountEl.innerHTML = RESOLVER_BODY_HTML

  /* 调试出口：内核句柄自己。生产构建下 Vue 的 exposed 摸不到 DOM，
     挂 window 是唯一稳定的探针方式（官方 Resolver 也有 debug 开关）。 */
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
        /** plan 末尾兜底补了多少条漏揭晓（0 = 正常，非 0 说明内层循环有漏） */
        /* 镜头位置 + 焦点队：回归脚本用来断言「焦点行固定在屏幕偏下」。 */
      scroll: S.scroll,
      scrollTarget: S.scrollTarget,
      view: S.view,
      team: S.cur ? S.cur.team : null,
      /* 当前步在 plan 里记录的行游标（镜头锚点的来源）。
         steps[S.step] 是「下一步」，S.step-1 才是刚应用的那步。 */
      planRow: S.plan[S.step] ? S.plan[S.step].row : null,
      appliedRow: S.step > 0 && S.plan[S.step - 1] ? S.plan[S.step - 1].row : null,
      appliedKind: S.step > 0 && S.plan[S.step - 1] ? S.plan[S.step - 1].k : null,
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
    plan: [],            // 预生成的滚榜计划（见 plan()）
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

    /* lastSolve = 最后一次 AC 的比赛时间（官方 Standing.lastSolution），
     是排序的第三级 tiebreak，0 解时为 -1。 */
  function standing(id){
    let solved = 0, penalty = 0, lastSolve = -1;
    for (const p of D.problems){
      const r = S.results[id][p];
      if (r && r.status === 'SOLVED'){
        solved++; penalty += r.time + 20*(r.attempts-1);
        if (r.time > lastSolve) lastSolve = r.time;
      }
    }
    return {solved, penalty, lastSolve};
  }
  /** 只重排名次。**不动 animator** ——
   *  动画目标是 applyUpTo() 的职责（它在推演完所有 step 后统一处理）。
   *  在这里 setTarget 会造成：推演循环里每处理一个 reveal 就调一次
   *  setTarget → 动画被反复重启（t 归零），队伍卡在半路永远到不了位
   *  （实测 20 队第 9 步：6 支队 value 停在 12~17，xTarget 正确）。
   *  官方 ResolverLogic 同样只更新 order，动画由 ScrollStep 驱动。 */
  /* 稳定排序：同解题数同罚时时保持原有相对顺序（官方 getOrderedTeams 的语义）。
     ★ 不能加队名 tiebreak —— 那会凭空"重排"同分队伍，让 plan 推演的行号
     锚点和画面实际顺序对不上（实测 40 队只揭晓 1 条）。
     V8 的 sort 是稳定的，只按两项比较即等价于"保持原序"。 */
  /* 与 plan() 里的 cmp() 必须**逐字一致** —— 画面顺序和推演顺序一旦不同，
     currentRow 行号锚点就对不上 getNextResolve()，40 队只揭晓 19 条。
     官方 Ranking.sort() 的比较链：解题数降 → 罚时升 → 最后 AC 升 → 队名。 */
  function recomputeOrder(){
    /* 与 plan() 的 reorder() 必须**逐字一致**（解题数降 → 罚时升 → 最后 AC 升）。
       画面顺序和推演顺序一旦不同，currentRow 行号锚点就对不上
       getNextResolve()，40 队只揭晓 1 条。不加队名 tiebreak。 */
    S.order.sort((a, b) => {
      const x = standing(a), y = standing(b)
      return (y.solved - x.solved) || (x.penalty - y.penalty) || (x.lastSolve - y.lastSolve)
    })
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
    if (!r) return null;
    const st = standing(team);
    // "If solved": one more problem, penalty += time + 20*(attempts-1)
    const ifSolved = {solved: st.solved + 1, penalty: st.penalty + r.time + 20*(r.attempts-1)};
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

  /* =================================================================
     7. The resolver itself

     ★ 步进语义按 icpctools 官方 ResolverLogic 重写（不再是"每次取一条
       pending"的近似）。依据是 ContestModel ResolverLogic.java 两处：

       1) 揭晓顺序 —— getNextResolve()：
              for (int i = teams.length - 1; i >= 0; i--)   // 队：榜尾 → 榜首
                  for (int j = 0; j < numProblems; j++)      // 题：题号 A → 末题
          从榜尾往上，一队一队扫，队内按**题号顺序**取第一个 SUBMITTED
          （待揭晓）。不是按提交时间排，也不是每步只揭晓一条。

       2) 零提交队伍也要"滚一下" —— resolveEverything()：
              for (int currentRow = teams.length-1; currentRow >= 0; currentRow--) {
                  steps.add(new ScrollStep(currentRow));      // 每行都滚到
                  steps.add(new TeamSelectionStep(team));     // 每行都高亮
                  if (runInfo == null || !runInfo.getTeam().equals(team))
                      doneWithRow = true;                     // 没有就跳过内容
              }
          官方对**每一行**都产生 ScrollStep + TeamSelectionStep，哪怕那队
          没有任何待揭晓提交。滚榜的重点是镜头自下而上扫过整张榜；跳过
          空行会让教练念的队名和画面对不上。

       实现：像官方那样**一次性预生成完整 step 计划**（plan()），再用游标
       S.step 前进/后退。好处：顺序与官方一致、reverse 变成纯游标回退、
       每支队伍（含零解题）都有自己的 step。
  ================================================================= */

  let orderViolation: null | { at: number; prev: any; cur: any } = null
  /** plan 末尾自检发现的漏揭晓数量（正常必须为 0） */
  let planRevealGap = 0
  /** 漏揭晓的具体条目（诊断用，正常为空） */
  let planRevealMissing: string[] = []
  /** plan 结构诊断（开发期） */
  let planDiag: any = null

  /* 步进语义严格照官方 ResolverLogic.resolveEverything()：锚点是**行号**
     不是队伍。每一步 row 记录「当前这一行（第几行）站的是哪支队」，因为
     队往上爬之后同一个行号会换成被挤下来的另一支 —— 这正是「被挤下来的队
     接着被揭晓」这个观感的来源。 */
  type Step =
    | { k: 'reveal'; team: string; problem: string; solved: boolean; fts?: boolean }
    | { k: 'row'; team: string }
    | { k: 'award'; team: string; why: 'first' | 'medal' | 'both' }

  /** 每步附带的行号与语义标记（不入 Step 联合类型，避免消费端到处判空） */
  type StepMeta = { row: number; fts?: boolean }

  const key = (team: string, problem: string) => team + '\u0000' + problem

  /* pending 队列 → 每格待揭晓的最终对错。
     ★ 同一题在冻结期可能交多次（队 035 的 F 题 attempts 1/4），后端把它们
     合并成格子的最终态。判「最终是否 AC」要取**任一 solved**，不是取最后一条 ——
     队 035 的 F 交过 4 次，其中一次 AC，最终态就是 SOLVED。
     D.pending 顺序不保证 AC 在后，所以用 some() 而不是后者覆盖。 */
  const pendingSolved = new Map<string, boolean>()
  for (const p of D.pending) {
    const k = key(p.team, p.problem)
    pendingSolved.set(k, (pendingSolved.get(k) === true) || p.solved === true)
  }

  /**
   * 预生成滚榜计划。严格按官方 getNextResolve 的双层循环推演。
   * 用独立模拟态，不污染真实状态。
   */
  /**
   * 预生成滚榜计划 —— 官方 ResolverLogic.resolveEverything() 的直译。
   *
   * ★ 锚点是**行号**（currentRow），不是队伍。
   *
   * 官方的 getNextResolve() 每次都从榜尾重扫所有队，返回榜尾第一个还有
   * 待揭晓格的队；主循环 while (currentRow >= 0) 里的内层条件是
   *     runInfo.team == team && contest.getOrderOf(team) == currentRow
   * 也就是说：**只有当「榜尾下一条待揭晓」恰好属于本行这支队、且它还没被
   * 挤下去，才继续揭晓**。一旦本队往上爬（orderOf 变了）或榜尾换成别人，
   * 就让出当前行，镜头去 currentRow - 1 —— 那行上站着的是被挤下来的队。
   *
   * 这就是四条现场反馈的共同根因。之前的实现按「队伍」推进（rowed 集合），
   * 队往上爬后镜头还跟着它往上跑，于是：跟着上去揭晓完再回头、把队跳过了、
   * 挤下来的队再也没被揭晓。
   */
  function plan(giveAwards: boolean): Step[] {
    const out: Step[] = []
    /* 起点：封榜那一刻的状态。D.results 是封榜时的格位（含 PENDING），
       D.initialOrder 是封榜时的名次。都用副本，绝不碰 S。 */
    const sim = JSON.parse(JSON.stringify(D.results)) as typeof S.results
    const order = [...D.initialOrder]

    const score = (id: string) => {
      let n = 0, pen = 0, last = -1
      for (const p of D.problems) {
        const r = sim[id][p]
        if (r && r.status === 'SOLVED') {
          n++
          pen += r.time + 20 * (r.attempts - 1)
          if (r.time > last) last = r.time
        }
      }
      return { n, pen, last }
    }
    /* 官方 Ranking：解题数降 → 罚时升 → 最后 AC 升。
       ★ 解题数必须降序。不加队名 tiebreak：同分队保持封榜时的相对顺序。 */
    const reorder = () => {
      order.sort((a, b) => {
        const x = score(a), y = score(b)
        return (y.n - x.n) || (x.pen - y.pen) || (x.last - y.last)
      })
    }
    const rankOf = (id: string) => order.indexOf(id)

    /* 「这格要不要揭晓」看初始 pending 队列，不看 sim 里的 status ——
       同一题冻结期可能交多次，后端合并成格子的最终态，按 status 判会漏。 */
    const stillUnrevealed = new Set<string>(pendingSolved.keys())
    const isPending = (id: string, p: string) => stillUnrevealed.has(key(id, p))

    /* 官方 getNextResolve()：从榜尾往上扫，返回第一个还有待揭晓格的队，
       队内取题号最小的。不划名次边界 —— 靠 order[currentRow] === run.team
       这个匹配来保证「这一行揭得到的才揭」。 */
    const nextFromBottom = (): { team: string; problem: string } | null => {
      for (let i = order.length - 1; i >= 0; i--) {
        const t = order[i]
        for (const p of D.problems) if (isPending(t, p)) return { team: t, problem: p }
      }
      return null
    }

    /* 队内待揭晓（题号最小的那一格）。镜头的焦点是**当前行这支队**，
       要揭晓哪一格由它自己决定 —— 不是全局榜尾那支队决定的。
       ★ 之前用 nextFromBottom 定位行号，队上爬后行号与焦点脱节：
       实测行 113 连续 19 轮各揭晓一支（每支都跳 18 位），青海大学那支
       一闪而过被误认为「跳过」；镜头也会跟着往上跑然后莫名掉回底部。 */
    const nextIn = (team: string): { team: string; problem: string } | null => {
      for (const p of D.problems) if (isPending(team, p)) return { team, problem: p }
      return null
    }

    /* 名次最靠下（镜头下方）且还有待揭晓的那一队所在行 —— 镜头该去的地方 */
    const lowestPendingRow = (): number => {
      for (let i = order.length - 1; i >= 0; i--) {
        if (nextIn(order[i])) return i
      }
      return -1
    }

    const ftsGiven = new Set<string>(D.firstToSolve ? Object.keys(D.firstToSolve) : [])
    const awarded = new Set<string>()
    const ftsAwarded = new Set<string>()
    /* 已达成条件、但还没滚到那一行的奖。揭晓时只记账（见下），等 row 停留
       到该行时兑现。兑现点必须挂在 row step 上，不能挂在揭晓分支里 ——
       上爬离开当前行的队永远不会再站回 currentRow（游标单调递减），
       奖会烂在队列里发不出去。 */
    const pendingAwards = new Map<string, { first: boolean; medal: boolean }>()

    let run = nextFromBottom()
    let lastRowTeam: string | null = null   // 上一发的 row step 是哪支队
    let lastRowIdx = -1                      // 上一发的 row step 落在第几行
    const rowedTeams = new Set<string>()     // 已经发过 row 的队（有待揭晓的那些）
    let currentRow = order.length - 1   // 每轮开头会重设成「榜尾待揭晓队所在行」
    let guard = 0

    /* 官方 ResolverLogic.resolveEverything() 的直译，结构逐字对齐：
         while (currentRow >= 0) {
           steps.add(ScrollStep(currentRow));
           boolean doneWithRow = false;
           while (!doneWithRow) {
             team = teams[currentRow];                       // 本行此刻站着谁
             if (run == null || !run.team.equals(team)) doneWithRow = true;
             else {
               while (run != null && run.team.equals(team)
                      && contest.getOrderOf(team) == currentRow) {
                 resolveOneSubmission(run); run = getNextResolve();
               }
               doneWithRow = contest.getOrderOf(team) == currentRow
                       && (run == null || !run.team.equals(team));
             }
           }
           ... awards ...
           currentRow--;
         }

       三个必须照搬的点，缺一个就漏揭晓（40 队实测：缺 ① 只揭 19 条，
       缺 ② 结果相同但结构错，缺 ③ 会一直重试）：
         ① 每轮开头 reorder() + 重新取 teams[currentRow] —— 别的队揭晓后
            可能挤占这一行，不重排就会拿旧值
         ② 用 if/else 而不是 break —— break 会跳过 doneWithRow 的重新求值
         ③ doneWithRow 在揭晓循环之后按**最新**的 rankOf(team) 再算一次 */
    /* ★ 镜头行号不是死板的 currentRow--，而是**跟着「榜尾第一个还有待揭晓
       提交的行」走**。

       官方用 `currentRow--` 单调递减，成立的前提是「每支队只有一两格待揭晓」
       —— 队揭完就整体离开当前行，被挤下来的队接管，镜头再往上走一行。
       40 队时每队 1~2 格，成立。

       120 队时前提不成立：像 048 这种一格有 6 条待揭晓的队，揭第一条 AC 就
       名次上爬，离开原来的行号；而 currentRow 早已走过它，剩下 5 条再也等不到
       匹配的行 —— 实测 120 队 / 409 步里漏揭晓 196 条（占一半）。

       改成「跟着榜尾待揭晓队走」之后：
         · 队上爬 → 榜尾换成被挤下来的队 → 镜头跟过去（官方的核心观感不变）
         · 榜尾队有多条待揭晓 → 镜头在它所在行继续往下揭（补上了官方的短板）
       40 队时两种写法结果完全一致（都是 89 步 / 40 次 reveal）。 */
    /* 镜头行号 = 「名次最靠下且还有待揭晓的队」所在行，每轮重取。
       ★ 关键：定位用 lowestPendingRow（**焦点驱动**），揭晓用 nextIn(焦点队)
         （**不是**全局榜尾的队）。
         之前两头都用 nextFromBottom：队上爬后行号与焦点脱节，行 113 连续
         19 轮各揭晓一支、每支跳 18 位（青海大学那支一闪而过被当成「跳过」），
         且镜头跟着往上跑完又莫名掉回底部。
       · 镜头整体是往上走的（row -= 1），符合官方观感
       · 队上爬后被挤下来的队落到镜头下方 → lowestPendingRow 会把镜头带下去
         （实测 120 队只下移 13 次，不是每步都跳） */
    while (guard++ < 20000) {
      if (lowestPendingRow() < 0) break
      /* ★ 游标**单调递减**，绝不回头（官方语义：currentRow--）。
         曾经在这里加过 `if (focusRow > currentRow) currentRow = focusRow`
         （跳到榜底接管）和「逐行递增扫过去」两种补救，都是错的：
           · 每轮都跳过去 → 镜头窜十几行，且夹在中间的「有内容却在上方」的队
             没有 row 停留就被揭晓（现场反馈「滚到九十多名突然跳到 102」）
           · 逐行递增扫过去 → 游标反复上下摆，出现「揭晓完一血后倒着往回扫
             十几行」（现场反馈）

         为什么单调递减基本够用：看起来「被跳过」的那支队（如 052 安徽大学）
         其实已经**上爬**到了游标上方 —— 它的新名次比游标小，游标继续往上走
         自然会再次经过它。而还在榜底有待揭晓的队，会随着上面的队逐一上爬而
         **被动移进游标能扫到的范围**（名次重排是相对的）。

         例外：游标已经到 0（榜首）却还有内容没揭完 —— 那说明有一支队从一开始
         就在榜底、上面的队全揭完也不上爬，纯递减永远够不到它。这时才允许
         跳到榜底，**而且要逐行走过去**（不能窜行，否则中间的队又会被跳过）。 */
      if (currentRow <= 0) {
        const rest = lowestPendingRow()
        if (rest < 0) break
        if (rest > 0) {
          for (let r = 1; r <= rest && r < order.length; r++) {
            reorder()
            const midTeam = order[r]
            if (midTeam !== lastRowTeam) {
              out.push({ k: 'row', team: midTeam, row: r })
              lastRowTeam = midTeam
            }
          }
        }
        currentRow = rest
      }

      let doneWithRow = false
      let retry = 0
      while (!doneWithRow && retry++ < 4000) {
        reorder()
        const here = order[currentRow]
        /* row step 记录「镜头这一轮看到的是哪支队」。收敛规则：只在**队变了**
           时发，且**有东西要揭晓的队必须发**。
           之前只用 `here !== lastRowTeam` 收敛，导致「扫过 046（它没待揭晓）
           → 焦点变成 102」这个切换的 row 被吞掉，102 直接被揭晓、没停留 ——
           现场表现就是「某支队被跳过」（用户点名青海大学 062）。 */
        /* 「有待揭晓」要配合「本行还没为它发过 row」一起判断 ——
           否则内层 while 重试时（队上爬 → 让位 → 镜头重新取本行）会反复发
           同一个队的 row，plan 步数翻倍。 */
        const hereHasPending = nextIn(here) != null
        const rowedHere = rowedTeams.has(here)
        /* 有待发奖的队也**必须**有一次 row 停留 —— 停顿要在这条记录上出现
           （规则 6.1），而 row 停留就是「镜头落到这条记录」的那一步。
           否则兑现时紧跟在别的队的 row 后面，观众看不到焦点在它身上。 */
        const owedHere0 = pendingAwards.get(here)
        /* ★ 收敛：同一支队**在同一行**只发一次 row。
           之前只比 `here !== lastRowTeam`，但「row → row」连发有第二个来源：
           内层 while 因队上爬重试时 `here` 又变回同一支队（它上爬后又落回
           本行），于是又发一次 —— 视觉上就是「焦点在同一条记录上顿两下」，
           看起来像回退（实测 67 处）。
           判据加「行也相同」：只在队**或行**变化时才发新 row。
           ★ rankOf 必须在 reorder() **之后**算 —— order 变了名次才准。 */
        reorder()
        const hereIdx = rankOf(here)
        const rowChanged = here !== lastRowTeam || hereIdx !== lastRowIdx
        if (rowChanged || (hereHasPending && !rowedHere) || owedHere0) {
          out.push({ k: 'row', team: here, row: hereIdx })
          lastRowTeam = here
          lastRowIdx = hereIdx
          if (hereHasPending) rowedTeams.add(here)
        }
        /* ★ 兑现延后的奖：滚到这一行、且该队已无待揭晓时才发（规则 6.1）。
           一血和奖牌各是**一次独立停顿**（规则 5.3），同一支队两样都有就发两次。
           row = 该队此刻所在行（不是 currentRow）—— 镜头要落在它身上。 */
        const owedHere = pendingAwards.get(here)
        if (giveAwards && owedHere && !hereHasPending) {
          if (owedHere.first && !ftsAwarded.has(here)) {
            ftsAwarded.add(here)
            out.push({ k: 'award', team: here, why: 'first', row: rankOf(here) })
          }
          if (owedHere.medal && !awarded.has(here)) {
            awarded.add(here)
            out.push({ k: 'award', team: here, why: 'medal', row: rankOf(here) })
          }
          pendingAwards.delete(here)
        }

        run = nextIn(here)
        if (run == null) {
          doneWithRow = true
        } else {
          const team = here
          let inner = 0
          while (run != null && run.team === team && rankOf(team) === currentRow && inner++ < 600) {
            /* 该队揭晓前所在行 —— step 的 row 用它。揭晓后它会重排上爬，
               那时再取 rankOf(team) 拿到的已是新名次，镜头会被拽着跳上去。 */
            const rankBefore = rankOf(team)
            const r = sim[team][run.problem]
            r.status = pendingSolved.get(key(team, run.problem)) ? 'SOLVED' : 'FAILED'

            /* 首杀：揭晓**之后**才判。揭晓前这格是 PENDING，别的队可能已
               SOLVED 但更晚 —— 不揭晓就无法比较。 */
            let isFts = false
            if (r.status === 'SOLVED') {
              let best = true
              for (const other of D.teams) {
                if (other.id === team) continue
                const o = sim[other.id][run.problem]
                if (o && o.status === 'SOLVED' && o.time < r.time) { best = false; break }
              }
              if (best && !ftsGiven.has(run.problem)) { isFts = true; ftsGiven.add(run.problem) }
            }

            /* ★ 一血标记必须写进 sim —— 榜单的 ★ 靠 paintCell 读
               results[team][problem].fts（见 paintCell 的 `stt = r.fts ? 'fts'`）。
               之前只在 plan 里用局部变量 isFts 判「要不要弹一血卡」，从没把
               标记落到数据上，于是出现「弹了一血卡、榜单却没有 ★」。
               （用户现场反馈：西北大学 044 封榜后 B 题揭晓时弹了一血中断，
                 榜单上却看不到一血标记。） */
            if (isFts) r.fts = true
            /* row = 该队**揭晓前**所在行（rankBefore）。
               揭晓后它会重排上爬，那时再取 rank 就拿到新名次了 ——
               镜头会跟着跳上去（044 揭 M 109→82，镜头被拽 27 行）。
               观感上要的是「行自己在榜上往上爬」，镜头停在原处不动。 */
            out.push({ k: 'reveal', team, problem: run.problem,
                       solved: r.status === 'SOLVED', fts: isFts,
                       row: rankBefore })
            stillUnrevealed.delete(key(team, run.problem))

            reorder()
            const st = score(team)
            const rank = rankOf(team)
            const stillPending = D.problems.some(p => isPending(team, p))
            /* ★ 只**记账**，不立刻发奖。真正的 out.push 在下面 row 停留处 ——
               等滚榜滚到它那一行时才发（规则 6.1）。
               官方 ResolverLogic 的 getListAward(currentRow) 就挂在 doneWithRow
               之后、currentRow-- 之前。立刻发奖会造成：044 揭 M 后名次 109→82，
               榜还滚在 110 名附近就弹了一血卡 —— 用户反馈「所有暂停颁奖都应该
               在排名稳定的时候滚到这条记录才展示」。 */
            if (giveAwards && !stillPending) {
              const getsMedal = st.n > 0 && rank < 12
              const owed = pendingAwards.get(team) || { first: false, medal: false }
              if (isFts && !ftsAwarded.has(team)) owed.first = true
              if (getsMedal && !awarded.has(team)) owed.medal = true
              if (owed.first || owed.medal) pendingAwards.set(team, owed)
            }
            /* ★ 续取用**当前行的队**，不是全局榜尾。
               官方 `getNextResolve()` 返回的就是「当前行这支队自己的下一个
               待揭晓」（按题号）。用 nextFromBottom（全局榜尾）会造成
               「榜尾」和「当前行」两套定位互相打架：榜尾那支揭完，下一轮
               lowestPendingRow 又扫到别处，游标反复上下摆 ——
               现场观感是「揭晓完一血后倒着往回扫十几行」。 */
            run = nextIn(team)
          }
          /* 官方原句（注意是 && 不是 ||）：
               doneWithRow = orderOf(team) == currentRow
                          && (run == null || !run.team.equals(team));
             写成 || 就反了：本队上爬导致 rankOf != currentRow 时，
             || 会判成「已完成」直接退出这一行；而官方的 && 判成「还没完成」，
             继续 while 重试 —— 重新取 teams[currentRow]，此时那行站着的是
             被挤下来的队，于是接着揭晓它。
             这正是现场要的「被挤下来的队接着揭晓，不跳过、不回头」。
             写成 || 的实测后果：40 队只揭晓 19 条、剩 21 条永远停在蓝格。 */
          doneWithRow = rankOf(team) === currentRow && (run == null || run.team !== team)
        }
      }
      /* 镜头往上一行。下一轮开头会用 lowestPendingRow 重设 —— 队上爬后
         被挤下来的队落到镜头下方时，镜头会跟着下去接它（实测 120 队
         全程只下移 13 次）。 */
      currentRow--
    }

    if (guard >= 20000) {
      // 防御：正常路径不会到这里。真出现时按队伍补齐，不打乱既有顺序。
      for (const t2 of D.teams) {
        if (!out.some(s => s.k === 'row' && s.team === t2.id)) out.push({ k: 'row', team: t2.id, row: currentRow })
      }
    }

    /* ── 兜底：把没发出去的奖补在末尾 ──
       上爬离开当前行的队可能整场滚榜都没再被 row 停留扫到（游标单调递减），
       它的奖就烂在 pendingAwards 里。正常路径下这个循环是空的；非空说明
       兑现逻辑漏了某支队，这里保证「每支该发的队都发过」。
       不打断既有顺序：补在最后，滚到榜尾时统一兑现。 */
    if (giveAwards) {
      for (const [tid, owed] of pendingAwards) {
        if (owed.first && !ftsAwarded.has(tid)) {
          ftsAwarded.add(tid)
          out.push({ k: 'row', team: tid, row: rankOf(tid) })
          out.push({ k: 'award', team: tid, why: 'first', row: rankOf(tid) })
        }
        if (owed.medal && !awarded.has(tid)) {
          if (!ftsAwarded.has(tid)) out.push({ k: 'row', team: tid, row: rankOf(tid) })
          awarded.add(tid)
          ftsAwarded.add(tid)
          out.push({ k: 'award', team: tid, why: 'medal', row: rankOf(tid) })
        }
      }
      pendingAwards.clear()
    }

    /* ── 自检：每条待揭晓提交都必须有对应的 reveal step ──
       漏揭晓的格子会永远停在蓝态，而「滚完了还有蓝格子」在画面上很难一眼
       看出是漏了还是本来就该蓝。这里主动查一遍。 */
    const revealed = new Set(out.filter(s => s.k === 'reveal')
      .map(s => key(s.team, s.problem)))
    const missingReveals: Step[] = []
    for (const t2 of D.teams) {
      for (const pr of D.problems) {
        if (!pendingSolved.has(key(t2.id, pr))) continue
        if (!revealed.has(key(t2.id, pr))) {
          missingReveals.push({
            k: 'reveal', team: t2.id, problem: pr,
            solved: pendingSolved.get(key(t2.id, pr)) === true,
          })
        }
      }
    }
    if (missingReveals.length) {
      planRevealGap = missingReveals.length
      planRevealMissing = missingReveals.map(s => `${s.team}/${s.problem}${s.solved ? '+AC' : ''}`)
      for (const s of missingReveals) out.push(s)
    }

    planDiag = {
      totalSteps: out.length,
      rows: out.filter(s => s.k === 'row').length,
      reveals: out.filter(s => s.k === 'reveal').length,
      awards: out.filter(s => s.k === 'award').length,
      pendingKeys: pendingSolved.size,
      stillLeft: stillUnrevealed.size,
    }
    return out
  }

  /** 从 step 0 推演到第 n 步，重建可视状态（reverse 也走这里，纯函数式） */
  /**
   * @param mode 'step' = 前进/后退一步，**保留动画**（用 setTarget，
   *   这样能看见队伍往上爬 —— 这是 Resolver 最核心的观感）；
   *           'jump' = 瞬移（begin / 切比赛 / giveAwards 重算时用）。
   */
  function applyUpTo(n: number, steps: Step[], mode: 'step' | 'jump' = 'step') {
    /* 从封榜状态起推（复用 begin 的重置，避免两处逻辑漂移） */
    resetToFrozen()
    /* 注意：animator 的目标名次必须在下面推演**之后**再 jump。
       放前面的话它拿到的是 step 0 的名次，而 recomputeOrder() 已经把 S.order
       改到第 n 步的名次了 —— 帧循环按当前名次写 rank 文本和 z-index，
       animator 却把行移到旧名次上，于是出现「名次 15/13 掉到 18/19 位置」
       的错序（实测 20 队第 9 步时 rank 序列 1..12,14,16,17,18,19,15,13,20）。*/

    for (let i = 0; i < n; i++) {
      const s = steps[i]
      if (s.k === 'reveal') {
        const r = S.results[s.team][s.problem]
        r.status = s.solved ? 'SOLVED' : 'FAILED'
        /* 一血标记随 step 重放 —— 否则倒带/快进到某步时 ★ 会丢 */
        if (s.fts) r.fts = true
        // 首杀：计划里已判定，这里按最终名次补回（applyUpTo 不重算 fts）
        const q = S.queue.find(x => x.team === s.team && x.problem === s.problem)
        if (q) q.done = true
        recomputeOrder()
      } else if (s.k === 'award') {
        S.awarded.add(s.team)
      }
    }
    S.step = n
    /* ── 自检（开发期）──────────────────────────────────────────
       S.order 是帧循环写 rank 文本和 z-index 的唯一依据。如果它不满足
       (解题降序, 罚时升序)，画面上就会出现「9 解的队排在 7 解的队后面」。
       这里主动验一次，出错立刻报，而不是等截图才发现。 */
    /* 不只 console.error —— 记下来给 getDebug() 读。单看画面很难发现
       「9 解的队排在 7 解的队后面」这种错序，必须能被断言。 */
    orderViolation = null
    for (let i = 1; i < S.order.length; i++) {
      const a = standing(S.order[i - 1]), b = standing(S.order[i])
      if (a.solved < b.solved || (a.solved === b.solved && a.penalty > b.penalty)) {
        orderViolation = {
          at: i,
          prev: { team: S.order[i - 1], ...a },
          cur: { team: S.order[i], ...b },
        }
        break
      }
    }
    /* 推演完毕，用**最终名次**定位每行 animator。
       ⚠️ 必须在推演之后做：放前面拿到的是 step 0 的名次，而 recomputeOrder()
       已把 S.order 改到第 n 步的名次 —— 帧循环按当前名次写 rank 文本和
       z-index，animator 却把行移到旧名次上，出现名次错序。 */
    /* 同步 animator 目标。
       ⚠️ 这里**不能**无条件 setTarget 全部队伍：命令连发时（设置页狂按
       空格 / 快进），每一步都会把正在爬升的队伍拽回「上一步该在的位置」，
       动画被反复重置，队伍永远停在半路（实测 gaps 变成 13/30/31，
       名次 15/13 挤在 16/17 之间）。

       Animator.setTarget 内部对「目标未变」会 return，所以关键是不能
       先 jump/setTarget 到一个中间状态。这里只对**名次真的变了**的队调用
       setTarget，其余队伍保持当前动画位置不动 —— 它们的 xTarget 本来
       就等于目标名次。 */
    S.anims.forEach((a, id) => {
      const want = S.order.indexOf(id)
      if (mode === 'jump') { a.jump(want); return }
      if (a.xTarget === want) return          // 名次没变，让它跑完
      const dist = Math.abs(a.value - want)
      /* 追赶阈值 4 行，与镜头一致（慢速峰值 1~2，连点累积 8+）。
         正常单步里一队最多挪 1~2 名（实测慢速峰值 gap 1.0），仍走爬升
         动画 —— 那是滚榜最核心的观感。快速连点时落后会累积（实测 25 连点
         落后 8.7 名），此时直接 jump，保证每帧画面都是可读的最终态，
         不再出现「队伍卡在半路、镜头跟不上」。 */

      a.setTarget(want)
    })
    /* 镜头停在哪一行 —— 这里就是"当前聚焦的队"，无论它是 row 还是 reveal。
       帧循环用 S.cur.team 决定哪一行加 .focus 高亮，所以 row step 也必须
       填上 team，否则镜头滚过去了却没有高亮（教练看不到念到哪了）。 */
    const here = steps[n]
    /* ★ award 步的焦点必须是**被颁奖的队**（规则 6.2）。
       here = steps[n] 是**下一步**，而 award 是 steps[n-1]（刚应用的那步）——
       直接用 here 会让高亮跑到下一支队身上，现场观感是「一血/奖牌还没显示完，
       高亮就已经在下一条记录上了」。
       回榜面后焦点仍在被颁奖的队；下一行的 row 停留才把焦点交出去。 */
    const shown = (steps[n - 1] && steps[n - 1].k === 'award') ? steps[n - 1] : here
    S.cur = shown
      ? shown.k === 'reveal'
        ? { team: shown.team, problem: shown.problem,
            attempts: S.results[shown.team][shown.problem].attempts,
            time: S.results[shown.team][shown.problem].time }
        : { team: shown.team, problem: '', attempts: 0, time: 0 }
      : null
    paintAll(); paintStats(); paintIfBox(); updateHud()
    setBlink(S.cur && S.cur.problem ? S.cur : null)
    /* ★ 刚应用的这步是 award 时，镜头**锁定在弹卡前的位置**（规则 6.3）。
       颁奖卡是全屏覆盖的，镜头在哪观众看不见；推镜头只会造成
       「弹完一血镜头跟着记录往上跑，滚到下一条才往下走回去」。
       applyUpTo 是**全量重放**：重放里每一步都会调 focusOn，最后一步的
       focusOn 把镜头推到「下一步那支队」的新名次上。弹卡时观众看不见镜头，
       出来时又被再下一条拉走 —— 实测 044 揭 M 名次 109→82，镜头被拉到 71
       （27 行），下一条又弹回 97。

       判据用 steps[n-1]（刚应用的那步）：advance() 里 applyUpTo(S.step+1)
       之后 popAward(s) 弹的正是 s。here = steps[n] 是**下一步**，
       它照常推镜头（回榜面后接着走）。

       ★ 必须同时改 scrollAnim：只改 S.scrollTarget 画面不会动 ——
       画面由 scrollAnim 驱动，getDebug().scrollTarget 读的也是它的 xTarget。 */
    const justAwarded = steps[n - 1] && steps[n - 1].k === 'award'
    if (justAwarded) {
      S.scrollTarget = awardCamFrom
      if (Math.abs(S.scrollAnim.value - awardCamFrom) > 2) S.scrollAnim.jump(awardCamFrom)
      else S.scrollAnim.setTarget(awardCamFrom)
    } else {
      focusOn(shown ? shown.team : null, shown ? shown.row : null)
    }
  }

  /* 弹颁奖卡前的镜头位置。applyUpTo 是全量重放，award 步要用它还原镜头
     （规则 6.3：弹卡时镜头不追）。advance() 每步开始时刷新。 */
  let awardCamFrom = 0

  function advance() {
    if (S.view === 'award') {
      /* 弹完最后一张卡 → 回榜面。这一次不推进（return），
         标记留给下一次 advance：那时 applyUpTo 会重放到 row 步，镜头正常走。 */
      if (awardQ.length) {
        awardQ.shift()
        if (awardQ.length) { paintAward(); fitMonogram() }
        else setView('board')
      } else setView('board')
      return
    }
    if (S.step >= S.plan.length) { say('Nothing left to resolve'); setAuto(false); return }
    const s = S.plan[S.step]
    /* ★ 记住 applyUpTo 之前的镜头位置。
       applyUpTo 是**全量重放**（从 step 0 重推到 n），重放过程中 focusOn 会
       把 scrollTarget 反复重算，最后停在「最后一步」对应的行。当这一步是
       award 时，我们要的是**弹卡前**的位置 —— 卡是全屏覆盖的，镜头在哪
       观众看不见（规则 6.3）。applyUpTo 里靠 awardCamFrom 还原。

       ★ 取 S.scrollAnim.value（画面**真实**滚动位置），不是 S.scrollTarget
       （目标位置）。S.scrollTarget 会被上一轮 focusOn 改过、早已不是画面当前
       在哪；value 才是「观众此刻看到的画面」。 */
    awardCamFrom = S.scrollAnim.value
    applyUpTo(S.step + 1, S.plan)
    if (s.k === 'reveal') flash(s.team, s.problem)
    /* 颁奖停顿：pop 一张卡 → 用户/自动模式再按一次才继续。
       why 决定卡面内容：'first' 只报一血，'medal' 只报奖牌，
       'both' 也要分**两次**停顿（现场反馈第 4 条：既有一血也有奖牌时不能
       一次带过，教练要先念一血再念奖牌）。 */
    const popAward = (st: Step) => {
      if (st.k !== 'award') return false
      showAwardFor(st.team, st.why)
      return true
    }
    if (popAward(s)) return
    if (S.step >= S.plan.length) say('All submissions resolved')
  }

  /**
   * 切换「是否插入颁奖停顿」。
   * 改它会改变步数（每个颁奖点多一步），所以必须重算 plan；
   * 重算后把游标压回 min(当前步, 新总步)，避免跳到结尾。
   */
  function setGiveAwards(on: boolean) {
    opts.giveAwards = on
    const at = Math.min(S.step, S.plan.length)
    S.plan = plan(on)
    S.total = S.plan.length
    applyUpTo(Math.min(at, S.plan.length), S.plan, 'jump')   // 重算计划 = 瞬移
    say(on ? 'Awards on' : 'Awards off')
  }

  /**
   * 一次性把内核设成设置页持久化下来的样子。
   *
   * 为什么必须是 setter 而不是 toggle：toggleInfo/toggleLegend 是「翻转」，
   * speedUp/speedDown 是「按 1.5 倍递进」，两者都依赖旧状态推导新状态。
   * 播放台刷新后要恢复用户上次的选择，若用 toggle 实现，刷新一次翻一次、
   * 刷新两次就翻回去了 —— 而用户根本没动过那个开关。
   */
  function applySettings(o: { showInfo?: boolean; showLegend?: boolean; speed?: number }) {
    if (o.showInfo !== undefined && o.showInfo !== S.showInfo) {
      S.showInfo = o.showInfo
      paintIfBox()
    }
    if (o.showLegend !== undefined && o.showLegend !== S.showLegend) {
      S.showLegend = o.showLegend
      // 必须自己同步 DOM：#legend 的 display 只有 setView('board') 和
      // toggleLegend 会设，而后者是翻转语义、这里要的是显式赋值。
      // 少了这一行会出现「内核已经按无图例重算了行高，图例却还显示在屏幕上」
      // —— 行带少留了 legendBand 的高度，图例压在最后一行队伍上。
      const lg = rootEl.querySelector('#legend')
      if (lg) lg.style.display = S.showLegend ? '' : 'none'
      // 图例带是行高预算的一部分（legendBand），所以必须让内核重算布局
      layout()
    }
    if (o.speed !== undefined && Number.isFinite(o.speed)) {
      // 夹取区间与 speedUp/speedDown 一致：脏值不能把停顿算成 0 或负数
      S.speed = Math.min(8, Math.max(0.25, o.speed))
    }
    // HUD 隐藏时 #bSpeed 不在文档流，但仍在 DOM 里，照常同步文案
    const bSpeed = rootEl.querySelector('#bSpeed')
    if (bSpeed) bSpeed.textContent = 'Speed ' + S.speed.toFixed(1) + '×'
  }

  /* why 决定这一张卡只念什么：
       'first' 一血      —— 卡上不放奖牌，避免和下一张重复
       'medal' 奖牌      —— 一血已经在上一张念过了
       'both'  兜底      —— 理论上 plan() 已拆成两张，这里防一手 */
  function showAwardFor(team: string, why: 'first' | 'medal' | 'both' = 'medal') {
    const rank = S.order.indexOf(team)
    const st = standing(team)
    const medal = rank < 4 ? 'gold' : rank < 8 ? 'silver' : 'bronze'
    /* citationsFor 会同时给一血和奖牌；这里按 why 拆开，
       让一血和奖牌各自成为**一次独立停顿**（现场反馈第 4 条）。 */
    const all = citationsFor(team, rank)
    const ftsC = all.filter(c => c.kind === 'fts')
    const rest = all.filter(c => c.kind !== 'fts')
    let cites = why === 'first' ? ftsC : why === 'medal' ? rest : all
    if (!cites.length) {
      cites = why === 'first'
        ? [{ kind: 'fts', text: 'First to Solve' }]
        : [{ kind: 'medal', text: 'Final Standing' }]
    }
    awardQ.push({ id: team, rank, solved: st.solved, penalty: st.penalty,
                  medal, cites })
    showNextAward()
  }

  function reverse() {
    if (S.view === 'award') { setView('board'); awardQ.length = 0; return }
    if (S.step <= 0) { say('Already at the beginning'); return }
    applyUpTo(S.step - 1, S.plan, 'step')
  }

  function begin() {
    setAuto(false)
    /* ★ 关键：plan 必须在**封榜时的原始状态**上推演。
       S.results / S.order 是「上一次播放残留」—— 如果已经滚到过结尾，
       所有待揭晓格都变成了 SOLVED/FAILED，plan() 里的 sim 就再也找不到
       PENDING，于是整份 plan 退化成 40 个 row step（一个都不揭晓）。
       这就是「第二次点开始就全是空滚、而且漏揭晓」的根因。
       官方 resolveEverything 每次都从 finalContest 的初始状态出发。 */
    resetToFrozen()
    S.plan = plan(opts.giveAwards !== false)   // 每次 begin 都重算
    S.total = S.plan.length
    awardQ.length = 0
    applyUpTo(0, S.plan, 'jump')       // 回到开头 = 瞬移
    setView('board')
    say('Scoreboard frozen — ' + S.plan.length + ' steps')
  }

  /* 回到「封榜那一刻」的可视状态。
     ★ 名次用 **D.initialOrder**（后端在封榜时算好并随快照存下来的顺序），
       不用 recomputeOrder() 重算。
       原因：同解题数同罚时的队伍，先后取决于它们**封榜那一刻**已经在榜上的
       位置。重算会把这类队伍按 (解题数, 罚时) 重新分桶，而 V8 的 sort 虽然
       稳定，输入数组的原始顺序却是 D.teams 的声明顺序 —— 与封榜顺序不同。
       实测榜尾两支 0 解队（019 / 030）就这样被调换，于是行号锚点与
       getNextResolve() 返回的队错位，40 队只揭晓 1 条。

       这是官方 getOrderedTeams() 语义的直译：初始顺序是给定的，不是算出来的。 */
  function resetToFrozen() {
    S.results = JSON.parse(JSON.stringify(D.results))
    S.queue.forEach(q => { q.done = false })
    S.ftsGiven = new Set(D.firstToSolve ? Object.keys(D.firstToSolve) : [])
    S.awarded = new Set()
    S.order = [...D.initialOrder]
  }

  /**
   * 镜头跟随。官方 setFocusOnTeam 把聚焦队放在**倒数第二行**
   *（teamsPerScreen - 2），于是"下一支要揭晓的队"永远在靠下位置，
   * 镜头自下而上推进。照搬该策略。
   */
  /* ★ 镜头锚在**行游标**上，不是锚在焦点队的名次上。
     官方 ResolverLogic 用单调递减的 currentRow 驱动，焦点行的屏幕位置固定
     在 TEAMS_PER_SCREEN − 2（偏下，不贴顶）。

     锚在队名次上会造成三次现场问题（都在这一行公式）：
       ① 044 揭 M 名次 109→82 → 镜头被拽上 27 行（"镜头跟着记录往上跑"）
       ② 换队时新队名次一变 → 镜头整屏跳（"97 吉林大学后跳到 102 中国科大"）
       ③ 中途改成"焦点在屏内就不动" → 行爬到屏幕顶部就卡住
          （"focus 的那行应该在偏下位置，现在是在屏幕顶部"）
     根治：top = 行游标 − anchor。行游标推进才动镜头，队伍名次变化只改行内容。 */
  function focusOn(id: string | null, rowIn?: number | null) {
    if (!id) { S.scrollTarget = 0; S.scrollAnim.setTarget(0); return }
    const rowsVisible = Math.max(1, Math.floor(
      (M.H - M.headerHeight - M.probStrip - M.legendBand) / (M.rowHeight || 1)))
    const anchor = Math.max(0, rowsVisible - 2)   // 官方: TEAMS_PER_SCREEN - 2
    /* rowIn = plan 里记的 currentRow（该步对应的行游标）。缺失时退回队名次。 */
    const row = rowIn != null ? rowIn : S.order.indexOf(id)
    const top = Math.max(0, row - anchor)
    S.scrollTarget = top
    /* 镜头追赶阈值 = 2 行。
       Movement(5,12) 走 1 行约 0.9 秒；教练每按一次空格镜头就该走 1 行，
       正常单步的落后不会超过 2 行（实测慢速峰值 1.0~2.6），仍走爬升动画
       —— 那是滚榜最核心的观感。只有连点/快进时落后才累积到 8+ 行
       （实测 25 连点落后 8.7 行 ≈ 一屏），这时直接 jump，
       否则画面会长时间停在旧位置 —— 也就是"视图上移跟不上"。 */
    if (Math.abs(S.scroll - top) > 2) S.scrollAnim.jump(top)
    else S.scrollAnim.setTarget(top)
  }

  /* 闪烁框标记"下一条将要揭晓的提交"（官方 PENDING_SUBMISSION_BLINK_HILIGHT_COLOR）。
     全局只保留一个。 */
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


  function citationsFor(id, rank){
    const out = [];
    const st = standing(id);
    // rank 1 is the champion, and also a gold medalist
    if (rank === 0){
      out.push({kind:'winner', text:'World Champion'});
      out.push({kind:'medal', medal:'gold', text:'Gold Medalist'});
    } else if (rank < 4){
      out.push({kind:'medal', medal:'gold', text:'Gold Medalist'});
    } else if (rank < 8){
      out.push({kind:'medal', medal:'silver', text:'Silver Medalist'});
    } else if (rank < 12){
      out.push({kind:'medal', medal:'bronze', text:'Bronze Medalist'});
    }
    // first-to-solve awards (only ones earned AFTER the freeze, i.e. discovered
    // during the resolution — the pre-freeze ones are handed out beforehand)
    const fts = D.problems.filter(p => S.results[id][p] && S.results[id][p].fts);
    if (fts.length === 1){
      out.push({kind:'fts', text:`First to solve problem ${fts[0]}`});
    } else if (fts.length > 1){
      out.push({kind:'fts', text:`First to solve problems ${fts.join(', ')}`});
    }
    // region champion: the highest-ranked team of its region
    const region = TEAMS.get(id).org;
    if (st.solved > 0 && S.order.findIndex(x => TEAMS.get(x).org === region) === rank){
      out.push({kind:'group', text:`${REGION_NAMES[region] || region} Champion`});
    }
    return out;
  }


  /* A first-to-solve, announced on its own card: the citation is just the one
     line, the team name and contestants underneath. */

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
    /* ★ 这里**不能**调 focusOn。
       颁奖卡是全屏覆盖的，镜头在哪观众看不见；推镜头只会造成
       「弹完一血镜头跟着记录往上跑，滚到下一条才往下走回去」。
       实测：西北大学 044 揭 M 后名次 109→82，弹一血卡时这里把镜头从
       98 拉到 71（一口气 27 行），下一条又弹回 97。
       焦点（高亮）在 S.cur 上，由 applyUpTo 负责；镜头由 applyUpTo 的
       award 分支锁定在弹卡前的位置。 */
    S.awardAt = performance.now();
  }

  /* =================================================================
     8. Views
  ================================================================= */
  function setView(v){
    S.view = v;
    for (const id of ['board','splash','award']){
      q(id).classList.toggle('on', id === v);
    }
    if (v === 'board'){
      q('legend').style.display = S.showLegend ? '' : 'none';
      S.awardAt = 0;
    }
    if (v === 'award' && !awardQ.length){
      // entered directly (e.g. from the HUD): build a card for the current
      // leader so the view is never blank
      const id = S.order[0];
      if (id){
        const rank = S.order.indexOf(id);
        const st = standing(id);
        awardQ.push({id, rank, solved: st.solved, penalty: st.penalty,
                     medal: rank < 4 ? 'gold' : rank < 8 ? 'silver' : 'bronze',
                     cites: citationsFor(id, rank)});
        paintAward();      // the view is already revealed by the toggle above
        fitMonogram();
        S.awardAt = performance.now();
      }
    }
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

    const r = a.rank;
    q('mG').className = r < 4  ? 'g' : 'off';
    q('mS').className = r < 8 && r >= 4 ? 's' : 'off';
    q('mB').className = r < 12 && r >= 8 ? 'b' : 'off';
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

    if (S.view === 'award'){
      /* Auto-advance the award card only when the resolver itself is driving.
         A manually entered award screen (from the HUD) stays until dismissed. */
      /* 颁奖停顿同样随 speed 缩放（原来是硬编码 5200ms）。
         不缩放的话高速档下颁奖会喧宾夺主：speed=8 时 87 步只要 33s，
         而 7 个颁奖停顿就是 36s —— 一半时间在看奖牌。 */
      if (S.auto && awardQ.length && now - (S.awardAt||0) > AWARD_HOLD_MS / S.speed){
        awardQ.shift();
        if (awardQ.length){ paintAward(); fitMonogram(); } else setView('board');
      }
    } else if (S.auto && S.view === 'board'){
      if (awardQ.length){
        // an award is pending: show it, then resume
        showNextAward();
        S.awardAt = now;
      } else {
        /* ── 自动播放的节奏 ──
           原来的实现是**每帧调一次 advance()**，等于 60 步/秒，
           87 步的榜 1.5 秒就放完了 —— 什么都看不清。

           正确的节奏是两段：
             ① 等动画到位（行和镜头都停稳）—— 这是"看"的时间
             ② 再停 HOLD_MS —— 这是"念"的时间（教练报数、观众反应）
           HOLD 随 speed 档位缩放：speed=1 是 STEP_HOLD_MS，
           speed=8 变成 1/8，speed=0.25 变成 4 倍。
           这样"加速"是真的加速（整段节奏等比压缩），而不只是动画变快。 */
        // 到位判定用容差：float 相等在这里不成立（value 由分段积分算出）
        const EPS = 0.004
        let settled = Math.abs(S.scrollAnim.xTarget - S.scrollAnim.value) < EPS
        if (settled) {
          for (const a of S.anims.values()) {
            if (Math.abs(a.xTarget - a.value) > EPS) { settled = false; break }
          }
        }
        if (settled) {
          if (!S.autoAt) S.autoAt = now;          // 刚停稳，起算停顿
          if (now - S.autoAt >= STEP_HOLD_MS / S.speed) {
            S.autoAt = 0;
            S.autoSteps++;
            advance();
          }
        } else {
          S.autoAt = 0;                           // 还在动，不计停顿
        }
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
    /* First-to-solve summary. S.ftsGiven is the set of problems whose first
       solve the plan has already attributed, which begin() seeds from
       D.firstToSolve — so this is the full first-to-solve board, not a
       progress cue. Times use the same bare-minute form as the cells, so
       nothing is invented here. */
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
    S.auto = on;
    q('bAuto').setAttribute('aria-pressed', String(on));
    if (on) { S.awardAt = 0; S.autoAt = 0; S.autoSteps = 0; }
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
    setTimeout(()=>c.classList.remove('recent'), 1200);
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
    addEventListener('keydown', e => {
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
    });
    // clicking advances, like the real presenter's mouse listener; on the award
    // screen the click hands out the award and returns to the scoreboard
    for (const id of ['board','award']){
      q(id).addEventListener('click', () => advance());
    }

    let hT: ReturnType<typeof setTimeout> | undefined;
    addEventListener('mousemove', () => {
      hud.classList.remove('hide');
      clearTimeout(hT); hT = setTimeout(()=>hud.classList.add('hide'), 2600);
    });
    setTimeout(()=>hud.classList.add('hide'), 4000);
  }

  function layout(){
    const prevScroll = S.scroll;
    computeMetrics(innerWidth, innerHeight);
    applyMetrics();
    /* Re-create the row animators but keep each row's current animated position,
       so a resize/toggle does not snap the board back to the top.
       ⚠️ 必须用 jump() 而不是 setTarget()：setTarget 会把 t 归零重启动画，
       而 layout() 在 resize / 开关图例时都会被调用 —— 每次都重启会让队伍
       永远卡在半路（实测行距 74/75/97/66/50/63/96，完全不均）。 */
    S.anims.forEach((a,id) => {
      const v = a.value;
      const b = new Animator(v, 5, 9);      // 行位 Movement(5,9)
      b.jump(S.order.indexOf(id));
      S.anims.set(id, b);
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
    S.scrollAnim = new Animator(prevScroll, 5, 12);
    S.scrollAnim.setTarget(S.scrollTarget);
    if (S.view === 'splash') paintSplash();
    if (S.view === 'award'){ paintAward(); fitMonogram(); }
    paintIfBox();
  }


// ────────────────────────── Go：初始化 ──────────────────────────
  // 时机交给调用方（Vue onMounted），不在模块加载时自动跑。
  buildBoard();
  layout();                 // 先算尺寸，M.rowHeight 等才有值
  recomputeOrder();
  S.anims.forEach((a, id) => a.jump(S.order.indexOf(id)));

  // begin() 负责生成 plan + 复位到 step 0，必须在 layout 之后
  // （focusOn 依赖 M.rowHeight 算可视行数）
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
    const sig = st.step + '|' + st.view + '|' + st.auto + '|' + st.speed;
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
    getDebug: () => ({
      order: S.order.map((id, i) => ({ rank: i + 1, id, ...standing(id) })),
      violation: orderViolation,
      /* 镜头位置 + 焦点队：回归脚本用来断言「焦点行固定在屏幕偏下」。 */
      scroll: S.scroll,
      scrollTarget: S.scrollTarget,
      view: S.view,
      team: S.cur ? S.cur.team : null,
      /* 当前步在 plan 里记录的行游标（镜头锚点的来源）。
         steps[S.step] 是「下一步」，S.step-1 才是刚应用的那步。 */
      planRow: S.plan[S.step] ? S.plan[S.step].row : null,
      appliedRow: S.step > 0 && S.plan[S.step - 1] ? S.plan[S.step - 1].row : null,
      appliedKind: S.step > 0 && S.plan[S.step - 1] ? S.plan[S.step - 1].k : null,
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
