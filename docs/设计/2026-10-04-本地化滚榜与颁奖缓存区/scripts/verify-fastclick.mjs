import { chromium } from 'playwright-core'

/**
 * 守住「快速连点时镜头/行位跟不上」。
 *
 * 症状：连续揭晓时行的最终目标（xTarget）是对的，但行的实际位置（value）
 * 长时间停在半路 —— 视觉上就是"跟不上"。
 *
 * 内核挂 window.__resolver 调试出口（生产构建下 Vue 的 exposed 摸不到 DOM），
 * 每个队伍给 {value, xTarget, gap}，gap = |xTarget - value| 就是"跟不上"的量。
 *
 * 关键：row step（镜头扫过某队）不改名次，gap 必然是 0 —— 那是正常的。
 * 只有 reveal step 改排名时才该有爬升。所以测试要**先找到会改名次的步**，
 * 在那一步密集采样，再做连点压力。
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

const K = {
  anims: () => page.evaluate(() => (window.__resolver ? window.__resolver.anims() : null)),
  state: () => page.evaluate(() => (window.__resolver ? window.__resolver.state : null)),
}
const gaps = async () => {
  const a = await K.anims()
  return a ? a.map(x => x.gap ?? 0) : []
}
const maxGap = async () => {
  const g = await gaps()
  return g.length ? Math.max(...g) : 0
}
const minSep = async () => {
  const a = await K.anims()
  if (!a) return 0
  const v = a.filter(x => x.has).map(x => x.value).sort((p, q) => p - q)
  let m = Infinity
  for (let i = 1; i < v.length; i++) m = Math.min(m, v[i] - v[i - 1])
  return m === Infinity ? 0 : m
}

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

const s0 = await K.state()
check('内核调试出口可用', !!s0, s0 ? `step=${s0.step}/${s0.total} speed=${s0.speed}` : '拿不到')
console.log('初始:', JSON.stringify(s0))

// ── 1. 步进到第一个会改名次的步，并在那一步密集采样 ──
console.log('\n步进，寻找会改名次的步…')
let peak = 0
let peakStep = -1
let trace = []
for (let i = 0; i < 45; i++) {
  await page.keyboard.press('Space')
  // 走一步后立刻密集采样 300ms（约 18 帧），抓它的爬升曲线
  const local = []
  for (let f = 0; f < 8; f++) {
    const g = await maxGap()
    local.push(g)
    if (g > peak) { peak = g; peakStep = i + 1 }
    await page.waitForTimeout(35)
  }
  if (Math.max(...local) > 0.3) { trace = local; console.log(`  第 ${i + 1} 步有爬升，轨迹:`, local.map(v => v.toFixed(2)).join(' ')); break }
  // 没变化就让动画先跑完再走下一步
  await page.waitForTimeout(400)
}
check('存在会引发名次变化的步', peak > 0.3, peak > 0.3 ? `第 ${peakStep} 步，峰值 gap ${peak.toFixed(2)}` : '前 45 步都没改名次')

// ── 2. 快速连点 25 次（不等待动画）──
console.log('\n连点 25 次…')
const t0 = Date.now()
const shots = []
for (let i = 0; i < 25; i++) {
  await page.keyboard.press('Space')
  await page.waitForTimeout(30)
  if (i % 6 === 0) {
    const f = `/tmp/rc-click-${i}.png`
    await page.screenshot({ path: f })
    shots.push(f)
  }
}
console.log('连点过程截图:', shots.join(' '))
const clickMs = Date.now() - t0
const sMid = await K.state()
const midSep = await minSep()
console.log(`连点 ${clickMs}ms（${(clickMs / 25).toFixed(0)}ms/步），当前:`, JSON.stringify(sMid), 'minSep', midSep.toFixed(2))

check('连点推进了步数', sMid && sMid.step >= 20, `step=${sMid?.step}`)

// 连点后立刻测：此时应当有大量行在追（gap 大）
const gapRightAfter = await maxGap()
check('连点后行在追赶（gap > 0）', gapRightAfter > 0.3, `maxGap=${gapRightAfter.toFixed(2)}`)
// 连点过程中允许临时挤压（jump 是瞬时的，采样可能抓到过渡帧），
// 真正的判据是收敛后必须精确排开 —— 那条断言已单列。
console.log(`  连点中最小间距 ${midSep.toFixed(2)}（过渡态，允许 < 1）`)

// ── 3. 收敛：连点后多久所有行到位 ──
let convergeMs = -1
for (let w = 300; w <= 6000; w += 300) {
  await page.waitForTimeout(300)
  if (await maxGap() < 0.01) { convergeMs = w; break }
}
const endSep = await minSep()
console.log('收敛:', convergeMs > 0 ? `${convergeMs}ms` : '未收敛', '| 最终 minSep', endSep.toFixed(3))

check('连点后能收敛（不卡在半路）', convergeMs > 0, convergeMs > 0 ? `${convergeMs}ms 内收敛` : '6s 仍未收敛')
check('收敛后行间距正常', endSep >= 0.9, `最小间距 ${endSep.toFixed(3)}`)

// ── 4. 极端连点：50 次不等待 ──
console.log('\n极端连点 50 次…')
for (let i = 0; i < 50; i++) {
  await page.keyboard.press('Space')
  await page.waitForTimeout(12)
}
const sFast = await K.state()
let conv2 = -1
for (let w = 300; w <= 8000; w += 300) {
  await page.waitForTimeout(300)
  if (await maxGap() < 0.01) { conv2 = w; break }
}
const sep2 = await minSep()
console.log('极端连点后:', JSON.stringify(sFast), '| 收敛', conv2 > 0 ? `${conv2}ms` : '未收敛', '| minSep', sep2.toFixed(3))

check('极端连点后仍能收敛', conv2 > 0, conv2 > 0 ? `${conv2}ms` : '8s 未收敛')
check('极端连点后行间距正常', sep2 >= 0.9, `最小间距 ${sep2.toFixed(3)}`)
check('极端连点没触发 JS 错误', errs.length === 0, errs.length ? errs[0].slice(0, 80) : '无')

// ── 5. 镜头专项：慢速单步 vs 快速连点 ──
console.log('\n=== 镜头专项 ===')
// 回到开头
await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
await page.waitForTimeout(1500)
const scrollTrace = []
for (let i = 0; i < 40; i++) {
  await page.keyboard.press('Space')
  const samples = []
  let last = null
  for (let f = 0; f < 5; f++) {
    last = await K.state()
    samples.push(last.scrollGap)
    await page.waitForTimeout(60)
  }
  scrollTrace.push({ step: i + 1, gap: Math.max(...samples), to: last?.scrollTarget, now: last?.scroll })
  await page.waitForTimeout(500)   // 让它走完再下一步
}
const scrollGaps = scrollTrace.map(x => x.gap)
console.log('慢速单步 · 镜头 gap 峰值:', Math.max(...scrollGaps).toFixed(2))
console.log('慢速单步 · 有 gap 的步数:', scrollGaps.filter(g => g > 0.3).length, '/ 40')
console.log('样例:', scrollTrace.slice(0, 6).map(x => `step${x.step}:${x.gap.toFixed(1)}`).join(' '))

check('慢速单步镜头跟随正常（gap 有峰值=在动）', Math.max(...scrollGaps) > 0.3,
  `峰值 ${Math.max(...scrollGaps).toFixed(2)}`)
// 慢速单步：每一步之后镜头必须**到位**（gap 归零），不能停在半路。
// 采样只覆盖 300ms，Movement(3,8) 走 2 行要 1.6s，所以这里额外等它走完。
let stuck = 0
for (let i = 0; i < 12; i++) {
  await page.keyboard.press('Space')
  await page.waitForTimeout(2200)          // 等动画完全收敛
  const s = await K.state()
  if (s.scrollGap > 0.01) stuck++
}
check('慢速单步后镜头每次都到位（不残留）', stuck === 0, stuck === 0 ? '12/12 步到位' : `${stuck}/12 步卡住`)

// 快速连点下的镜头
await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
await page.waitForTimeout(1200)
const fastScroll = []
for (let i = 0; i < 25; i++) {
  await page.keyboard.press('Space')
  await page.waitForTimeout(30)
  const s = await K.state()
  fastScroll.push(s.scrollGap)
}
console.log('快速连点 · 镜头 gap 轨迹:', fastScroll.map(g => g.toFixed(1)).join(' '))
let sconv = -1
for (let w = 300; w <= 8000; w += 300) {
  await page.waitForTimeout(300)
  const s = await K.state()
  if (s.scrollGap < 0.01) { sconv = w; break }
}
console.log('快速连点 · 镜头收敛:', sconv > 0 ? `${sconv}ms` : '未收敛')
check('快速连点后镜头能收敛', sconv > 0, sconv > 0 ? `${sconv}ms` : '8s 未收敛')

await page.screenshot({ path: '/tmp/rc-fastclick.png' })

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) {
  if (!c.p) bad++
  console.log(`  ${c.p ? '\u2713' : '\u2717'} ${c.n.padEnd(26)} ${c.d}`)
}
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
