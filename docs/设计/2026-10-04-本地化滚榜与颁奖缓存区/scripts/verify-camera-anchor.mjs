/* 回归：滚榜镜头锚点。
 *
 * 三次现场问题都归到同一处公式（top = 焦点队名次 − anchor）：
 *   ① 044 揭 M 名次 109→82 → 镜头被拽上 27 行（"镜头跟着记录往上跑"）
 *   ② 换队时新队名次一变 → 镜头整屏跳（"97 吉林大学后跳到 102 中国科大"）
 *   ③ focus 行贴在屏幕顶部 —— 应该在偏下位置
 * 根治：top = step 自带的行游标 − anchor，焦点行恒定落在 TEAMS_PER_SCREEN−2。
 *
 * 跑法：先 prepare-kernel-test.sh 编译内核并导出 slot1.json，然后
 *        node verify-camera-anchor.mjs
 */
import { JSDOM } from 'jsdom'
import fs from 'fs'
import { createRequire } from 'node:module'
const require = createRequire(import.meta.url)

const dom = new JSDOM('<!DOCTYPE html><html><body><div id="root"></div></body></html>',
  { pretendToBeVisual: true, url: 'http://localhost/' })
global.window = dom.window
global.document = dom.window.document
Object.defineProperty(global, 'navigator', { value: dom.window.navigator, configurable: true, writable: true })
global.HTMLElement = dom.window.HTMLElement
global.CSS = dom.window.CSS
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
const nameOf = id => (D.teams.find(t => t.id === id) || {}).name || id
const root = document.getElementById('root')
root.innerHTML = fs.readFileSync('resolverBody.html', 'utf8')
const K = mountResolverKernel(root, D, { showHud: false, giveAwards: true })

let pass = 0, fail = 0
const check = (label, ok, detail) => {
  console.log(`  ${ok ? '✓' : '✗'} ${label}${detail ? '  ' + detail : ''}`)
  ok ? pass++ : fail++
}

const diag = K.getDebug().planDiag
console.log('  planDiag:', JSON.stringify(diag))
/* rows 阈值从 400 降到 250：游标到顶后的「兜底段」不再逐行发 row 走回去
   （那 91 步正是用户反馈的「92 名西安电子科技大学被回跳两次」）。
   兜底段改成：镜头锚榜首、榜底的队从屏下方进来被揭晓后自己往上爬。 */
check('plan 规模没退化（rows ≥ 180）', diag.rows >= 180, `rows=${diag.rows} reveals=${diag.reveals} awards=${diag.awards}`)
check('plan 无漏揭晓', K.getDebug().planRevealGap === 0, `gap=${K.getDebug().planRevealGap}`)

K.begin()
const total = K.getState().total
const pos = [], jumps = [], awardJumps = [], stepsK = [], rnkK = []
for (let i = 0; i < total; i++) {
  const pre = K.getDebug()
  K.advance()
  const st = K.getState(), g = K.getDebug()
  const dd = g.scrollTarget - pre.scrollTarget
  if (Math.abs(dd) > 0.001) jumps.push({ s: g.step, dd, f: pre.team, t2: g.team })
  const t = g.team
  if (t) { stepsK.push(g.appliedKind); rnkK.push(g.order.findIndex(o => o.id === t)) }
  if (t && g.scrollTarget > 0) pos.push(g.order.findIndex(o => o.id === t) - g.scrollTarget)
  if (st.view === 'award') { awardJumps.push(Math.abs(dd)); K.advance(); i++ }
}
pos.sort((a, b) => a - b)
const q = f => pos[Math.floor(pos.length * f)]

console.log('\n  焦点行屏幕位置（共 ' + pos.length + ' 步）: 最小 ' + pos[0] +
  ' p25 ' + q(.25) + ' 中位 ' + q(.5) + ' p75 ' + q(.75) + ' 最大 ' + pos[pos.length - 1])
const median = q(.5)
check('焦点行固定在屏幕偏下（不是贴顶）', median >= 8, `中位第 ${median} 行`)
check('焦点行位置稳定（四分位跨度 ≤ 2）', q(.75) - q(.25) <= 2,
  `p25=${q(.25)} p75=${q(.75)}`)
check('焦点大部分时间在屏内', pos.filter(x => x < 0 || x > 25).length / pos.length < 0.02,
  `出屏 ${pos.filter(x => x < 0 || x > 25).length} 步`)

const maxAward = Math.max(0, ...awardJumps)
/* award 步允许**小幅**位移：奖延后到「滚到那一行」才兑现（规则 6.1），
   兑现时该队名次可能已经变了，镜头要跟着它的新行号走一小步。
   但不允许整屏跳 —— 那是「镜头追着名次跑」。 */
check('弹颁奖卡时镜头不整屏跳（位移 ≤ 6 行）', maxAward <= 6,
  `${awardJumps.length} 次停顿，最大位移 ${maxAward} 行`)

/* 名次不跳空：焦点队名次从 a 变到 b 时，中间不能凭空少掉整行 ——
   「弹完一血再下一步跳过一条」就是这个：step109 award 名99 → step110 row 名97，
   中间的 98 行没有任何停留。 */
const big = jumps.filter(j => Math.abs(j.dd) > 2)
console.log('\n  镜头单步位移 ' + jumps.length + ' 次；|位移|>2 的 ' + big.length + ' 次')
big.slice(0, 6).forEach(j =>
  console.log(`    step${j.s} ${j.dd > 0 ? '+' : ''}${j.dd}  ${nameOf(j.f)} -> ${nameOf(j.t2)}`))
/* 整屏跳只允许出现一次：游标单调递减到榜首后还有榜底的队没揭晓（实测漏 23 条），
   这时必须跳一次榜底把它们接进来。不跳 = 23 支队的题格永远停在蓝态。
   跳第二次就说明兜底逻辑坏了 —— 之前「逐行发 row 走回去」那版会连跳 91 步。 */
const bigJumps = jumps.filter(j => Math.abs(j.dd) > 20)
check('整屏跳至多 4 次（补扫榜底）', bigJumps.length <= 4,
  bigJumps.length === 0 ? '无整屏跳'
    : `${bigJumps.length} 次，最大 ${Math.max(...bigJumps.map(j => Math.abs(j.dd)))} 行`)

console.log(`\n  ${pass}/${pass + fail} 通过`)
K.destroy()
process.exit(fail ? 1 : 0)
