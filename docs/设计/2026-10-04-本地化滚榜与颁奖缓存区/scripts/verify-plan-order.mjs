import { chromium } from 'playwright-core'

const URL = 'http://127.0.0.1:5199/__probe/resolver'
const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'] })
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message + '\n' + (e.stack || '').split('\n')[1]))
await page.goto(URL, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)

const checks = []
const check = (n, p, d) => checks.push({ n, p, d })

const rows = () => page.evaluate(() =>
  [...document.querySelectorAll('.resolver-root .row')].map(r => ({
    rank: +r.querySelector('.rank').textContent,
    name: r.querySelector('.name').textContent,
    solved: r.querySelector('.solvedCol').textContent,
    time: r.querySelector('.timeCol').textContent,
  })).sort((a, b) => a.rank - b.rank))

const state = () => page.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  return {
    step: (root.querySelector('#stStep')?.textContent || '').match(/step (\d+)/)?.[1] || '',
    total: (root.querySelector('#stStep')?.textContent || '').match(/\/ (\d+)/)?.[1] || '',
    view: [...root.querySelectorAll('.view')].find(v => v.classList.contains('on'))?.id,
    focus: root.querySelector('.row.focus .name')?.textContent || null,
    blink: root.querySelector('.cube.blink')?.dataset.p || null,
    solved: root.querySelectorAll('.cube.solved,.cube.fts').length,
    pending: root.querySelectorAll('.cube.pending').length,
  }
})

let s = await state()
console.log('初始:', JSON.stringify(s))
check('plan 已生成（total > 0）', +s.total > 0, `total=${s.total}`)
const total = +s.total

// 逐步走，记录每一行的 focus（镜头停留顺序）—— 验证"每队都滚一下"
const focusTrail = []
const revealTrail = []
await page.click('body', { position: { x: 5, y: 600 } })
for (let i = 0; i < total + 4; i++) {
  const st = await state()
  if (st.view === 'award') { await page.keyboard.press(' '); await page.waitForTimeout(500); continue }
  focusTrail.push(st.focus)
  if (st.blink) revealTrail.push(st.blink)
  const before = st.step
  await page.keyboard.press(' ')
  await page.waitForTimeout(120)
  const after = (await state()).step
  if (before === after && i > total) break
}

const r = await rows()
console.log(`\n走了 ${focusTrail.length} 步，队伍 ${r.length} 支`)

// 1) 完整榜单：一支都不少
check('完整榜单：4 支队伍都在榜', r.length === 4, `${r.length} 行`)

// 2) 镜头经过所有队伍（零解题的 UCT 也被滚到）
const names = r.map(x => x.name)
const uctVisited = focusTrail.includes('University of Cape Town')
check('零解题队伍也被镜头扫过', uctVisited, uctVisited ? `UCT 在第 ${focusTrail.indexOf('University of Cape Town')+1} 步被扫到` : 'UCT 从未被 focus')

// 3) 镜头顺序：从榜尾往榜首
const orderOfVisit = [...new Set(focusTrail.filter(Boolean))]
const byRank = new Map(r.map(x => [x.name, x.rank]))
let bottomUp = true
for (let i = 1; i < orderOfVisit.length; i++) {
  if (byRank.get(orderOfVisit[i]) > byRank.get(orderOfVisit[i - 1])) { bottomUp = false; break }
}
check('镜头自榜尾往榜首推进', bottomUp, orderOfVisit.map(n => `#${byRank.get(n)} ${n.slice(0,14)}`).join(' → '))

// 4) 步数：每个 reveal 占 1 步
const final = await state()
check('步数耗尽后无残留 pending', final.pending === 0, `pending=${final.pending}`)

// 5) 揭晓顺序：队内按题号顺序
console.log('\n揭晓闪烁的题号序列（前 20）:', revealTrail.slice(0, 20).join(' '))

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) { if (!c.p) bad++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(26)} ${c.d}`) }
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad ? 1 : 0)
