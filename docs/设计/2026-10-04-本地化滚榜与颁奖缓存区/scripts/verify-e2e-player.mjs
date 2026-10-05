import { chromium } from 'playwright-core'

/**
 * 端到端：播放台从**真实后端槽位**读数据并渲染。
 * 不连 OJ —— 槽位 1 里是预置的 E2E 快照（4 队 / 3 题 / 2 步）。
 */
const BASE = 'http://127.0.0.1:5199'   // vite dev server，/api 代理到 8800
const URL = `${BASE}/rc-play?slot=1&contest=431`

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'],
})
const ctx = await browser.newContext({ viewport: { width: 1920, height: 1080 } })
const page = await ctx.newPage()
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))
page.on('console', m => {
  if (m.type() === 'error' && !m.text().includes('401')) errs.push('[console] ' + m.text().slice(0, 200))
  if (m.text().includes('rollcall')) console.log('  [日志]', m.text().slice(0, 150))
})

// 登录（后端接口要会话）
await page.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await page.waitForTimeout(1200)
const inputs = await page.evaluate(() => [...document.querySelectorAll('input')].map(i => ({
  type: i.type, name: i.name, id: i.id, ph: i.placeholder, ac: i.getAttribute('autocomplete'),
})))
console.log('  [登录页输入框]', JSON.stringify(inputs))
const u = page.locator('input[type=text], input:not([type])').first()
const pw = page.locator('input[type=password]').first()
await u.fill('admin')
await pw.fill(PASS)
await page.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await page.waitForTimeout(2500)
console.log('  [登录后]', page.url())

await page.goto(URL, { waitUntil: 'networkidle' })
await page.waitForTimeout(3000)

console.log('  [URL]', page.url())
console.log('  [body]', (await page.evaluate(() => document.body.innerText.slice(0, 300))).replace(/\n+/g, ' | '))
console.log('  [html]', (await page.evaluate(() => document.querySelector('#app')?.innerHTML.slice(0, 300) || '(空)')))
console.log('  [网络] /api/rollcall 响应:')
page.on('response', r => { if (r.url().includes('/api/rollcall')) console.log('   ', r.status(), r.url().replace('http://127.0.0.1:5199','')) })

const info = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.row')].map(r => ({
    rank: r.querySelector('.rank')?.textContent,
    name: r.querySelector('.name')?.textContent,
    solved: r.querySelector('.solvedCol')?.textContent,
    cubes: [...r.querySelectorAll('.cube')].map(c =>
      c.className.replace('cube', '').trim() || c.textContent.trim()),
  }))
  return {
    rowCount: rows.length,
    cubeCount: document.querySelectorAll('.cube').length,
    probHead: [...document.querySelectorAll('#probhead span')].map(s => s.textContent),
    step: (document.querySelector('#stStep')?.textContent || '').replace(/\s+/g, ' ').trim(),
    pending: document.querySelectorAll('.cube.pending').length,
    hudShown: document.querySelector('#hud')
      ? getComputedStyle(document.querySelector('#hud')).display !== 'none' : null,
    loading: document.body.innerText.includes('正在加载滚榜数据'),
    failed: document.body.innerText.includes('滚榜数据加载失败'),
    rows,
  }
})

console.log('\n=== 播放台渲染（真实后端数据）===')
console.log(`  队伍 ${info.rowCount} · 题目格 ${info.cubeCount} · 题号 ${info.probHead.join('')}`)
console.log(`  ${info.step} · pending 格 ${info.pending} · HUD ${info.hudShown ? '显示' : '隐藏'}`)
console.log(`  加载中=${info.loading} 失败=${info.failed}`)
info.rows.forEach(r => console.log(`    #${r.rank} ${r.name}  ${r.solved}  [${r.cubes.join('|')}]`))

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })
check('渲染 4 支队伍（来自后端）', info.rowCount === 4, `${info.rowCount} 行`)
check('12 个题目格（4 队 × 3 题）', info.cubeCount === 12, `${info.cubeCount} 格`)
check('题号 A,B,C', info.probHead.join('') === 'ABC', info.probHead.join(''))
check('无 HUD 控制条', info.hudShown === false, `HUD ${info.hudShown ? '显示' : '隐藏'}`)
check('无加载/错误提示', !info.loading && !info.failed, `loading=${info.loading} failed=${info.failed}`)
check('零提交队伍在榜', info.rows.some(r => r.name?.includes('哈尔滨')), '')
check('封榜后格子是 PENDING', info.pending === 2, `${info.pending} 个 pending 格`)

// 步进 2 步
await page.click('body', { position: { x: 5, y: 700 } })
for (let i = 0; i < 2; i++) { await page.keyboard.press(' '); await page.waitForTimeout(1600) }
const after = await page.evaluate(() => ({
  step: (document.querySelector('#stStep')?.textContent || '').replace(/\s+/g, ' ').trim(),
  pending: document.querySelectorAll('.cube.pending').length,
  rows: [...document.querySelectorAll('.row')].map(r => ({
    name: r.querySelector('.name')?.textContent,
    solved: r.querySelector('.solvedCol')?.textContent,
    time: r.querySelector('.timeCol')?.textContent,
  })).sort((a, b) => +a.solved - +b.solved).reverse().slice(0, 3),
}))
console.log(`\n  步进后: ${after.step} · pending ${after.pending}`)
after.rows.forEach(r => console.log(`    ${r.name}  ${r.solved}解 / ${r.time}分`))
check('步进后 pending 减少', after.pending < 2, `${info.pending} → ${after.pending}`)

await page.screenshot({ path: '/tmp/rc-e2e-board.png' })

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) { if (!c.p) bad++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(26)} ${c.d}`) }
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
