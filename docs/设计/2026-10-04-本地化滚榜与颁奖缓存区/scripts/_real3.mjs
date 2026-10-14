/* 地面真相：驱动真实内核逐次 advance()，读 window.__resolver.state 的镜头目标。
   只读，不改代码。用法：node _real.mjs */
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

/* 打开逐次日志（真实 advance 路径） */
window.__resolver.setTrace(true)

const plan = K.getPlan()
K.begin()

/* 手动逐次推进；每步先让 rAF 把动画跑完再采样 */
const tick = () => new Promise(r => setTimeout(r, 0))
const rows = []
let guard = 0
while (guard++ < plan.length * 3) {
  const st = window.__resolver.state
  if (st.step >= st.total) break
  K.advance()
  const a = window.__resolver.state
  rows.push({
    step: a.step, view: a.view, target: a.scrollTarget, cam: a.scroll,
    team: a.focusedTeam,
    kind: plan[a.step - 1] ? plan[a.step - 1].k : null,
    prow: plan[a.step - 1] ? plan[a.step - 1].row : null,
  })
  /* 等动画到位再采（0ms 的 tick 会采到动画中途值，误判成跳变） */
  for (let w = 0; w < 30; w++) {
    await new Promise(r => setTimeout(r, 60))
    const st2 = window.__resolver.state
    if (!st2 || st2.scrollGap < 0.02) break
  }
}

console.log(`实际推进 ${rows.length} 次（plan ${plan.length} 步）\n`)

/* 镜头目标序列 */
let prev = null
const jumps = []
rows.forEach((r, i) => {
  if (prev !== null && Math.abs(r.target - prev) > 2) {
    jumps.push({ i, prev, now: r.target, d: r.target - prev, ...r })
  }
  prev = r.target
})
const down = jumps.filter(j => j.d < 0).length
console.log(`镜头目标跳变（|Δ|>2 行）: ${jumps.length} 次   往榜底 ${down} / 往榜首 ${jumps.length - down}`)
jumps.slice(0, 18).forEach(j =>
  console.log(`  #${j.i} step${j.step} ${j.view} ${j.kind} ${nm(j.team)} planRow=${j.prow}  target ${j.prev}→${j.now} (${j.d > 0 ? '+' : ''}${j.d})`))

/* 排除 award 步 */
let p2 = null
const j2 = []
rows.forEach((r, i) => {
  if (r.kind === 'award') { p2 = r.target; return }
  if (p2 !== null && Math.abs(r.target - p2) > 2) j2.push({ i, prev: p2, ...r })
  p2 = r.target
})
console.log(`\n排除 award 步后的跳变: ${j2.length} 次`)
j2.slice(0, 14).forEach(j =>
  console.log(`  #${j.i} step${j.step} ${j.kind} ${nm(j.team)} planRow=${j.prow}  target ${j.prev}→${j.target} (${j.d > 0 ? '+' : ''}${j.d})`))

/* 单调性 */
let inc = 0, dec = 0
for (let i = 1; i < rows.length; i++) {
  if (rows[i].target > rows[i - 1].target) inc++
  else if (rows[i].target < rows[i - 1].target) dec++
}
console.log(`\ntarget 序列：上升 ${inc} / 下降 ${dec} / 不变 ${rows.length - 1 - inc - dec}`)
console.log(`target 范围: ${Math.min(...rows.map(r => r.target))} ~ ${Math.max(...rows.map(r => r.target))}`)

/* 真实逐次日志条数 */
const tr = window.__resolver.getTrace()
console.log(`\n真实 advance 日志: ${tr ? tr.length : 0} 条`)

K.destroy(); process.exit(0)