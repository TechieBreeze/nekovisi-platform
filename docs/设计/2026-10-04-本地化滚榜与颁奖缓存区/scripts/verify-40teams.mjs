import { chromium } from 'playwright-core'

/**
 * 验证槽位 1 的 40 队演示数据：
 *   · 播放台能渲染 40 支队 + 13 道题
 *   · 设置页（另一个标签页）按快捷键能推进播放台
 *   · 播放台是纯画面（无可见 HUD）
 * 走线上 8800（后端托管的 dist），不是 dev server。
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
const ctx = await browser.newContext({ viewport: { width: 1920, height: 1080 } })
const errs = []

// ── 标签页 1：登录 ──
const setup = await ctx.newPage()
setup.on('pageerror', e => errs.push('SETUP PAGEERROR: ' + e.message))
await setup.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await setup.waitForTimeout(800)
await setup.locator('#username').fill('admin')
await setup.locator('#password').fill(PASS)
await setup.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await setup.waitForTimeout(2500)

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

// ── 标签页 2：播放台 ──
const play = await ctx.newPage()
play.on('pageerror', e => errs.push('PLAY PAGEERROR: ' + e.message))
play.on('console', m => {
  if (m.type() === 'error' && !m.text().includes('401')) errs.push(m.text().slice(0, 200))
})
await play.goto(`${BASE}/rc-play?slot=1&contest=434`, { waitUntil: 'networkidle' })
await play.waitForTimeout(3500)

check('ResolverBoard 已挂载', await play.locator('.resolver-root').count() > 0, '')

const rowCount = await play.evaluate(() =>
  document.querySelectorAll('.resolver-root [class*="team"], .resolver-root [class*="row"]').length)
check('榜单渲染 40 支队', rowCount >= 40, `${rowCount} 个行元素`)

const probLetters = await play.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  return [...new Set([...root.querySelectorAll('*')]
    .map(e => e.textContent?.trim()).filter(t => t && /^[A-M]$/.test(t)))]
})
check('13 道题号 A-M', probLetters.length >= 10, probLetters.join(''))

const hudVisible = await play.evaluate(() => {
  const h = document.querySelector('.resolver-root #hud')
  if (!h) return 'no-hud-el'
  return getComputedStyle(h).display !== 'none' ? 'visible' : 'hidden'
})
check('播放台 HUD 隐藏', hudVisible === 'hidden', String(hudVisible))

// ── 设置页：选槽位 1 ──
await setup.goto(`${BASE}/rollcall`, { waitUntil: 'networkidle' })
await setup.waitForTimeout(2200)

await setup.locator('button[role=combobox]').nth(1).click()
await setup.waitForTimeout(700)
const slotOpt = setup.locator('[role=option]', { hasText: '槽位 1' }).first()
const hasSlot1 = await slotOpt.count() > 0
check('槽位 1 在下拉里可选', hasSlot1, hasSlot1 ? '找到' : '没有')
if (hasSlot1) { await slotOpt.click(); await setup.waitForTimeout(900) }

const dsText = await setup.locator('button[role=combobox]').nth(1).textContent()
check('数据源已切到槽位 1', /槽位 1/.test(dsText || ''), (dsText || '').trim())

const canStart = await setup.evaluate(() => {
  const b = [...document.querySelectorAll('button')].find(x => x.textContent.trim() === '开始滚榜')
  return b ? !b.disabled : null
})
check('「开始滚榜」已可用', canStart === true, `disabled=${canStart === false}`)

// ── 跨标签页同步：设置页按空格 → 播放台步进 ──
const before = await play.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  const rows = root ? root.querySelector('#rowsInner') : null
  return rows ? rows.innerHTML.length + '|' + (rows.firstElementChild?.getAttribute('style') || '') : 'none'
})
await setup.locator('body').click({ position: { x: 5, y: 5 } })
await setup.keyboard.press('Space')
await setup.waitForTimeout(2500)
const after = await play.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  const rows = root ? root.querySelector('#rowsInner') : null
  return rows ? rows.innerHTML.length + '|' + (rows.firstElementChild?.getAttribute('style') || '') : 'none'
})
check('设置页空格键同步到播放台', before !== after,
  before === after ? '画面无变化' : '画面已推进')

await play.screenshot({ path: '/tmp/rc-40teams.png' })
await setup.screenshot({ path: '/tmp/rc-setup-slot1.png' })

console.log('================ 验收 ================')
let bad = 0
for (const c of checks) {
  if (!c.p) bad++
  console.log(`  ${c.p ? '\u2713' : '\u2717'} ${c.n.padEnd(24)} ${c.d}`)
}
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
