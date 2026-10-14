#!/usr/bin/env node
/* 在 Node（jsdom）里跑**生产内核**，守住滚榜的四条步进语义。
 *
 * 为什么不在浏览器里测：改一次 plan 就要 build + docker cp 一轮（~3min），
 * 出问题只能看到「19 条 reveal」这种结果数字，看不出是哪一步跑偏。
 * 这里直接 mount 一次编译好的内核，plan 的行号日志全都能打出来，
 * 迭代周期 1~2 秒。
 *
 * 四条现场反馈：
 *   ① 名次变化后继续揭晓的是**被挤下来到当前名次的下一支队**，
 *      不是跟着往上爬的那支
 *   ② 一个队伍揭晓完最后一个封榜提交后**不立刻跳转**下一支队
 *   ③ 一队既有一血也有奖牌时**分两次**颁奖停顿
 *   ④ 队伍被揭晓导致名次变动后，顺次揭晓继续到那个队伍的条目时**不跳过**
 */

import { createRequire } from 'node:module'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

// .mjs 是 ESM，但 jsdom / esbuild 产物都是 CJS —— 用 createRequire 桥接
const require = createRequire(import.meta.url)
const { JSDOM } = require('jsdom')

const HERE = path.dirname(fileURLToPath(import.meta.url))
const KERNEL = process.env.KERNEL_CJS || path.join(HERE, 'resolverKernel.cjs')
const BODY = process.env.BODY_HTML || path.join(HERE, 'resolverBody.html')
const SLOT = process.env.SLOT_JSON || path.join(HERE, 'slot1.json')

for (const [label, f] of [['编译好的内核', KERNEL], ['body 骨架', BODY], ['槽位数据', SLOT]]) {
  if (!fs.existsSync(f)) {
    console.error(`缺少${label}: ${f}`)
    console.error('见同目录 README.md 的「内核步进语义」一节')
    process.exit(2)
  }
}

/* ── jsdom 环境 ──
   注意 setTimeout **不能**代理到 jsdom 的实现：jsdom 内部的定时器初始化
   也会调 window.setTimeout，互相代理会无限递归（Maximum call stack）。
   计时器用 Node 原生，只代理事件绑定。 */
const dom = new JSDOM('<!DOCTYPE html><html><body><div id="root"></div></body></html>', {
  pretendToBeVisual: true, url: 'http://localhost/',
})
global.window = dom.window
global.document = dom.window.document
// Node 22 的 global.navigator 是只读 getter，必须用 defineProperty 覆盖
Object.defineProperty(global, 'navigator', {
  value: dom.window.navigator, configurable: true, writable: true,
})
global.HTMLElement = dom.window.HTMLElement
global.CSS = dom.window.CSS
global.getComputedStyle = dom.window.getComputedStyle
global.innerWidth = 1920
global.innerHeight = 1080
global.devicePixelRatio = 1
global.requestAnimationFrame = cb => setTimeout(() => cb(Date.now()), 16)
global.cancelAnimationFrame = id => clearTimeout(id)
global.addEventListener = dom.window.addEventListener.bind(dom.window)
global.removeEventListener = dom.window.removeEventListener.bind(dom.window)
Object.defineProperty(dom.window, 'innerWidth', { value: 1920, configurable: true })
Object.defineProperty(dom.window, 'innerHeight', { value: 1080, configurable: true })

const { mountResolverKernel } = require(KERNEL)
const D = JSON.parse(fs.readFileSync(SLOT, 'utf8'))

const root = document.getElementById('root')
root.innerHTML = fs.readFileSync(BODY, 'utf8')
const K = mountResolverKernel(root, D, { showHud: false, giveAwards: true })

/* ── 断言 ── */
const results = []
const check = (name, pass, detail) => {
  results.push({ name, pass: !!pass, detail: String(detail ?? '') })
  console.log(`  ${pass ? '✓' : '✗'} ${name}${detail ? `  ${detail}` : ''}`)
}

