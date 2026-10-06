/* 采集真实播放的逐次日志。
 *
 * 为什么需要这个：之前所有排查都用 jsdom 推演轨迹（自己循环调 K.advance()），
 * 那是**模拟**——真实 advance() 里 award 卡会消耗额外次数、popAward 弹的是
 * plan[S.step]（已渲染的下一步）而不是刚应用的那步。两者行为不同，于是我
 * 一直在追一个线上不存在的影子（用户反馈「跳过一条」「回跳两次」都复现不出来）。
 *
 * 这个脚本开的是内核里的 trace 开关（window.__resolver.setTrace(true)），
 * 记的是**真实路径**：每次 advance（键盘 / 自动播放都算）一条。
 *
 * 跑法：
 *   export ROLLCALL_PASSWORD=...   # 平台登录密码
 *   node capture-trace.mjs                    # 逐次点击到结尾，导出 play-trace.json
 *   node capture-trace.mjs --clicks 150       # 只点 150 次
 *   node capture-trace.mjs --out my.json
 *   node capture-trace.mjs --analyze           # 只做「跳过 / 回跳」分析，不导全量
 */
import { chromium } from 'playwright-core'
import fs from 'fs'

const BASE = process.env.ROLLCALL_BASE || 'http://43.142.59.245:8800'
const URL = process.env.ROLLCALL_URL || `${BASE}/rc-play?contest=434&slot=1&awards=true`
const arg = (f, d) => { const i = process.argv.indexOf(f); return i >= 0 ? process.argv[i + 1] : d }
const has = f => process.argv.includes(f)
const CLICKS = +arg('--clicks', 1e9)
const OUT = arg('--out', 'play-trace.json')

const b = await chromium.launch({
  executablePath: '/usr/bin/google-chrome',
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
})
const pg = await (await b.newContext({ viewport: { width: 1920, height: 1080 } })).newPage()

await pg.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await pg.locator('#username').fill('admin')
await pg.locator('#password').fill(process.env.ROLLCALL_PASSWORD)
await pg.locator('button[type=submit]').click()
await pg.waitForURL(u => !u.pathname.includes('login'), { timeout: 20000 })

await pg.goto(URL, { waitUntil: 'networkidle' })
await pg.waitForFunction(() => !!window.__resolver, { timeout: 20000 })
await pg.waitForTimeout(2000)

/* 队名表：让日志里能直接看到中文队名 */
const names = await pg.evaluate(() =>
  window.__resolver.state.teams ? Object.fromEntries(window.__resolver.state.teams.map(t => [t.id, t.name])) : {})

/* ★ 打开内核的逐次日志 */
const hasTrace = await pg.evaluate(() => typeof window.__resolver.setTrace === 'function')
if (!hasTrace) {
  console.error('✗ 内核没有 setTrace —— 前端 dist 不是最新，重新 npm run build + docker cp')
  await b.close()
  process.exit(1)
}
await pg.evaluate(() => window.__resolver.setTrace(true))
console.log('已开启内核逐次日志')

/* 逐次点击。每点一次都等一小帧，让 rAF 跑一拍（模拟真实点击的间隔）。 */
let n = 0
while (n < CLICKS) {
  const done = await pg.evaluate(() => {
    const S = window.__resolver.state
    return S.step >= S.total - 1
  })
  if (done) break
  await pg.keyboard.press('Space')
  await pg.waitForTimeout(120)   /* 真实点击间隔；也让动画走一点 */
  n++
  const st = await pg.evaluate(() => window.__resolver.state)
  if (st.view === 'award') {   /* 弹卡时也要点掉 */
    await pg.keyboard.press('Space')
    await pg.waitForTimeout(120)
    n++
  }
}

const trace = await pg.evaluate(() => window.__resolver.getTrace() || [])
const state = await pg.evaluate(() => {
  const S = window.__resolver.state
  return { step: S.step, total: S.total, view: S.view }
})
console.log(`\n采集到 ${trace.length} 次推进，最终 step ${state.step}/${state.total}`)

/* ── 分析：跳过 / 回跳 ──────────────────────────────────────
   判定依据是 02-滚榜规则.md：
     规则 2.4  有待揭晓内容的队必须先有 row 停留再揭晓（不能"跳过"）
     规则 2.1  单向推进，游标不回头（不该出现"回跳"） */
const nm = id => (names && names[id]) || id
const rows = trace.map(t => ({
  n: t.n,
  from: t.before, to: t.after,
  consumed: t.consumed, kind: t.consumedKind,
  cTeam: t.consumedTeam, cRow: t.consumedRow,
}))

