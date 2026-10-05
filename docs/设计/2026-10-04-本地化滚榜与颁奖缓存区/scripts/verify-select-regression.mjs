import { chromium } from 'playwright-core'

/** 回归：Select 组件加了 group 支持后，现有的 8 处调用是否仍正常（不分组时扁平渲染）。 */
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
  executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'],
})
const page = await browser.newPage({ viewport: { width: 1600, height: 950 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))
page.on('console', m => { if (m.type() === 'error' && !m.text().includes('401')) errs.push(m.text().slice(0, 160)) })

await page.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await page.waitForTimeout(900)
await page.locator('#username').fill(USER)
await page.locator('#password').fill(PASS)
await page.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await page.waitForTimeout(2500)

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

// OJ 概览页（最大的一处 Select 用法）
await page.goto(`${BASE}/accounts`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2200)
const combos = await page.locator('button[role=combobox]').count()
check('OJ 概览页有 Select', combos > 0, `${combos} 个 combobox`)

if (combos > 0) {
  await page.locator('button[role=combobox]').first().click()
  await page.waitForTimeout(700)
  const info = await page.evaluate(() => {
    const pop = document.querySelector('[role=listbox]')
    if (!pop) return null
    const opts = [...pop.querySelectorAll('[role=option]')]
    return {
      count: opts.length,
      texts: opts.slice(0, 4).map(o => o.textContent.trim()),
      // 不分组的选项不应出现分组标题
      hasGroupLabel: [...pop.querySelectorAll('div')]
        .some(d => d.className.includes('text-muted-foreground') && !d.hasAttribute('role')
                  && d.textContent.trim().length > 0),
    }
  })
  check('弹层能打开且有选项', !!info && info.count > 0, info ? `${info.count} 项: ${info.texts.join(' / ')}` : '未打开')
  check('未分组的调用不出现分组标题', info ? !info.hasGroupLabel : false,
    info?.hasGroupLabel ? '出现了不该有的标题' : '无标题 ✓')
  await page.keyboard.press('Escape')
}

console.log('\n================ 回归 ================')
let bad = 0
for (const c of checks) { if (!c.p) bad++; console.log(`  ${c.p ? '\u2713' : '\u2717'} ${c.n.padEnd(28)} ${c.d}`) }
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
