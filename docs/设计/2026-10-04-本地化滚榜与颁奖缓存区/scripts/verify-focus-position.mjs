/* 真实浏览器里验证「焦点行固定在屏幕偏下」（规则 7.1）。
   jsdom 的视口和布局与真实浏览器不同、getBoundingClientRect 全返回 0，
   所以这条只能在 Chrome 里量：读 .row.focus 的真实 boundingClientRect。

   用法：ROLLCALL_PASSWORD=... node verify-focus-position.mjs */
import { chromium } from 'playwright-core'

const BASE = process.env.ROLLCALL_BASE || 'http://127.0.0.1:8800'
const USER = process.env.ROLLCALL_USER || 'admin'
const PASS = process.env.ROLLCALL_PASSWORD
if (!PASS) { console.error('缺少 ROLLCALL_PASSWORD 环境变量（见 docs 说明）'); process.exit(2) }

let fails = 0
const check = (name, ok, detail) => {
  console.log(`  ${ok ? '✓' : '✗'} ${name.padEnd(42)} ${detail || ''}`)
  if (!ok) fails++
}

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })

await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' })
await page.fill('input[name="username"], input[type="text"]', USER).catch(() => {})
await page.fill('input[type="password"]', PASS)
await page.click('button[type="submit"]')
await page.waitForTimeout(2500)

await page.goto(`${BASE}/rc-play?contest=434&slot=1&awards=true`, { waitUntil: 'domcontentloaded' })
await page.waitForTimeout(3000)

/* 开始播放 */
await page.evaluate(() => { const b = document.querySelector('#bBegin'); b && b.click() })
await page.waitForTimeout(1500)

/* 每屏能显示几行（用来算「偏下」应该是第几行） */
const geom = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.resolver-root #rowsInner .row')]
  const box = document.querySelector('.resolver-root #rows')
  const rowH = rows.length ? rows[0].getBoundingClientRect().height : 0
  return { n: rows.length, rowH, boxTop: box ? box.getBoundingClientRect().top : 0,
           boxH: box ? box.getBoundingClientRect().height : 0 }
})
const visRows = Math.floor(geom.boxH / geom.rowH)
const expectRow = visRows - 2                 /* 与内核 focusOn 的 anchor 同值 */
console.log(`视口 1920×1080，榜区高 ${Math.round(geom.boxH)}px，行高 ${geom.rowH.toFixed(1)}px → 可视 ${visRows} 行`)
console.log(`期望焦点行落在第 ${expectRow} 行（可视 ${visRows} 行的倒数第 2 行）\n`)

const samples = []
for (let i = 0; i < 70; i++) {
  const before = await page.evaluate(() => window.__resolver ? window.__resolver.state.step : -1)
  if (before < 0) break
  await page.keyboard.press('Space')
  await page.waitForTimeout(120)
  /* 等镜头和行动画停稳 */
  /* ★ 上限要够大：一次 AC 上爬 20+ 名时行动画要好几秒
     （Movement(5,9) 峰值 ~3 行/秒），等不够就会采到中途态，
     误报成「焦点行飞出屏幕」（step55/56 报第 2 / -11 行就是这个）。 */
  for (let w = 0; w < 90; w++) {
    const done = await page.evaluate(() => {
      const s = window.__resolver.state
      const an = window.__resolver.anims()
      return s.scrollGap < 0.02 && an.every(x => !x.has || Math.abs(x.value - x.xTarget) < 0.02)
    })
    if (done) break
    await page.waitForTimeout(60)
  }
  const s = await page.evaluate(() => {
    const st = window.__resolver.state
    const f = document.querySelector('.resolver-root #rowsInner .row.focus')
    const r = f ? f.getBoundingClientRect() : null
    return { step: st.step, view: st.view, team: st.focusedTeam,
             top: r ? r.top : null, h: r ? r.height : null }
  })
  if (s.view !== 'board' || s.top == null) continue
  const screenRow = Math.round((s.top - geom.boxTop) / geom.rowH)
  samples.push({ ...s, screenRow })
  const st = await page.evaluate(() => window.__resolver.state)
  if (st.step >= st.total - 2) break
}

console.log(`采样 ${samples.length} 步（真实 boundingClientRect）\n`)
if (!samples.length) {
  console.log('没有采到样本 —— 可能在 splash 画面或播放未开始')
  await browser.close(); process.exit(1)
}

const rows = samples.map(s => s.screenRow)
const at = r => rows.filter(x => Math.abs(x - r) <= 1).length
const atExpect = at(expectRow)
const pct = atExpect / rows.length * 100
console.log('焦点行屏幕行号分布:', Math.min(...rows), '~', Math.max(...rows))
console.log(`落在第 ${expectRow} 行(±1) 的: ${atExpect}/${samples.length} = ${pct.toFixed(1)}%`)
const atTop = rows.filter(x => x <= 2).length
console.log(`贴在屏幕顶部(≤2 行)的: ${atTop} 步`)

console.log('\n前 12 步:')
samples.slice(0, 12).forEach(s =>
  console.log(`  step${String(s.step).padStart(4)} 屏幕第 ${String(s.screenRow).padStart(2)} 行  ${s.team}`))

console.log('\n偏离「偏下位置」的步（应只在滚到榜首时出现）:')
samples.filter(s => Math.abs(s.screenRow - expectRow) > 1).slice(0, 12).forEach(s =>
  console.log(`  step${s.step} 第 ${s.screenRow} 行  ${s.team}`))

console.log('\n================ 验收 ================')
check(`焦点行固定在第 ${expectRow} 行（屏幕偏下）`, pct >= 90,
  pct >= 90 ? `${pct.toFixed(1)}% 的步落在这里` : `只有 ${pct.toFixed(1)}%（期望 ≥90%）`)
check('偏离的只出现在滚到榜首时', atTop <= 8,
  atTop <= 8 ? `${atTop} 步贴顶（滚到榜首，符合规则）` : `${atTop} 步贴顶（过多）`)

await browser.close()
console.log(`\n${fails === 0 ? '全部通过' : fails + ' 项失败'}`)
process.exit(fails === 0 ? 0 : 1)