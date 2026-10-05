import { chromium } from 'playwright-core'

/**
 * 守住两条不变量：
 *   1. 滚到底时**每条待揭晓都已揭晓** —— 没有格子停在 PENDING。
 *      （曾经的内层循环 bug：本队一旦往上爬就换队，该队剩余的 PENDING
 *      因为已经 rowed 而永远不再被扫到。）
 *   2. 名次顺序始终合法（解题降序、罚时升序），不出现"乱跳"。
 *      （跳出来的更可能是 jump 阈值把动画切碎，或 order 与 animator 目标脱节。）
 *
 * 数据用槽位 1 的 40 队 / 43 条待揭晓。
 */
const BASE = process.env.ROLLCALL_BASE || 'http://127.0.0.1:8800'
/* 凭据从环境变量读，不要写进版本库：
     ROLLCALL_USER / ROLLCALL_PASSWORD */
const USER = process.env.ROLLCALL_USER || 'admin'
const PASS = process.env.ROLLCALL_PASSWORD
if (!PASS) {
  console.error('缺少 ROLLCALL_PASSWORD 环境变量（见 docs 说明）')
  process.exit(2)
}
const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))

await page.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await page.waitForTimeout(800)
await page.locator('#username').fill(USER)
await page.locator('#password').fill(PASS)
await page.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await page.waitForTimeout(2500)
await page.goto(`${BASE}/rc-play?slot=1&contest=434`, { waitUntil: 'networkidle' })
await page.waitForTimeout(3500)

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

const K = {
  state: () => page.evaluate(() => (window.__resolver ? window.__resolver.state : null)),
  anims: () => page.evaluate(() => (window.__resolver ? window.__resolver.anims() : null)),
  // DOM 里所有格子的状态（class 里的 SOLVED/FAILED/PENDING/空）
  cells: () => page.evaluate(() => {
    const root = document.querySelector('.resolver-root')
    if (!root) return null
    const out = {}
    for (const c of root.querySelectorAll('#rowsInner [class*="cube"], #rowsInner [class*="cell"]')) {
      const cls = c.className || ''
      let st = 'NONE'
      if (/solved|fts|ok\b/i.test(cls)) st = 'SOLVED'
      else if (/fail|rej|wrong|bad/i.test(cls)) st = 'FAILED'
      else if (/pend|blink|wait/i.test(cls)) st = 'PENDING'
      out[st] = (out[st] || 0) + 1
    }
    return out
  }),
}

const s0 = await K.state()
check('调试出口可用', !!s0, s0 ? `step=${s0.step}/${s0.total}` : '拿不到')
console.log('初始:', JSON.stringify(s0))

// ── 1. plan 兜底数 ──
const gv = (await K.state())?.planRevealGap
check('plan 无漏揭晓（兜底数=0）', gv === 0, gv === 0 ? '0 条' : `${gv} 条: ${JSON.stringify((await K.state())?.planRevealMissing)}`)

// ── 2. 一路 advance 到结尾，统计 PENDING 格 ──
console.log('\n一路揭晓到底…')
let guard = 0
while (guard++ < 300) {
  const s = await K.state()
  if (!s || s.step >= s.total) break
  await page.keyboard.press('Space')
  await page.waitForTimeout(18)
}
const sEnd = await K.state()
console.log('终态:', JSON.stringify(sEnd))
check('能推进到结尾', sEnd && sEnd.step >= sEnd.total - 1, `step=${sEnd?.step}/${sEnd?.total}`)

await page.waitForTimeout(2500)
const cellsEnd = await K.cells()
console.log('终态格子统计:', JSON.stringify(cellsEnd))
check('终态没有格子停在 PENDING', cellsEnd && (cellsEnd.PENDING || 0) === 0,
  cellsEnd ? `PENDING=${cellsEnd.PENDING || 0} / ${JSON.stringify(cellsEnd)}` : '读不到格子')

// 内核侧的最终结果表：应当没有 PENDING 状态
// 注意：图例里固定有 "Pending Submission" 字样，那是图例不是状态。
// 必须按 class 判状态。
const stillPending = await page.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  if (!root) return -1
  let n = 0
  for (const c of root.querySelectorAll('#rowsInner *')) {
    const cls = c.className || ''
    if (typeof cls !== 'string') continue
    // 只看题目格：排除图例、统计条
    if (!/cube|cell|prob/i.test(cls)) continue
    if (/pend|blink|wait|unknown/i.test(cls)) n++
  }
  return n
})
check('终态没有格子带 PENDING class', stillPending === 0, `${stillPending} 个`)

// ── 2b. 视图跳变观测：award / splash 视图不该在揭晓途中乱跳 ──
await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
await page.waitForTimeout(1200)
const viewTrail = []
for (let i = 0; i < 60; i++) {
  const s = await K.state()
  if (!s || s.step >= s.total) break
  viewTrail.push(`${s.step}:${s.view}`)
  await page.keyboard.press('Space')
  await page.waitForTimeout(20)
}
// 统计视图切换次数
let switches = 0
for (let i = 1; i < viewTrail.length; i++) {
  const a = viewTrail[i - 1].split(':')[1], b = viewTrail[i].split(':')[1]
  if (a !== b) switches++
}
console.log('\n视图轨迹（前 20）:', viewTrail.slice(0, 20).join(' '))
console.log('视图切换次数:', switches, '/', viewTrail.length, '步')
check('揭晓途中视图不乱跳（切换 ≤ 12 次=颁奖步）', switches <= 12, `${switches} 次`)

