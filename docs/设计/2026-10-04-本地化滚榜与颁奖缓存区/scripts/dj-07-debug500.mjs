// 抓建题 500 的真实异常信息
import { chromium } from 'playwright-core'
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

;(async () => {
  const z = new JSZip()
  z.file('problem.yaml', 'name: PW Debug Sum\nauthor: probe\n')
  z.file('problem_statement/problem.en.tex', '\\begin{problem}\nSum.\n\\end{problem}\n')
  z.file('data/sample/1.in', '2 3\n'); z.file('data/sample/1.ans', '5\n')
  z.file('data/secret/1.in', '10 20\n'); z.file('data/secret/1.ans', '30\n')
  const buf = await z.generateAsync({ type: 'nodebuffer' })
  writeFileSync('/tmp/pw-dbg.zip', buf)

  const browser = await chromium.launch({
    executablePath: '/usr/bin/google-chrome', headless: true,
    args: ['--no-sandbox', '--disable-dev-shm-usage'],
  })
  const page = await browser.newPage()
  await page.goto(`${B}/login`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[name="_username"]', U)
  await page.fill('input[name="_password"]', P)
  await Promise.all([page.waitForNavigation({ waitUntil: 'domcontentloaded' }), page.click('button[type=submit]')])
  await page.goto(`${B}/jury/change-contest/${CID}`, { waitUntil: 'domcontentloaded' })
  await page.goto(`${B}/jury/problems/add`, { waitUntil: 'domcontentloaded' })

  const form = page.locator('form').first()
  await form.locator('input[name="problem[externalid]"]').fill('')
  await form.locator('input[name="problem[name]"]').fill('PW Debug Sum')
  await form.locator('input[name="problem[timelimit]"]').fill('2')
  await form.locator('select[name="problem[types][]"]').selectOption(['1'])
  await form.locator('input[type=file]').first().setInputFiles('/tmp/pw-dbg.zip')

  // 不导航，直接抓响应
  const respPromise = page.waitForResponse((r) => r.request().method() === 'POST', { timeout: 30000 }).catch(() => null)
  await form.locator('button[type=submit]').first().click()
  const resp = await respPromise
  if (resp) console.log('POST 状态:', resp.status(), resp.url())

  await page.waitForTimeout(3000)
  const body = await page.evaluate(() => document.body.innerText)
  console.log('\n=== 500 页面正文（前 2500 字）===')
  console.log(body.slice(0, 2500))

  writeFileSync('/tmp/dj-500.html', await page.content())
  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
