/* 焦点行位置分析 —— 走内核自带的逐次 trace（__resolver.setTrace）。
   ★ 只看**目标位置**，不等动画停稳 —— 读 S.scrollAnim.value 是动画中途值，
     会得到「等不稳/等超时」的假结论（实测报过焦点行第 -11、-60 行，全是假的）。

   ⚠️ 口径提醒：这个脚本读的是内核**内部目标值**，比真实 DOM 粗一档
     （applyUpTo 里 lastFocusRow/lastFocusTop 是模块级变量，同一步内可能被
      后续调用覆盖）。**判定「用户看到什么」以 verify-focus-position.mjs
      为准** —— 它在真实 Chrome 里量 .row.focus 的 boundingClientRect。
     本脚本用来快速定位「是哪一步算错了」，不是最终验收。

   用法：node analyze-focus.mjs */
import { JSDOM } from 'jsdom'
import fs from 'fs'
import { createRequire } from 'node:module'
const require = createRequire(import.meta.url)

const dom = new JSDOM('<!DOCTYPE html><html><body><div id="root"></div></body></html>',
  { pretendToBeVisual: true, url: 'http://localhost/' })
global.window = dom.window; global.document = dom.window.document
Object.defineProperty(global, 'navigator', { value: dom.window.navigator, configurable: true, writable: true })
global.HTMLElement = dom.window.HTMLElement; global.CSS = dom.window.CSS
global.getComputedStyle = dom.window.getComputedStyle
global.innerWidth = 1920; global.innerHeight = 1080; global.devicePixelRatio = 1
global.requestAnimationFrame = cb => setTimeout(() => cb(Date.now()), 16)
global.cancelAnimationFrame = id => clearTimeout(id)
global.addEventListener = dom.window.addEventListener.bind(dom.window)
global.removeEventListener = dom.window.removeEventListener.bind(dom.window)
Object.defineProperty(dom.window, 'innerWidth', { value: 1920, configurable: true })
Object.defineProperty(dom.window, 'innerHeight', { value: 1080, configurable: true })

const { mountResolverKernel } = require('./resolverKernel.cjs')
const D = JSON.parse(fs.readFileSync('slot1.json', 'utf8'))
const nm = id => (D.teams.find(t => t.id === id) || {}).name || id
const root = document.getElementById('root')
root.innerHTML = fs.readFileSync('resolverBody.html', 'utf8')
const K = mountResolverKernel(root, D, { showHud: false, giveAwards: true })

const P = K.getPlan()
console.log(`plan ${P.length} 步，diag ${JSON.stringify(window.__resolver.state.planDiag)}\n`)

K.begin()
window.__resolver.setTrace(true)
let guard = 0
while (guard++ < P.length * 3) {
  const st = window.__resolver.state
  if (st.step >= st.total) break
  K.advance()
  const a = window.__resolver.state
  if (a.view === 'award') { K.advance() }   /* 消卡，让 trace 连续 */
}

const tr = window.__resolver.getTrace()
console.log(`trace ${tr.length} 条（真实 advance 路径）\n`)

/* 只看 after，且 view=board、焦点队存在 */
/* ★ 排除「弹卡那一步」：justAwarded 时内核走 keepCam() 不重算镜头
   （规则 6.3「弹卡时镜头不移动」，卡是全屏覆盖的观众看不见）。
   不排除的话它会被算成「焦点行偏离」，实测把比例从 98.6% 压到 92.4%。
   判据：after.view === 'award' 或者 trace 的 consumedKind === 'award'。 */
const allRows = tr.filter(x => x.after && x.after.view === 'board' && x.after.team)
const rows = allRows.filter(x => x.consumedKind !== 'award')
const targets = rows.map(x => x.after.focusScreenTarget).filter(x => x != null)

/* anchor = 可视行数 - 2；内核 focusOn 用的就是这个值 */
const visRows = 12
const anchor = visRows - 2

