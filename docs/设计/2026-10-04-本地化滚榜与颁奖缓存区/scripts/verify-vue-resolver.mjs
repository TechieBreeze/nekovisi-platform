import { chromium } from 'playwright-core'

// 需先起 dev server：cd project/frontend-vue && npx vite --port 5199
const URL = process.env.RC_PROBE_URL || 'http://127.0.0.1:5199/__probe/resolver'
const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'] })
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))
page.on('console', m => { if (m.type() === 'error' && !m.text().includes('401')) errs.push('[console] ' + m.text().slice(0, 240)) })

await page.goto(URL, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)

const snap = () => page.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  const onView = [...root.querySelectorAll('.view')].find(v => v.classList.contains('on'))
  return {
    view: onView?.id,
    rows: [...root.querySelectorAll('.row')].map(r => ({
      rank: r.querySelector('.rank')?.textContent,
      name: r.querySelector('.name')?.textContent,
      solved: r.querySelector('.solvedCol')?.textContent,
      time: r.querySelector('.timeCol')?.textContent,
      y: Math.round(r.getBoundingClientRect().top),
      cubes: [...r.querySelectorAll('.cube')].map(c =>
        c.className.replace('cube ', '') || c.textContent).join('|'),
    })),
    step: root.querySelector('#stStep')?.textContent?.trim(),
  }
})

console.log('=== 初始状态 ===')
const s0 = await snap()
console.log('view:', s0.view)
s0.rows.forEach(r => console.log(`  #${r.rank} ${r.name}  ${r.solved} solved / ${r.time}  [${r.cubes}]`))
await page.screenshot({ path: '/tmp/v-00-init.png' })

await page.click('body', { position: { x: 5, y: 600 } })

// 逐步推进；每次都记 view，颁奖卡出现就按空格跳过（模拟教练操作）
for (let i = 1; i <= 4; i++) {
  await page.keyboard.press(' ')
  await page.waitForTimeout(1600)
  const s = await snap()
  await page.screenshot({ path: `/tmp/v-0${i}-step.png` })
  console.log(`\n--- 第 ${i} 步 (view=${s.view}) ---`)
  s.rows.forEach(r => console.log(`  #${r.rank} ${r.name}  ${r.solved}/${r.time}  [${r.cubes}]`))
  if (s.view === 'award') { await page.keyboard.press(' '); await page.waitForTimeout(800) }
}

console.log('\n错误:', errs.length ? errs : '(无)')
await browser.close()
