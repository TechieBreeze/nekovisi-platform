import { chromium } from 'playwright-core'

const BASE = 'http://127.0.0.1:8800'
const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push(e.message))

await page.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await page.locator('#username').fill(process.env.ROLLCALL_USER)
await page.locator('#password').fill(process.env.ROLLCALL_PASSWORD)
await page.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await page.waitForTimeout(2500)

// ── 规则 8.3：设置页的预计播放时长 ──
await page.goto(`${BASE}/rollcall`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)
const eta = await page.evaluate(() => {
  const t = document.body.innerText
  // 找含「预计」/「预估」的整段文字
  const m = t.match(/[^\n]*(预计|预估|要念|总时长|全程)[^\n]*/g)
  return m
})
console.log('【规则 8.3】设置页时长预估文案:', JSON.stringify(eta))

// 选槽位 1（卡片 radio），让 total 有值
const slot = page.locator('[role=radio]').filter({ hasText: '槽位 1' }).first()
if (await slot.count()) {
  await slot.click()
  await page.waitForTimeout(2000)
  const eta2 = await page.evaluate(() => {
    const t = document.body.innerText
    return t.match(/[^\n]*(预计|预估|要念|总时长|全程|步)[^\n]*/g)
  })
  console.log('【规则 8.3】选槽位 1 后:', JSON.stringify(eta2))
} else {
  console.log('【规则 8.3】没找到「槽位 1」卡片')
}
await page.screenshot({ path: '/tmp/setup-eta.png', fullPage: false })

// ── 规则 1.4 / 不变量 11：去播放台量行位置 vs 名次是否倒挂 ──
await page.goto(`${BASE}/rc-play?slot=1&contest=434`, { waitUntil: 'networkidle' })
await page.waitForTimeout(3500)
await page.evaluate(() => { document.querySelector('.resolver-root #bBegin')?.click() })
await page.waitForTimeout(2000)

let inverted = 0, checked = 0, midFlight = 0
const samples = []
for (let i = 0; i < 90; i++) {
  const m = await page.evaluate(() => {
    const rows = [...document.querySelectorAll('.row')]
    if (!rows.length) return null
    const pos = new Map()
    rows.forEach((r, idx) => {
      const rect = r.getBoundingClientRect()
      const rk = parseInt((r.querySelector('.rank')?.textContent || '0').trim(), 10)
      pos.set(r, { top: rect.top, rk, idx })
    })
    /* 只看屏幕上**完整可见**的行。
       ⚠️ 必须用实际视口高度（innerHeight），写死 1080 会在 1000 高的视口里
       把行过滤成不连续的子集，排序后跟真实视觉顺序对不上 → 假「倒挂」。
       上一个版本用 1080，在 1000 高的视口下报了 86 步倒挂，实际顺序
       110,111,...,120 严格递增（用真实视口高度重测为 0 倒挂）。 */
    const H = window.innerHeight
    const vis = rows.map((r, idx) => ({ ...pos.get(r), el: r }))
      .filter(x => x.top > 0 && x.top + 83 <= H)
      .sort((a, b) => a.top - b.top)
    /* 名次必须严格递增。⚠️ 行的 transform 是**行动画**在动（按名次绝对定位），
       采样早于动画结束会看到「中间态」—— 刚揭晓的队伍还在从旧名次飞向新名次，
       视觉上就插在错的位置。必须等行动画停稳再判定，
       否则会把动画中途态误判成「倒挂」。
       用内核自己的动画目标值来判断是否已到位：目标名次 == 视觉位置对应名次。 */
    const st = window.__resolver.state
    const anims = window.__resolver.anims ? window.__resolver.anims() : []
    let moving = 0
    for (const a of anims) {
      if (Math.abs(a.value - a.xTarget) > 0.05) moving++
    }
    let inv = 0
    for (let k = 1; k < vis.length; k++) if (vis[k].rk <= vis[k - 1].rk) inv++   /* 严格递增 */
    const f = document.querySelector('.row.focus')
    return {
      visible: vis.length, invertedPairs: inv, moving,
      order: vis.map(x => x.rk).join(' '),
      focusRk: f ? parseInt((f.querySelector('.rank')?.textContent || '0').trim(), 10) : null,
    }
  })
  if (m) {
    checked++
    if (m.invertedPairs > 0) {
      /* 动画还在动 → 只是中途态，不算倒挂 */
      if (m.moving > 0) { midFlight++; continue }
      inverted++
      if (samples.length < 5) samples.push(m)
    }
  }
  await page.keyboard.press('Space')
  await page.waitForTimeout(220)
  const v = await page.evaluate(() => window.__resolver.state.view)
  if (v === 'award') { await page.keyboard.press('Space'); await page.waitForTimeout(300) }
}

console.log(`\n【不变量 11】检查 ${checked} 步，行位置倒挂的步数: ${inverted}` +
  `（另有 ${midFlight} 步是动画中途态，已排除）`)
if (samples.length) samples.forEach(s => console.log('  倒挂样本:', s.order, '焦点名次', s.focusRk))
console.log(`  可视行数样例: ${samples.length ? samples[0].visible : '?'}`)

const ok = inverted === 0 && errs.length === 0
console.log(`\n${ok ? '✓ 通过' : '✗ 失败'}：不变量 11「可见行名次严格递增」${ok ? '' : `（倒挂 ${inverted} 步，页面错误 ${errs.length}）`}`)
console.log('页面错误:', errs.slice(0, 3))
if (!ok) process.exitCode = 1
await browser.close()
