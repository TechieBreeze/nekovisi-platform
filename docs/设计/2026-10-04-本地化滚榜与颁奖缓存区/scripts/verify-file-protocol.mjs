// 用 file:// 协议验证单文件 demo（用户从服务器下载到本地电脑的实际场景）
import { chromium } from 'playwright-core'

const FILE = 'file:///home/ubuntu/rollcall-demo.html'
const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', (e) => errs.push('PAGEERROR: ' + e.message))
page.on('console', (m) => { if (m.type() === 'error') errs.push(m.text()) })

await page.goto(FILE, { waitUntil: 'load' })
await page.waitForTimeout(2000)

const s = await page.evaluate(() => ({
  step: document.getElementById('progressText')?.textContent,
  rows: document.querySelectorAll('#tbody tr.row').length,
  visible: [...document.querySelectorAll('#tbody tr.row')].filter(r => r.offsetParent !== null).length,
  contest: document.getElementById('contestName')?.textContent,
  speedBtns: document.querySelectorAll('#speedSeg button').length,
  header: [...document.querySelectorAll('.subhead th')].map(t=>t.textContent.trim()).filter(Boolean).join(''),
}))
console.log('=== file:// 打开结果 ===')
console.log(JSON.stringify(s, null, 1))

// 交互抽检
await page.click('body', { position: { x: 5, y: 400 } })
for (let i=0;i<3;i++){ await page.keyboard.press('ArrowRight'); await page.waitForTimeout(350) }
const after = await page.evaluate(() => document.getElementById('progressText').textContent)
console.log(`\n按 3 次 → 后: ${after}`)

await page.keyboard.press('c')
console.log('C 键 pauseOnEvent:', await page.evaluate(()=>pauseOnEvent))
await page.screenshot({ path: '/tmp/demo-file-protocol.png' })

console.log('\n=== 错误 ===')
console.log(errs.length ? errs : '(无)')
await browser.close()
