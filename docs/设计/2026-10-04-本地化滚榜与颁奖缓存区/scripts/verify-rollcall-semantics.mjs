import { chromium } from 'playwright-core'

// 需先起 dev server：cd project/frontend-vue && npx vite --port 5199
const URL = process.env.RC_PROBE_URL || 'http://127.0.0.1:5199/__probe/resolver'
const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'] })
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))
await page.goto(URL, { waitUntil: 'networkidle' })
await page.waitForTimeout(2000)

const rows = () => page.evaluate(() =>
  [...document.querySelectorAll('.resolver-root .row')].map(r => ({
    rank: r.querySelector('.rank')?.textContent,
    name: r.querySelector('.name')?.textContent,
    solved: r.querySelector('.solvedCol')?.textContent,
    time: r.querySelector('.timeCol')?.textContent,
    // 零解题队伍：5 个格子全是字母（empty）
    allEmpty: [...r.querySelectorAll('.cube')].every(c =>
      c.className === 'cube' && /^[A-Z]$/.test(c.textContent.trim())),
  })))

const checks = []
const check = (name, pass, detail) => { checks.push({ name, pass, detail }); }

// 1) 完整榜单：4 支队伍全部在场
let r = await rows()
check('完整榜单：4 支队伍都在榜', r.length === 4, `${r.length} 行`)

// 2) 零解题队伍 UCT 在榜且为 0 解题
const uct = r.find(x => x.name.includes('Cape Town'))
check('零解题队伍在榜', !!uct, uct ? `rank #${uct.rank} solved="${uct.solved}" time="${uct.time}"` : '缺失')
check('零解题队伍格子全为空态', uct?.allEmpty, `allEmpty=${uct?.allEmpty}`)

// 3) 步进到队列耗尽，队伍数不变
await page.click('body', { position: { x: 5, y: 600 } })
let steps = 0
for (let i = 0; i < 8; i++) {
  const view = await page.evaluate(() =>
    [...document.querySelectorAll('.resolver-root .view')].find(v => v.classList.contains('on'))?.id)
  if (view === 'award') { await page.keyboard.press(' '); await page.waitForTimeout(600); continue }
  const before = await page.evaluate(() => document.querySelector('#stStep')?.textContent || '')
  await page.keyboard.press(' ')
  await page.waitForTimeout(1300)
  const after = await page.evaluate(() => document.querySelector('#stStep')?.textContent || '')
  if (before === after) break          // 队列耗尽
  steps++
}
r = await rows()
check('步进后队伍数不变（无隐藏）', r.length === 4, `${r.length} 行，步进 ${steps} 步`)
const uct2 = r.find(x => x.name.includes('Cape Town'))
check('步进后零解题队伍仍在榜', !!uct2, uct2 ? `rank #${uct2.rank}` : '缺失')

// 4) 封榜后提交但最终失败的队伍（THU D 题）也占步数
const thuD = await page.evaluate(() => {
  const row = [...document.querySelectorAll('.resolver-root .row')]
    .find(r => r.querySelector('.name')?.textContent.includes('Tsinghua'))
  const cube = [...row.querySelectorAll('.cube')].find(c => c.textContent.includes('280'))
  return cube?.className
})
check('封榜后失败仍被揭晓（THU D 变 failed）', thuD?.includes('failed'), `class="${thuD}"`)

// 5) 名次唯一且为 1..N（DOM 顺序 ≠ 名次顺序，帧循环按名次写 rank 文本）
const ranks = r.map(x => Number(x.rank)).sort((a, b) => a - b)
check('名次为 1..4 连续无重复', ranks.join(',') === '1,2,3,4', ranks.join(','))

// 5b) DOM 顺序与名次一致（每行的 rank 文本应等于它在名次表里的位置）
const byRank = [...r].sort((a, b) => Number(a.rank) - Number(b.rank))
check('名次与排名顺序一致',
  byRank[0].solved === '3' && byRank[3].name.includes('Cape Town'),
  `#1 ${byRank[0].name.slice(0,20)} ${byRank[0].solved}解 / #4 ${byRank[3].name.slice(0,20)}`)

console.log('\n================ 验收结果 ================')
let bad = 0
for (const c of checks) {
  if (!c.pass) bad++
  console.log(`  ${c.pass ? '✓' : '✗'} ${c.name.padEnd(34)} ${c.detail ?? ''}`)
}
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs : '(无)')
await browser.close()
process.exit(bad ? 1 : 0)