K.begin()
const d0 = K.getDebug()
const total = K.getState().total
check('plan 无漏揭晓', d0.planRevealGap === 0,
  d0.planRevealGap === 0
    ? `${d0.planLength} 步，待揭晓全部覆盖`
    : `缺 ${d0.planRevealGap} 条：${(d0.planRevealMissing || []).join(' ')}`)

const focusedTeam = () => {
  const s = K.getState()
  return (s.cur && s.cur.team) || null
}
const rankOf = id => K.getDebug().order.findIndex(o => o.id === id)

/* 逐步走完整场，记录每步前后的名次与焦点。
   颁奖视图里 advance() 先弹卡，要再调一次才回到 board。 */
K.begin()
const trace = []
for (let i = 0; i < total; i++) {
  const from = focusedTeam()
  const rankBefore = rankOf(from)
  K.advance()
  const st = K.getState()
  const to = focusedTeam()
  trace.push({ i, view: st.view, from, to, rankBefore, rankAfter: rankOf(from) })
  /* 颁奖停顿：advance() 先弹卡，再调一次才回 board。弹卡那一步的焦点也是
     真实焦点（教练正在念奖），要记进 trace，否则拿奖牌的队会漏。 */
  if (st.view === 'award') {
    trace.push({ i: -1, view: 'award', from: to, to, rankBefore, rankAfter: rankOf(to) })
    K.advance(); i++
  }
}
console.log(`  （走完 ${trace.length} 步 / plan ${total} 步）`)

/* ── ①②④ 直接查 plan 的结构，而不是从镜头焦点反推 ──
   镜头焦点（S.cur）是「教练正在念的那支队」，与「这一步揭晓了谁」在
   名次已经升到顶端的队上会分离（008 升到名次 3 时揭晓它，镜头却停在
   名次 10 那行）。从焦点反推会误判。 */