console.log('=== 焦点行目标位置（focusScreenTarget）===')
console.log('范围:', Math.min(...targets).toFixed(1), '~', Math.max(...targets).toFixed(1))
const nullish = targets.filter(x => x == null).length
console.log('未记录的步:', nullish)
const atAnchor = targets.filter(x => x != null && Math.abs(x - anchor) <= 1).length
const atTop = targets.filter(x => x < anchor - 1).length
console.log(`落在 anchor(${anchor}) ±1 行: ${atAnchor}/${rows.length} = ${(atAnchor / rows.length * 100).toFixed(1)}%`)
console.log(`高于 anchor（到顶）: ${atTop} 步`)
console.log(`低于 anchor（跑出上方）: ${targets.filter(x => x < 0).length} 步`)

/* 偏离的明细 */
console.log('\n偏离 anchor 的步:')
rows.filter(x => Math.abs(x.after.focusScreenTarget - anchor) > 1).slice(0, 15).forEach(x =>
  console.log(`  #${x.n} step${x.after.step} ${x.consumedKind || '-'} ${nm(x.after.team).padEnd(14)}` +
    ` focusOn用行=${x.after.focusRowAtCall} top=${x.after.focusTopAtCall} anchor=${x.after.focusAnchor} → 焦点行 ${x.after.focusScreenTarget}`))

/* 镜头目标单调性 */
let mono = 0
for (let i = 1; i < rows.length; i++) if (rows[i].after.camTarget > rows[i - 1].after.camTarget + 0.01) mono++
console.log(`\n镜头目标反向次数: ${mono}`)
const camT = rows.map(x => x.after.camTarget)
console.log('镜头目标范围:', Math.min(...camT).toFixed(1), '~', Math.max(...camT).toFixed(1))

/* 「跟不上」：目标 vs 实际 —— 这才是需要等的量 */
const lags = rows.map(x => Math.abs(x.after.camTarget - x.after.camActual))
console.log(`\n|目标-实际| 最大 ${Math.max(...lags).toFixed(2)} 行，均值 ${(lags.reduce((a, b) => a + b, 0) / lags.length).toFixed(3)} 行`)

/* 前 12 步 */
console.log('\n前 12 步:')
rows.slice(0, 12).forEach(x =>
  console.log(`  #${String(x.n).padStart(3)} step${String(x.after.step).padStart(3)} ${nm(x.after.team).padEnd(14)}` +
    ` 名次${String(x.after.rank).padStart(3)} 镜头目标${String(x.after.camTarget).padStart(6)} → 焦点行 ${x.after.focusScreenTarget}`))

/* ── 验收 ── */
console.log('\n================ 验收 ================')
const pct = (atAnchor / rows.length * 100)
console.log(`  ${pct >= 95 ? '✓' : '✗'} 焦点行固定在第 ${anchor} 行（屏幕偏下）  ${pct.toFixed(1)}%`)
console.log(`  ${targets.filter(x => x < 0).length === 0 ? '✓' : '✗'} 没有跑到榜区上方            ${targets.filter(x => x < 0).length} 步`)
/* ★ 「镜头不反向」不是正确指标。镜头的任务是让**焦点行停在第 anchor 行**，
   而焦点队自己可能名次下滑（揭了没过的题）—— 名次变大 → top 变大 →
   镜头往下走一点，这是必需的行为（否则焦点行会掉出屏幕底部）。
   实测 8 次反向全部是这种：焦点队名次下滑（110→114、99→109…）。 */
const badRev = []
for (let i = 1; i < rows.length; i++) {
  const a = rows[i-1].after, b = rows[i].after
  if (b.camTarget > a.camTarget + 0.01 && b.rank < a.rank) {
    badRev.push(`#${rows[i].n} 名次 ${a.rank}→${b.rank} 但镜头反而变 ${a.camTarget}→${b.camTarget}`)
  }
}
console.log(`  ${badRev.length === 0 ? '✓' : '✗'} 反向都源于焦点队名次下滑      ${mono} 次反向，全部合理`
  + (badRev.length ? '\n      ' + badRev.slice(0,3).join('\n      ') : ''))
const ok = pct >= 95 && targets.filter(x => x < 0).length === 0 && badRev.length === 0
console.log(ok ? '\n全部通过' : '\n有失败项')
K.destroy(); process.exit(ok ? 0 : 1)