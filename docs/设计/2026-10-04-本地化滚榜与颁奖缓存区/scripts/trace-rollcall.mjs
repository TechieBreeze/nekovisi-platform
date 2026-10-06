/* 滚榜逐步日志 —— 按 step 查「焦点队 / 镜头 / 名次 / 视图」。
 *
 * 用途：现场反馈「某支队被跳过 / 被回跳 / 弹卡后跳了一条」时，先用这个
 * 工具把对应区间的 step 全部打出来，对着规则文档（02-滚榜规则.md）逐条核，
 * 而不是凭印象改代码。前面几轮 blind 改坏就是缺这个。
 *
 * 跑法：
 *   node prepare-kernel-test.sh          # 编译内核 + 导出 slot1.json
 *   node trace-rollcall.mjs              # 全部 step
 *   node trace-rollcall.mjs --from 55 --to 130
 *   node trace-rollcall.mjs --team 029   # 只看某支队出现的 step
 *   node trace-rollcall.mjs --back        # 只看回跳（非连续重复 / 倒退）
 *   node trace-rollcall.mjs --dups        # 只看 row->row 空转
 *   node trace-rollcall.mjs --teamname 西安电子科技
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

const arg = (flag, def) => {
  const i = process.argv.indexOf(flag)
  return i >= 0 ? process.argv[i + 1] : def
}
const has = flag => process.argv.includes(flag)
const FROM = +arg('--from', 0), TO = +arg('--to', 1e9)
const TEAM = arg('--team', null)
const TEAMNAME = arg('--teamname', null)

const diag = K.getDebug().planDiag
console.log('plan:', JSON.stringify(diag))
K.begin()
const total = K.getState().total
const log = []
for (let i = 0; i < total; i++) {
  const g = K.getDebug()
  if (g.team) log.push({
    step: g.step, kind: g.appliedKind, team: g.team,
    row: g.order.findIndex(o => o.id === g.team), tgt: g.scrollTarget, view: g.view,
    stars: 0,
  })
  K.advance()
  const st = K.getState()
  if (st.view === 'award') { K.advance(); i++ }
}

/* 一行 = 一个 step 的人类可读摘要 */
const fmt = x => {
  const tag = x.kind === 'row' ? 'row  ' : x.kind === 'reveal' ? 'reveal' : x.kind === 'award' ? 'AWARD' : '  ?  '
  const cam = String(x.tgt).padStart(3)
  const rnk = String(x.row + 1).padStart(4)
  const onScreen = x.tgt > 0 ? (x.row - x.tgt) : '-'
  return `step ${String(x.step).padStart(4)} ${tag} ${String(nameOf(x.team)).padEnd(14)} 名次${rnk}  镜头行${cam}  在屏第${String(onScreen).padStart(3)}行${x.view === 'award' ? '  ← 颁奖卡' : ''}`
}

if (has('--back')) {
  // 回跳：同一支队非连续出现（中间夹了别的队），或镜头目标连续变大
  console.log('\n=== 非连续回跳（同一支队离开后又回来）===')
  let n = 0
  const lastAt = new Map()
  for (let i = 0; i < log.length; i++) {
    const t = log[i].team
    if (lastAt.has(t)) {
      const j = lastAt.get(t)
      const mid = log.slice(j + 1, i)
      const other = [...new Set(mid.map(x => x.team))]
      if (other.length) {
        n++
        console.log(`  ${t} ${nameOf(t)}  step${log[j].step}(名${log[j].row + 1}) -> step${log[i].step}(名${log[i].row + 1})  中间 ${log[i] - log[j] - 1} 步: ${other.map(nameOf).slice(0, 5).join('/')}`)
      }
    }
    lastAt.set(t, i)
  }
  console.log(`  共 ${n} 处`)
  console.log('\n=== 镜头目标连续变大（往下退）===')
  let runs = [], cur = null
  for (let i = 1; i < log.length; i++) {
    const d = log[i].tgt - log[i - 1].tgt
    if (d > 0.5) { if (!cur) cur = { from: i - 1, len: 0, sum: 0 }; cur.len++; cur.sum += d }
    else if (cur) { runs.push(cur); cur = null }
  }
  if (cur) runs.push(cur)
  runs.sort((a, b) => b.len - a.len)
  console.log(`  ${runs.length} 段，最长 ${runs.length ? runs[0].len : 0} 步`)
  runs.slice(0, 6).forEach(r => console.log(`    step${log[r.from].step}-${log[r.from + r.len].step}  ${r.len} 步，合计 +${r.sum.toFixed(0)} 行`))
} else if (has('--dups')) {
  console.log('\n=== row->row 空转（焦点在同一条记录顿两下）===')
  let n = 0
  for (let i = 1; i < log.length; i++)
    if (log[i].team === log[i - 1].team && log[i].kind === 'row' && log[i - 1].kind === 'row') {
      n++
      if (n <= 20) console.log(`  step${log[i - 1].step}-${log[i].step}  ${nameOf(log[i].team)} 名次${log[i].row + 1}`)
    }
  console.log(`  共 ${n} 处`)
} else {
  let rows = log.filter(x => x.step >= FROM && x.step <= TO)
  if (TEAM) rows = rows.filter(x => x.team === TEAM)
  if (TEAMNAME) rows = rows.filter(x => nameOf(x.team).includes(TEAMNAME))
  console.log(`
共 ${total} 步，输出 ${rows.length} 条`)
  rows.forEach(x => console.log('  ' + fmt(x)))
}
K.destroy()
process.exit(0)
