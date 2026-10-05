// 验证滚榜 demo 页：截图 + 控制台错误 + 关键交互
import { chromium } from 'playwright-core'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'
// 项目根（本文件在 docs/设计/<目录>/scripts/ 下，上溯 4 层）
const PROJECT = resolve(dirname(fileURLToPath(import.meta.url)), '../../../..')
import { createServer } from 'node:http'
import { readFileSync, existsSync } from 'node:fs'
import { extname, join } from 'node:path'

const ROOT = PROJECT
const MIME = { '.html': 'text/html', '.json': 'application/json' }

const server = createServer((req, res) => {
  const p = join(ROOT, decodeURIComponent(req.url.split('?')[0]))
  if (!existsSync(p)) { res.writeHead(404); return res.end('nf') }
  res.writeHead(200, { 'Content-Type': MIME[extname(p)] || 'text/plain' })
  res.end(readFileSync(p))
})
await new Promise((r) => server.listen(8899, r))

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })

const errors = []
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()) })
page.on('pageerror', (e) => errors.push('PAGEERROR: ' + e.message))

await page.goto('http://127.0.0.1:8899/rollcall-demo.html', { waitUntil: 'networkidle' })
await page.waitForTimeout(1500)

const shot = async (name) => {
  await page.screenshot({ path: `/tmp/demo-${name}.png` })
  console.log(`  截图 /tmp/demo-${name}.png`)
}

const state = async () => page.evaluate(() => ({
  step: document.getElementById('progressText').textContent,
  phase: document.getElementById('phase').textContent,
  announce: document.getElementById('announce').classList.contains('show')
    ? document.getElementById('annTxt').textContent : '(无)',
  rows: document.querySelectorAll('#tbody tr.row').length,
  // 必须用 offsetParent 判断真实可见：过滤是 CSS display:none，元素仍在 DOM 里
  visible: [...document.querySelectorAll('#tbody tr.row')].filter(r => r.offsetParent !== null).length,
  top3: [...document.querySelectorAll('#tbody tr.row')].slice(0, 3).map(r => ({
    rank: r.querySelector('.rank-num').textContent,
    name: r.querySelector('.team-name').textContent,
    solved: r.querySelector('.solved-n').textContent,
  })),
}))

console.log('=== 初始（自动落到第一个事件）===')
console.log(JSON.stringify(await state(), null, 1))
await shot('01-initial')

// 逐步推进
console.log('\n=== 连按 → 三次 ===')
for (let i = 0; i < 3; i++) { await page.keyboard.press('ArrowRight'); await page.waitForTimeout(500) }
const s2 = await state()
console.log('步数:', s2.step, '| 播报:', s2.announce)
await shot('02-after-3-steps')

// 跳到中段（有名次跃升的地方）
console.log('\n=== 跳到 60% 处 ===')
await page.evaluate(() => {
  const max = document.getElementById('jumpInput').max
  document.getElementById('jumpInput').value = Math.floor(max * 0.6)
})
await page.click('#btnJump')
await page.waitForTimeout(700)
const s3 = await state()
console.log('步数:', s3.step, '| 阶段:', s3.phase, '| 播报:', s3.announce)
console.log('前三名:', JSON.stringify(s3.top3))
await shot('03-mid')

// 末尾零解题过滤
console.log('\n=== 末尾（看零解题队伍处理）===')
await page.keyboard.press('2')
await page.waitForTimeout(700)
const s4 = await state()
console.log('总行数:', s4.rows, '可见行数:', s4.visible, '（差值 = 被过滤的零解题队）')
await shot('04-end-filtered')

// 关闭过滤对比
await page.uncheck('#ckTail')
await page.waitForTimeout(500)
const s5 = await state()
console.log('\n=== 关掉「跳过末尾零解题」后 ===')
console.log('可见行数:', s5.visible, '（应该全部显示）')
await shot('05-end-unfiltered')

// 播报停顿开关
await page.check('#ckTail')
console.log('\n=== C 键：播报停顿开关 ===')
const before = await page.evaluate(() => pauseOnEvent)
await page.click('body', { position: { x: 5, y: 300 } })
await page.keyboard.press('c')
await page.waitForTimeout(300)
const after = await page.evaluate(() => pauseOnEvent)
console.log(`播报停顿: ${before} → ${after}`)
await shot('06-pause-off')

// 速度档位
console.log('\n=== 速度档位 ===')
const sp = await page.evaluate(() => [...document.querySelectorAll('#speedSeg button')].map(b => b.textContent + (b.classList.contains('on') ? '←' : '')))
console.log(sp.join('  '))
await page.click('#speedSeg button:nth-child(7)')  // 16x
await page.waitForTimeout(300)
const sp2 = await page.evaluate(() => ({
  on: document.querySelector('#speedSeg button.on').textContent,
  pauseForced: !document.getElementById('btnPauseEv').classList.contains('on'),
}))
console.log(`切到 ${sp2.on} 后，播报停顿被自动关闭: ${sp2.pauseForced}`)
await shot('07-speed-16x')

// 演示模式
await page.keyboard.press('d')
await page.waitForTimeout(400)
const demo = await page.evaluate(() => document.body.classList.contains('demo'))
console.log('\n演示模式:', demo)
await shot('08-demo-mode')
await page.keyboard.press('d')

// 帮助
await page.keyboard.press('?')
await page.waitForTimeout(400)
await shot('09-help')

console.log('\n=== 控制台错误 ===')
console.log(errors.length ? errors : '(无)')

await browser.close()
server.close()