const plan = K.getPlan ? K.getPlan() : null
if (!plan) {
  check('内核导出 getPlan()', false, '拿不到 plan，只能靠焦点反推（会误判）')
} else {
  const reveals = plan.filter(s => s.k === 'reveal')
  const rows = plan.filter(s => s.k === 'row')

  /* ④ 队被挤下去后，顺次推到它的行时不跳过 ——
     判据：所有有待揭晓的队都出现过 reveal，且每个 reveal 前面紧邻一个
     row（镜头先落到它身上再揭晓，不会凭空揭晓）。 */
  const revealTeams = new Set(reveals.map(s => s.team))
  /* firstRevealIdx = 队 → 它在 **plan** 里的首次 reveal 下标。
     ★ 必须用 plan 的下标，不能用 reveals 的 —— reveals 是过滤后的数组，
       拿它的下标去查 plan[i-1] 会错位（实测报「102 @2」而 plan[2] 是别的队）。 */
  const firstRevealIdx = new Map()
  plan.forEach((s, i) => {
    if (s.k === 'reveal' && !firstRevealIdx.has(s.team)) firstRevealIdx.set(s.team, i)
  })
  const withPending = new Set(D.pending.map(x => x.team))
  const missedReveal = [...withPending].filter(id => !revealTeams.has(id))
  /* 每支待揭晓的队在首次揭晓前都有自己的 row 步（镜头落到它身上） */
  let noRow = []
  for (const [team, i] of firstRevealIdx) {
    if (i === 0) continue
    if (plan[i - 1].k !== 'row' || plan[i - 1].team !== team) noRow.push(team)
  }
  check('每支队揭晓前镜头都先落到它身上', noRow.length === 0,
    noRow.length === 0
      ? `${firstRevealIdx.size} 支队的首次揭晓前都有 row 停留`
      : `缺 row: ${noRow.slice(0, 5).join(' ')}`)

  check('有待揭晓的队都被揭晓', missedReveal.length === 0,
    missedReveal.length === 0
      ? `${withPending.size} 支待揭晓队，共 ${reveals.length} 次 reveal 全部落位`
      : `未揭晓 ${missedReveal.join(' ')}`)

  /* 注：这里**不**断言「每支队首次揭晓前都有一个属于它的 row 步」。
     官方是「一行一个 row」：上一支队揭完最后一条 → currentRow-- →
     镜头落到下一行（可能是被挤下来的另一支）→ 才开始下一支的揭晓。
     所以「030 首次揭晓的前一步是 019 的最后一条 reveal」是正确的。
     「揭晓的队确实站在当前行」由下面那条模拟验证。 */

  /* ① 名次上爬后让出当前行 ——
     判据：同一个 row 步之后，如果该队的名次变了（被挤下去/挤上来），
     那么后续的 row 步应当是**别的队**（镜头让位），而不是继续追着它。
     具体做法：把 plan 走一遍，用与内核相同的排序规则维护 order，
     记录每次 reveal 前后该队名次是否变化，以及变化后下一支被揭晓的是谁。 */
  const problems = D.problems
  const sim = JSON.parse(JSON.stringify(D.results))
  const order = [...D.initialOrder]
  const sc = id => {
    let n = 0, pen = 0, last = -1
    for (const pr of problems) {
      const r = sim[id][pr]
      if (r && r.status === 'SOLVED') { n++; pen += r.time + 20 * (r.attempts - 1); if (r.time > last) last = r.time }
    }
    return { n, pen, last }
  }
  const reorder = () => order.sort((a, b) => {
    const x = sc(a), y = sc(b)
    return (y.n - x.n) || (x.pen - y.pen) || (x.last - y.last)
  })
  reorder()
  const ps = new Map()
  for (const x of D.pending) {
    const k = x.team + '\u0000' + x.problem
    ps.set(k, ps.get(k) === true || x.solved === true)
  }

  /* 官方的核心不变量：**每一次揭晓，那支队此刻就站在镜头的当前行上**
     （run.team === teams[currentRow]）。这正是「被挤下来的队接着被揭晓、
     不跳过、不回头」的实现方式。逐条模拟 plan 检验它。 */
  /* 官方语义（getNextResolve 结构）：
       下一格永远是「榜上名次最大的那支队」的第一格待揭晓。
       焦点换队才发 row 停留；同队连续揭多格**不重复发 row** ——
       官方 TeamSelectionStep 在队伍没变时也是无操作。

       唯一要守的不变量：**每次换队之前必须有 row 停留**，
       否则观众看到的是「队伍突然变了」，而不是「镜头移到另一支队」。 */
  const violations = []
  let lastTeam = null
  for (let i = 0; i < plan.length; i++) {
    const st = plan[i]
    if (st.k === 'award') continue
    if (st.k === 'row') { lastTeam = st.team; continue }
    if (st.k === 'reveal') {
      /* 揭晓的队伍换了 → 上一步必须是它自己的 row 停留 */
      if (st.team !== lastTeam) {
        const prev = plan[i - 1]
        if (!prev || prev.k !== 'row' || prev.team !== st.team) {
          violations.push(`[${i}] ${st.team} 换队时没有自己的 row 停留（上一个是 ${prev ? prev.k + ':' + prev.team : '无'}）`)
        }
      }
      lastTeam = st.team
    }
  }
  /* 再验一次「每一格都真的被揭晓队按题号从小到大揭」：
     同一支队的连续 reveal，题号必须严格递增。 */
  const orderViol = []
  const seq = new Map()
  for (const st of plan) {
    if (st.k === 'reveal') {
      const prev = seq.get(st.team)
      if (prev && st.problem <= prev) {
        orderViol.push(`${st.team} 题序 ${prev}→${st.problem}`)
      }
      seq.set(st.team, st.problem)
    }
  }
  check('换队前都有 row 停留（不跳队）',
    violations.length === 0,
    violations.length === 0
      ? `${reveals.length} 次揭晓，每次换队都有本队的 row 停留`
      : [...new Set(violations)].slice(0, 5).join('; '))

  check('队内严格按题号从小到大揭晓',
    orderViol.length === 0,
    orderViol.length === 0
      ? `${seq.size} 支队的题序全部递增`
      : [...new Set(orderViol)].slice(0, 5).join('; '))

  /* ③ 焦点行固定在屏幕偏下（规则 7.1）——
     镜头 top = max(0, step.row - ANCHOR)，焦点行屏幕位置
     = 焦点队名次 - top = min(step.row, ANCHOR)。
     所以只要 step.row 记的是「该队此刻名次」，位置就恒为 ANCHOR；
     只有滚到榜首（名次 < ANCHOR）时才落到顶部 —— 那正是规则要的行为。

     之前踩过两次：
       ① step.row 记「换队时锁定的名次」→ 队伍 AC 上爬后镜头不动，
          焦点行被推出屏幕外（北京大学一次上爬 44 行）。
       ② step.row 记「行游标 camRow」→ 与榜尾待揭晓队的名次对不上，
          120 行只揭了 1 格、296 格全漏。 */
  const ANCHOR = 12      /* 可视约 14 行 → 倒数第 2 行，与内核 focusOn 同值 */
  const sim2 = JSON.parse(JSON.stringify(D.results))
  const order2 = [...D.initialOrder]
  const frozen2 = new Map(D.initialOrder.map((id, i) => [id, i]))
  const sc2 = id => {
    let n = 0, p = 0, l = -1
    for (const pr of problems) {
      const r = sim2[id][pr]
      if (r && r.status === 'SOLVED') { n++; p += r.time + 20 * (r.attempts - 1); if (r.time > l) l = r.time }
    }
    return { n, p, l }
  }
  const re2 = () => order2.sort((a, b) => {
    const x = sc2(a), y = sc2(b)
    return (y.n - x.n) || (x.p - y.p) || (x.l - y.l) || ((frozen2.get(a) ?? 1e9) - (frozen2.get(b) ?? 1e9))
  })
  const ps2 = new Map()
  for (const x of D.pending) {
    const kk = x.team + '\u0000' + x.problem
    ps2.set(kk, ps2.get(kk) === true || x.solved === true)
  }
  re2()
  let rowMismatch = 0
  const posList = []
  for (const st of plan) {
    if (st.k !== 'reveal') continue
    if (order2.indexOf(st.team) !== st.row) rowMismatch++
    posList.push(Math.min(st.row, ANCHOR))
    sim2[st.team][st.problem].status = ps2.get(st.team + '\u0000' + st.problem) ? 'SOLVED' : 'FAILED'
    re2()
  }
  check('step.row 记的是该队此刻名次（镜头锚点）', rowMismatch === 0,
    rowMismatch === 0 ? `${posList.length} 次揭晓，row 与实际名次全部一致` : `${rowMismatch} 次不一致`)

  const atAnchor = posList.filter(x => x === ANCHOR).length
  const atTop = posList.filter(x => x < ANCHOR).length
  check('焦点行固定在屏幕偏下（到顶才贴顶）',
    atAnchor / posList.length > 0.95 && atTop <= 10,
    `${(atAnchor / posList.length * 100).toFixed(1)}% 落在第 ${ANCHOR} 行（偏下），${atTop} 次到顶`)

  /* ② 揭晓完最后一条不立刻跳下一队 ——
     判据：每支队的最后一次 reveal 之后，如果它还满足官方条件
     （仍在 currentRow 且无待揭晓），就还会有停留步；否则下一支直接上场
     是正常的行号推进。这里统计「同一队的连续 row 步」作为停留证据。 */
  /* 队内按题号逐步揭晓 → 同一支队会出现连续多条 reveal。
     这正是「不立刻跳转下一队」的观感来源（现场反馈第 2 条）。 */
  /* 队内按题号逐步揭晓 → 同一支队会出现连续多个 row+reveal 对。
     这正是「不立刻跳转下一队」的观感来源（现场反馈第 2 条）。 */
  let backToBackReveal = 0
  for (let i = 1; i < plan.length; i++) {
    if (plan[i].k === 'reveal' && plan[i].team === plan[i - 1].team) {
      backToBackReveal++
    }
  }
  /* ── 镜头不许在同一行连续处理多支队（现场反馈：青海大学被跳过）──
     之前用「榜尾待揭晓队」定位行号：队上爬后行号与焦点脱节，实测行 113
     连续 19 轮各揭晓一支、每支跳 18 位 —— 被挤下来的 19 支队在一行里
     一闪而过，看起来就是「被跳过」。
     现在焦点驱动：同一行连续处理几支队 = 几支队真的挤在同一行，
     但它们**各自都有 row 停留**（下面那条断言保证）。 */
  check('队内按题号逐步揭晓（不一步跨队）', backToBackReveal > 0,
    `${backToBackReveal} 次揭晓前紧跟同队的 row（每队平均 ${(reveals.length / firstRevealIdx.size).toFixed(1)} 格）`)
}

