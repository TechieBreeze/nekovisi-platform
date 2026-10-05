import { chromium } from 'playwright-core'

/**
 * 验证滚榜设置页的比赛筛选：
 *   · 按状态分组（已结束 / 进行中）
 *   · **排除 archived**（OJ 实体已被 cleanupContestEntities 删除，拉不到数据）
 *   · 无封榜期的比赛当场标出
 *   · 「开始滚榜」在槽位空时禁用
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
  executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'],
})
const page = await browser.newPage({ viewport: { width: 1600, height: 950 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))
page.on('console', m => { if (m.type() === 'error' && !m.text().includes('401')) errs.push(m.text().slice(0, 180)) })

await page.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await page.waitForTimeout(1000)
await page.locator('#username').fill(USER)
await page.locator('#password').fill(PASS)
await page.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await page.waitForTimeout(2500)
await page.goto(`${BASE}/rollcall`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2000)

// 打开 Select 弹层，读里面的分组与选项
const trigger = page.locator('button[role=combobox]').first()
await trigger.click()
await page.waitForTimeout(700)
const sel = await page.evaluate(() => {
  const pop = document.querySelector('[role=listbox]')
  if (!pop) return null
  // 分组标题是小字 muted 的 div；选项是 role=option
  const labels = [...pop.querySelectorAll('[role=option]')].map(o => o.textContent.trim())
  const groups = [...pop.querySelectorAll('div')]
    .filter(d => d.className.includes('text-muted-foreground') && !d.hasAttribute('role'))
    .map(d => d.textContent.trim())
  return { labels, groups, allText: labels.join(' | ') }
})

console.log('=== 比赛下拉（Select 组件）===')
console.log('  分组:', sel?.groups)
console.log('  选项:', sel?.labels)
const allText = sel?.allText || ''
const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

check('Select 弹层能打开', !!sel, sel ? `${sel.labels.length} 个选项` : '未打开')
check('**排除 archived 比赛**', !/老比赛|FT-2026-10-03/.test(allText), allText)
check('**排除 preparing 比赛**', !/新比赛复用表/.test(allText), '')
check('列出 finished 比赛', /滚榜验证·有封榜/.test(allText), '')
check('无封榜比赛被标出', /无封榜期/.test(allText), allText)
check('按状态分组', (sel?.groups.length || 0) >= 1, (sel?.groups || []).join(' / '))

// 选「无封榜」那场 → 应出现提示
const opt = await page.locator('[role=option]', { hasText: '无封榜' }).first()
if (await opt.count()) { await opt.click(); await page.waitForTimeout(1000) }
const warn = await page.evaluate(() => ({
  warnShown: document.body.innerText.includes('没设封榜时长'),
  triggerText: document.querySelector('button[role=combobox]')?.textContent?.trim(),
}))
check('选中无封榜比赛后有提示', warn.warnShown, `触发器显示「${warn.triggerText}」`)

// 槽位空时「开始滚榜」应禁用
await page.keyboard.press('Escape')
await page.waitForTimeout(400)
const startBtn = await page.evaluate(() => {
  const b = [...document.querySelectorAll('button')].find(x => x.textContent.trim() === '开始滚榜')
  return { exists: !!b, disabled: b?.disabled }
})
check('槽位空时「开始滚榜」禁用', startBtn.disabled === true, JSON.stringify(startBtn))

// 统一组件：页面里不应再有原生 select / 裸按钮样式
const raw = await page.evaluate(() => ({
  nativeSelect: document.querySelectorAll('select').length,
  uiButtons: document.querySelectorAll('button[data-slot], button.rounded-md').length,
}))
check('已换成统一 Select 组件（无原生 select）', raw.nativeSelect === 0, `原生 select: ${raw.nativeSelect}`)

await page.locator('button[role=combobox]').first().click()
await page.waitForTimeout(600)
await page.screenshot({ path: '/tmp/rc-groups.png' })

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) { if (!c.p) bad++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(26)} ${c.d}`) }
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
