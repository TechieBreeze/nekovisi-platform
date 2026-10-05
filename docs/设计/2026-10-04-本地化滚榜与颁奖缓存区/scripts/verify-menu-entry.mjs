import { chromium } from 'playwright-core'

/** 验证：侧边栏「功能 → 滚榜」入口存在且可点开，比赛列表已加载。 */
const BASE = process.env.ROLLCALL_BASE || 'http://127.0.0.1:8800'
/* 凭据从环境变量读，不要写进版本库：
     ROLLCALL_USER / ROLLCALL_PASSWORD */
const USER = process.env.ROLLCALL_USER || 'admin'
const PASS = process.env.ROLLCALL_PASSWORD
if (!PASS) {
  console.error('缺少 ROLLCALL_PASSWORD 环境变量（见 docs 说明）')
  process.exit(2)
}   // 线上（后端托管的 dist），不是 dev server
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

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

// 1) 侧边栏「功能」组里有没有「滚榜」
const nav = await page.evaluate(() =>
  [...document.querySelectorAll('aside a, nav a')].map(a => ({
    text: a.textContent.trim(), href: a.getAttribute('href'),
  })))
const rollcallLink = nav.find(a => a.text === '滚榜')
check('侧边栏有「滚榜」入口', !!rollcallLink, rollcallLink ? `${rollcallLink.text} → ${rollcallLink.href}` : '未找到')
const groupHas = await page.evaluate(() => {
  const items = [...document.querySelectorAll('aside a, nav a')].map(a => a.textContent.trim())
  return { 抽奖: items.includes('抽奖'), 颁奖: items.includes('颁奖'), 滚榜: items.includes('滚榜') }
})
check('与抽奖/颁奖同组', groupHas.滚榜 && groupHas.抽奖 && groupHas.颁奖, JSON.stringify(groupHas))

// 2) 点进去
if (rollcallLink) {
  await page.click(`aside a[href="${rollcallLink.href}"], nav a[href="${rollcallLink.href}"]`)
  await page.waitForTimeout(2500)
}
const page1 = await page.evaluate(() => ({
  url: location.pathname,
  h1: document.querySelector('h1')?.textContent?.trim(),
  hasStart: document.body.innerText.includes('开始滚榜'),
  // Select 是自定义组件（button[role=combobox] + 弹层），不是原生 select
  contestTrigger: document.querySelector('button[role=combobox]')?.textContent?.trim() ?? '',
  hasCombobox: document.querySelectorAll('button[role=combobox]').length,
  slotBtns: [...document.querySelectorAll('button')].filter(b => /存入槽位/.test(b.textContent)).length,
  online: document.body.innerText.includes('播放台未打开') || document.body.innerText.includes('播放台已连接'),
  shortcuts: document.body.innerText.includes('揭晓一步') && document.body.innerText.includes('快捷键'),
}))
check('点击后进入设置页', page1.url === '/rollcall', page1.url)
check('页面标题为「滚榜设置」', page1.h1 === '滚榜设置', String(page1.h1))
check('有「开始滚榜」按钮', page1.hasStart, '')
check('比赛下拉是统一 Select 组件', page1.hasCombobox >= 2, `${page1.hasCombobox} 个 combobox`)
check('4 个存槽位按钮', page1.slotBtns === 4, `${page1.slotBtns} 个`)
check('播放台在线指示', page1.online, '')
check('快捷键说明', page1.shortcuts, '')

await page.screenshot({ path: '/tmp/rc-menu.png' })

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) { if (!c.p) bad++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(24)} ${c.d}`) }
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
