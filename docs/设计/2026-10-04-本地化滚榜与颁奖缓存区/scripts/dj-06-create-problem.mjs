// 完整实测：切比赛 → 上传 zip 建题 → 验证题目真的挂到该比赛
import { chromium } from 'playwright-core'
import { execSync } from 'node:child_process'
import { writeFileSync } from 'node:fs'
import JSZip from 'jszip'

/* DOMjudge 凭据：优先读环境变量，未设置时用 DJ 官方默认口令。
   DJ_ADMIN / DJ_PASSWORD */
const DJ_USER = process.env.DJ_ADMIN || 'admin'
const DJ_PASS = process.env.DJ_PASSWORD || DJ_PASS
const AUTH = `${DJ_USER}:${DJ_PASS}`
const B = 'http://127.0.0.1:12345'
const U = 'admin'
const P = DJ_PASS
const CID = process.argv[2] || '74'

// 造一个真实可判的 A+B 题 zip
async function makeZip() {
  const z = new JSZip()
  z.file('problem.yaml', 'name: Playwright Sum\nauthor: flow-probe\n')
  z.file('problem_statement/problem.en.tex',
    '\\begin{problem}\nRead two integers and output their sum.\n\\end{problem}\n')
  z.file('data/sample/1.in', '2 3\n')
  z.file('data/sample/1.ans', '5\n')
  z.file('data/secret/1.in', '10 20\n')
  z.file('data/secret/1.ans', '30\n')
  return z.generateAsync({ type: 'nodebuffer' })
}

;(async () => {
  const buf = await makeZip()
  writeFileSync('/tmp/pw-problem.zip', buf)
  console.log(`zip 已生成: ${buf.length} bytes`)

  const browser = await chromium.launch({
    executablePath: '/usr/bin/google-chrome',
    headless: true,
    args: ['--no-sandbox', '--disable-dev-shm-usage'],
  })
  const page = await browser.newPage()

  // 1) 登录
  await page.goto(`${B}/login`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[name="_username"]', U)
  await page.fill('input[name="_password"]', P)
  await Promise.all([page.waitForNavigation({ waitUntil: 'domcontentloaded' }), page.click('button[type=submit], input[type=submit]')])

  // 2) 切到目标比赛
  await page.goto(`${B}/jury/change-contest/${CID}`, { waitUntil: 'domcontentloaded' })
  const curContest = await page.evaluate(() => {
    const t = document.body.innerText;
    return (t.match(/(?:FT|SB|ADV|LCK|AG)[-\w]*/g) || []).slice(0, 3);
  })
  console.log(`已切到 contest cid=${CID}:`, curContest)

  // 3) 建题（externalid 留空 → DJ 自动生成）
  await page.goto(`${B}/jury/problems/add`, { waitUntil: 'domcontentloaded' })
  const form = page.locator('form').first()
  await form.locator('input[name="problem[externalid]"]').fill('')   // 关键：留空
  await form.locator('input[name="problem[name]"]').fill('PW Flow Sum')
  await form.locator('input[name="problem[timelimit]"]').fill('2')
  await form.locator('select[name="problem[types][]"]').selectOption(['1']) // pass-fail

  // 上传 zip：DJ 期望 zip 里含 problem.yaml（Problem metadata）
  const fileInput = form.locator('input[type=file]').first()
  await fileInput.setInputFiles('/tmp/pw-problem.zip')
  console.log('zip 已挂到 file input')

  // 提交
  await Promise.all([
    page.waitForNavigation({ waitUntil: 'domcontentloaded' }).catch(() => {}),
    form.locator('button[name="problem[save]"], button[type=submit]').first().click(),
  ])
  await page.waitForTimeout(2500)

  const url = page.url()
  const h1 = await page.$eval('h1', (e) => e.textContent.trim()).catch(() => '(无)')
  const flash = await page.$$eval('.alert, .flash, .notification', (as) => as.map((a) => a.textContent.trim()).filter(Boolean))
  console.log('\n提交后 URL:', url)
  console.log('H1:', h1)
  console.log('页面消息:', flash)

  // 4) 验证题目是否真的在比赛里
  await page.goto(`${B}/jury/problems`, { waitUntil: 'domcontentloaded' })
  const rows = await page.$$eval('table tr', (trs) => trs.map((tr) => tr.textContent.replace(/\s+/g, ' ').trim()).filter((t) => t))
  console.log('\n=== 比赛题目列表 ===')
  console.log(rows.slice(0, 10))

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