// ── 3. 名次顺序：每一步都不能乱跳 ──
console.log('\n回到开头，检查名次顺序…')
await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
await page.waitForTimeout(1500)

let violations = 0
let badRanks = 0
for (let i = 0; i < 30; i++) {
  await page.keyboard.press('Space')
  await page.waitForTimeout(25)
  const a = await K.anims()
  if (!a) continue
  // 1) rank 必须 0..n-1 严格递增（不重不跳号）
  const ranks = a.map(x => x.rank)
  for (let k = 1; k < ranks.length; k++) {
    if (ranks[k] !== ranks[k - 1] + 1) { badRanks++; break }
  }
  // 2) 行位置必须单调不降（名次大的行 y 更大）
  const vals = a.filter(x => x.has).map(x => x.value)
  for (let k = 1; k < vals.length; k++) {
    if (vals[k] < vals[k - 1] - 0.6) { violations++; break }
  }
}
check('名次序列严格 1..n（不跳号不重复）', badRanks === 0, badRanks === 0 ? '全部正常' : `${badRanks}/30 步异常`)
check('行位置与名次一致（不倒挂）', violations === 0, violations === 0 ? '无倒挂' : `${violations}/30 步有行跑到上面去了`)

// ── 3b. 乱跳检测：慢速单步时行位置的跳变不能是"瞬移" ──
console.log('\n=== 乱跳检测（慢速单步，每步等动画走完）===')
await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
await page.waitForTimeout(1500)
const jumps = []
let prev = null
for (let i = 0; i < 50; i++) {
  await page.keyboard.press('Space')
  await page.waitForTimeout(1700)   // 等动画完全收敛
  const a = await K.anims()
  if (!a) continue
  // 按**队 id** 建索引（anims() 是按当前名次排的，直接按顺序比会错位）
  const now = {}
  for (const x of a) if (x.has) now[x.id] = x.value
  if (prev) {
    for (const id of Object.keys(now)) {
      if (!(id in prev)) continue
      const d = Math.abs(now[id] - prev[id])
      if (d > 0.01) jumps.push({ step: i + 1, id, d: Math.round(d * 100) / 100 })
    }
  }
  prev = now
}
// 瞬移的特征：单步位移 = 整整数倍且 > 3（爬升动画最大单步约 0.4）
const teleport = jumps.filter(j => j.d >= 3)
const maxD = jumps.length ? Math.max(...jumps.map(j => j.d)) : 0
console.log('单步位移分布: 最大', maxD, '| ≥3 的瞬移次数:', teleport.length, '/', jumps.length)
console.log('≥3 的明细:', teleport.slice(0, 8).map(j => `step${j.step} 队${j.id} +${j.d}`).join(' '))
check('慢速单步没有瞬移（无 ≥3 行的跳跃）', jumps.length > 0 && teleport.length === 0,
  (jumps.length === 0
    ? '没采到位移样本'
    : (teleport.length === 0
        ? '采到 ' + jumps.length + ' 个位移，最大 ' + maxD
        : teleport.length + ' 次瞬移')))

// ── 4. 快速连点后仍要收敛到整齐状态 ──
console.log('\n快速连点 30 次…')
for (let i = 0; i < 30; i++) { await page.keyboard.press('Space'); await page.waitForTimeout(15) }
await page.waitForTimeout(3000)
const aFast = await K.anims()
const sep = (() => {
  if (!aFast) return 0
  const v = aFast.filter(x => x.has).map(x => x.value).sort((p, q) => p - q)
  let m = Infinity
  for (let k = 1; k < v.length; k++) m = Math.min(m, v[k] - v[k - 1])
  return m === Infinity ? 0 : m
})()
console.log('连点后最小行间距:', sep.toFixed(3))
check('连点后行精确排开（间距=1）', sep >= 0.99, `间距 ${sep.toFixed(3)}`)

// 停在**终态榜单**再截图：先确保走到 step === total，且视图是 board
{
  // 从头走到底，每步都确认到不了就继续
  await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
  await page.waitForTimeout(1500)
  let g2 = 0
  while (g2++ < 400) {
    const s = await K.state()
    if (!s) break
    if (s.step >= s.total - 1 && s.view === 'board') break
    await page.keyboard.press('Space')
    await page.waitForTimeout(20)
  }
  // 如果停在 award 视图，切回 board
  let s2 = await K.state()
  if (s2 && s2.view !== 'board') {
    await page.evaluate(() => { const b = document.querySelector('.resolver-root #bAward'); b && b.click() })
    await page.waitForTimeout(1500)
    s2 = await K.state()
  }
  console.log('\n终态截图前 state:', JSON.stringify(s2))
  check('已到终态且在榜单视图', s2 && s2.step >= s2.total - 1 && s2.view === 'board',
    s2 ? `step=${s2.step}/${s2.total} view=${s2.view}` : '拿不到')
  await page.waitForTimeout(2000)
  await page.screenshot({ path: '/tmp/rc-reveal-complete.png' })
}

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) {
  if (!c.p) bad++
  console.log(`  ${c.p ? '\u2713' : '\u2717'} ${c.n.padEnd(30)} ${c.d}`)
}
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
