import { chromium } from 'playwright-core'

/**
 * 守住「自动播放的节奏」。
 *
 * 曾经的 bug：帧循环里 `if (S.auto) advance()` —— **每帧推进一步**，
 * 等于 60 步/秒，87 步的榜 1.5 秒放完，什么都看不清。
 *
 * 正确节奏应该是两段：
 *   ① 等动画到位（行和镜头停稳）—— 观众"看"的时间
 *   ② 再停 STEP_HOLD_MS —— 教练"念"的时间
 * 整段时长应随 speed 档位等比缩放。
 *
 * 判据：实测每步真实耗时，与 stepHoldMs + 动画时长比较。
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

const S = () => page.evaluate(() => (window.__resolver ? window.__resolver.state : null))
const reset = async () => {
  await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
  await page.waitForTimeout(2000)
}
const setSpeed = async (times) => {
  // speedUp 是 ×1.5 连击
  for (let i = 0; i < times; i++) {
    await page.evaluate(() => { const b = document.querySelector('.resolver-root #bSpeed'); b && b.click() })
    await page.waitForTimeout(120)
  }
  return (await S()).speed
}
const setAuto = async (on) => {
  await page.evaluate((v) => {
    const b = document.querySelector('.resolver-root #bAuto')
    if (b && b.getAttribute('aria-pressed') !== String(v)) b.click()
  }, on)
  await page.waitForTimeout(300)
}

console.log('=== 自动播放节奏 ===')
await reset()
let s0 = await S()
console.log('初始:', JSON.stringify({ step: s0.step, total: s0.total, speed: s0.speed, hold: s0.stepHoldMs }))

// ── 1. speed=1 时的每步耗时 ──
await setAuto(true)
const t0 = Date.now()
let lastSteps = 0
const gaps = []
for (let i = 0; i < 24; i++) {
  await page.waitForTimeout(500)
  const s = await S()
  if (s.autoSteps > lastSteps) {
    gaps.push({ at: Date.now() - t0, steps: s.autoSteps })
    lastSteps = s.autoSteps
  }
}
const s1 = await S()
const autoElapsed = Date.now() - t0
await setAuto(false)

const perStep = gaps.length >= 2
  ? (gaps[gaps.length - 1].at - gaps[0].at) / (gaps[gaps.length - 1].steps - gaps[0].steps)
  : 0
console.log(`  ${s1.autoSteps} 步用了 ${autoElapsed}ms，平均 ${perStep.toFixed(0)}ms/步`)
console.log(`  目标停顿 hold=${s1.stepHoldMs}ms（动画到位后还要再停这么久）`)

check('自动播放真的在推进', s1.autoSteps >= 3, `${s1.autoSteps} 步 / ${autoElapsed}ms`)
check('每步耗时 ≥ 停顿时间（不是瞬放）', perStep >= s1.stepHoldMs * 0.8,
  `${perStep.toFixed(0)}ms/步 vs hold ${s1.stepHoldMs}ms`)
check('每步耗时在合理观感区间（0.8s~4s）', perStep >= 800 && perStep <= 4000,
  `${perStep.toFixed(0)}ms/步`)

// 完整播完要多久
const estTotal = s1.total * perStep
console.log(`  预估播完全部 ${s1.total} 步需 ${(estTotal / 1000).toFixed(0)}s`)
check('87 步不应 1.5 秒放完（>40s）', estTotal > 40000,
  `预估 ${(estTotal / 1000).toFixed(0)}s`)

// ── 2. speed 档位应等比缩放节奏 ──
console.log('\n=== speed 档位 ===')
async function measureAtSpeed(sp) {
  await reset()
  // 从 speed=1 调整到目标档位
  const cur = (await S()).speed
  let clicks = 0
  const target = Math.pow(1.5, sp)
  while (clicks < 8 && Math.abs((await S()).speed - target) > 0.01) {
    if ((await S()).speed < target) await setSpeed(1)
    else await page.evaluate(() => {
      const b = document.querySelector('.resolver-root #bSpeed'); b && b.click()
    })
    clicks++
    await page.waitForTimeout(100)
  }
  const spd = (await S()).speed
  await setAuto(true)
  const tA = Date.now()
  const g0 = (await S()).autoSteps
  await page.waitForTimeout(6000)
  const g1 = (await S()).autoSteps
  const el = Date.now() - tA
  await setAuto(false)
  const per = g1 > g0 ? el / (g1 - g0) : 0
  return { speed: spd, hold: (await S()).stepHoldMs, steps: g1 - g0, per }
}
const slow = await measureAtSpeed(1)
console.log(`  speed=${slow.speed.toFixed(2)}×  停顿 ${slow.hold}ms  ${slow.steps} 步  ${slow.per.toFixed(0)}ms/步`)
const fast = await measureAtSpeed(4)
console.log(`  speed=${fast.speed.toFixed(2)}×  停顿 ${fast.hold}ms  ${fast.steps} 步  ${fast.per.toFixed(0)}ms/步`)

check('speed 档位改变了每步耗时', fast.per > 0 && slow.per > 0 && slow.per > fast.per * 1.5,
  `${slow.per.toFixed(0)}ms → ${fast.per.toFixed(0)}ms`)
check('speed 档位等比缩放停顿', Math.abs(fast.hold * fast.speed - slow.hold * slow.speed) < 50,
  `${slow.hold}ms@${slow.speed.toFixed(2)}× vs ${fast.hold}ms@${fast.speed.toFixed(2)}×`)

await page.screenshot({ path: '/tmp/rc-autoplay.png' })

// 设置页的节奏预估显示
const ctx2 = await browser.newContext({ viewport: { width: 1600, height: 950 } })
const setup = await ctx2.newPage()
await setup.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await setup.waitForTimeout(800)
await setup.locator('#username').fill('admin')
await setup.locator('#password').fill(PASS)
await setup.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await setup.waitForTimeout(2500)
await setup.goto(`${BASE}/rollcall`, { waitUntil: 'networkidle' })
await setup.waitForTimeout(2500)
// 先开播放台，让设置页拿到真实步数
const player = await ctx2.newPage()
await player.goto(`${BASE}/rc-play?slot=1&contest=434`, { waitUntil: 'networkidle' })
await player.waitForTimeout(3000)
await setup.bringToFront()
await setup.waitForTimeout(1500)
// 开自动播放看预估条
const autoBtn = setup.locator('button').filter({ hasText: /自动播放/ }).first()
if (await autoBtn.count()) { await autoBtn.click(); await setup.waitForTimeout(1500) }
const est = await setup.evaluate(() => {
  const els = [...document.querySelectorAll('div')]
  const box = els.find(d => d.innerText && d.innerText.includes('每步停顿')
    && d.className.includes('rounded-md') && d.children.length <= 4)
  return box ? box.innerText.replace(/\s+/g, ' ').trim() : null
})
console.log('\n设置页节奏预估:', est || '(未显示)')
check('设置页显示每步停顿与动画时长', !!est && est.includes('每步停顿'), est ? est.slice(0, 60) : '未找到')
check('播放台打开后显示整场预估', !!est && /整场/.test(est),
  est ? (/整场/.test(est) ? est.match(/整场[^（]*/)[0].trim() : '缺整场预估') : '未找到')
await player.close()
await setup.screenshot({ path: '/tmp/rc-setup-auto.png' })
await ctx2.close()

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