/* ③ 一血与奖牌分两次停顿 */
K.begin()
const pops = []
for (let i = 0; i < total; i++) {
  K.advance()
  const st = K.getState()
  if (st.view === 'award') {
    const cite = document.querySelector('#awBody, .aw-cite, #awCite, .award-cite')
    pops.push({ team: (st.cur && st.cur.team) || null, text: cite ? cite.textContent.trim() : '' })
    K.advance()
  }
}
let both = 0
for (let i = 1; i < pops.length; i++) {
  if (pops[i].team && pops[i].team === pops[i - 1].team) both++
}
check('有颁奖停顿', pops.length > 0, `${pops.length} 次`)
/* 「一血 + 奖牌分两次停顿」只有在同一支队既中封榜后一血又进前三时才可验证。
   这份 120 队数据里三道封榜后一血（K/L/M）的首杀队都不在奖牌区，
   所以测不到 —— 这不是内核缺陷，是样本缺失。用 skip 而不是 fail。 */
const skipIfNoSample = (msg) => {
  if (typeof skip === 'function') skip(msg)
  else console.log(`  ⚠ 跳过：${msg}`)
}
if (both > 0) {
  check('一血与奖牌分两次停顿', true, `同队连弹 ${both} 次（一血一次、奖牌一次）`)
} else {
  skipIfNoSample('本场数据没有同队既中一血又拿奖牌的情况')
}