console.log('\n=== 焦点轨迹（前 40 次）===')
rows.slice(0, 40).forEach(r => {
  const dir = r.to.row >= 0 && r.from.row >= 0 ? (r.to.row < r.from.row ? '↑' : r.to.row > r.from.row ? '↓' : ' ') : ' '
  console.log(`  #${String(r.n).padStart(3)} ${String(r.kind || '-').padEnd(6)} ${dir} `
    + `${nm(r.from.team).padEnd(12)} 名${String(r.from.row + 1).padStart(4)} -> `
    + `${nm(r.to.team).padEnd(12)} 名${String(r.to.row + 1).padStart(4)} `
    + ` 镜头${String(Math.round(r.from.scroll)).padStart(3)}->${String(Math.round(r.to.target)).padStart(3)}`
    + (r.to.view === 'award' ? '  ←AWARD' : ''))
})

/* 跳过：某支队的**题格**被揭晓时，屏幕上没有先停留过它。
   判据用 plan 的 row 值：连续两次揭晓的 cRow 必须能被 row 停留覆盖 ——
   也就是「这支队上一次出现（row 或 reveal）时名次」与「本次 cRow」一致，
   中间若被别的队抢占了同名次行而它没再出现，就是被跳过。 */
const lastSeenAt = new Map()          // team -> {n, row}
const jumps = []                       // 「离开后又回来」之前，先看有没有队伍被完全跳过
const revealedTeams = new Set()
for (const r of rows) {
  if (r.kind === 'reveal' && r.cTeam) {
    const prev = lastSeenAt.get(r.cTeam)
    if (prev && prev.row !== r.cRow) {
      jumps.push({ team: r.cTeam, from: prev.row, to: r.cRow, n: r.n, gap: r.n - prev.n })
    }
    revealedTeams.add(r.cTeam)
  }
  if (r.to.team) lastSeenAt.set(r.to.team, { n: r.n, row: r.to.row })
}
/* 真正被跳过 = 它的题格揭晓了，但 plan 序列里从没给过它 row 停留 */
const rowedTeams = new Set(rows.filter(r => r.kind === 'row').map(r => r.cTeam))
const noRowReveal = rows.filter(r => r.kind === 'reveal' && r.cTeam && !rowedTeams.has(r.cTeam))
console.log(`\n=== 跳过（揭晓过但全程没有 row 停留）: ${noRowReveal.length} 队次 ===`)
noRowReveal.slice(0, 10).forEach(r =>
  console.log(`  #${r.n} ${nm(r.cTeam)} 名${r.cRow + 1}`))
console.log(`\n=== 名次跳变（同一支队两次出现时名次不同）: ${jumps.length} 处 ===`)
jumps.slice(0, 10).forEach(j =>
  console.log(`  ${nm(j.team)}  名${j.from + 1} -> 名${j.to + 1}  在 #${j.n}（间隔 ${j.gap} 次）`))

/* 回跳：同一支队离开后又回来 */
const lastAt = new Map()
const backs = []
for (let i = 0; i < rows.length; i++) {
  const t = rows[i].to.team
  if (t && lastAt.has(t)) {
    const j = lastAt.get(t)
    const others = [...new Set(rows.slice(j + 1, i).map(x => x.to.team))].filter(x => x && x !== t)
    if (others.length) backs.push({ team: t, at: j, back: i, gap: i - j - 1 })
  }
  if (t) lastAt.set(t, i)
}
console.log(`\n=== 回跳（同一支队离开后又回来）: ${backs.length} 处 ===`)
backs.slice(0, 10).forEach(x =>
  console.log(`  ${nm(x.team)}  #${x.at + 1} -> #${x.back + 1}  间隔 ${x.gap} 次`))

/* 镜头下移段 */
const runs = []
let cur = null
for (let i = 1; i < rows.length; i++) {
  const d = rows[i].to.target - rows[i - 1].to.target
  if (d > 0.5) { if (!cur) cur = { from: i - 1, len: 0, sum: 0 }; cur.len++; cur.sum += d }
  else if (cur) { runs.push(cur); cur = null }
}
if (cur) runs.push(cur)
runs.sort((a, b) => b.len - a.len)
console.log(`\n=== 镜头下移段: ${runs.length} 段，最长 ${runs.length ? runs[0].len : 0} 次 ===`)
runs.slice(0, 6).forEach(r => console.log(`  #${rows[r.from].n}-${rows[r.from + r.len].n}  ${r.len} 次，合计 +${r.sum.toFixed(0)} 行`))

if (!has('--analyze')) {
  fs.writeFileSync(OUT, JSON.stringify({ url: URL, plan: state.total, trace }, null, 1))
  console.log(`\n完整日志已写入 ${OUT}（${trace.length} 条）`)
}
await b.close()
process.exit(0)