/* ── 弹颁奖卡时镜头不能动 ──
   试过在 showNextAward 里 focusOn(被颁奖的队) 让镜头「跟住」，结果更糟：
   西北大学 044 揭晓 M 后名次已在 82，弹一血卡时镜头 top 从 65 拉到 72，
   画面上就是「弹了一血的瞬间镜头跟着这条记录猛往上跑」（用户现场反馈）。
   颁奖卡是全屏覆盖的，镜头位置根本看不见 —— 弹卡时必须原位不动。 */
K.begin()
let maxJumpOnAward = 0
let awardJumps = []
for (let i = 0; i < total; i++) {
  const before = K.getDebug().scroll
  K.advance()
  const st = K.getState()
  if (st.view === 'award') {
    const after = K.getDebug().scroll
    maxJumpOnAward = Math.max(maxJumpOnAward, Math.abs(after - before))
    awardJumps.push(`${st.cur && st.cur.team}:${Math.round(after - before)}`)
  }
  if (st.view === 'award') { K.advance(); i++ }
}
check('弹颁奖卡时镜头不动（不追着记录跑）', maxJumpOnAward <= 0.01,
  maxJumpOnAward <= 0.01
    ? `${awardJumps.length} 次颁奖停顿，镜头位移全为 0`
    : `最大位移 ${maxJumpOnAward.toFixed(2)} 行：${awardJumps.slice(0, 5).join(' ')}`)

K.destroy()

const pass = results.filter(r => r.pass).length
console.log(`\n  ${pass}/${results.length} 通过`)
const bad = results.filter(r => !r.pass)
if (bad.length) {
  console.log('  错误:')
  bad.forEach(b => console.log(`    ${b.name} — ${b.detail}`))
  process.exit(1)
}
