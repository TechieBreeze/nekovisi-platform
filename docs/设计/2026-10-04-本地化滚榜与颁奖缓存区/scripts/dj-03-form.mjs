// 抓取 DJ 9.0 建题表单的真实字段结构（不提交）
import { chromium } from 'playwright-core'

/* DOMjudge 凭据：优先读环境变量，未设置时用 DJ 官方默认口令。
   DJ_ADMIN / DJ_PASSWORD */
const DJ_USER = process.env.DJ_ADMIN || 'admin'
const DJ_PASS = process.env.DJ_PASSWORD || DJ_PASS
const AUTH = `${DJ_USER}:${DJ_PASS}`
const B = 'http://127.0.0.1:12345'
const U = 'admin'
const P = DJ_PASS

;(async () => {
  const browser = await chromium.launch({
    executablePath: '/usr/bin/google-chrome',
    headless: true,
    args: ['--no-sandbox', '--disable-dev-shm-usage'],
  })
  const page = await browser.newPage()
  await page.goto(`${B}/login`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[name="_username"]', U)
  await page.fill('input[name="_password"]', P)
  await Promise.all([page.waitForNavigation({ waitUntil: 'domcontentloaded' }), page.click('button[type=submit], input[type=submit]')])

  // 建题页
  await page.goto(`${B}/jury/problems/add`, { waitUntil: 'domcontentloaded' })
  console.log('URL:', page.url())
  console.log('H1:', await page.$eval('h1', (e) => e.textContent.trim()))

  // 全量表单字段
  const fields = await page.$$eval('form input, form select, form textarea', (els) =>
    els.map((e) => ({
      tag: e.tagName.toLowerCase(),
      type: e.type || '',
      name: e.name || '',
      id: e.id || '',
      required: e.hasAttribute('required'),
      value: (e.value || '').slice(0, 40),
      placeholder: e.placeholder || '',
      opts: e.tagName === 'SELECT' ? [...e.options].slice(0, 6).map((o) => o.value) : undefined,
    })).filter((f) => f.name || f.type === 'file'),
  )
  console.log('\n=== 表单字段 ===')
  for (const f of fields) {
    console.log(`  ${f.tag.padEnd(8)} type=${(f.type || '-').padEnd(10)} name=${(f.name || '-').padEnd(38)} req=${f.required ? 'Y' : 'n'} val=${f.value}${f.opts ? ' opts=' + f.opts.join('|') : ''}`)
  }

  // form 的 action/method
  const formMeta = await page.$$eval('form', (fs) => fs.map((f) => ({ action: f.getAttribute('action'), method: f.getAttribute('method'), id: f.id, enc: f.getAttribute('enctype') })))
  console.log('\n=== form 元素 ===')
  console.log(formMeta)

  // 提交按钮
  const buttons = await page.$$eval('button, input[type=submit]', (bs) => bs.map((b) => ({ text: b.textContent.trim(), name: b.name, type: b.type, cls: b.className })))
  console.log('\n=== 按钮 ===')
  console.log(buttons)

  // 页面上的提示文字
  const help = await page.$$eval('.help-block, .alert, .form-help, p', (ps) => ps.map((p) => p.textContent.trim()).filter((t) => t && t.length < 200).slice(0, 12))
  console.log('\n=== 提示文字 ===')
  console.log(help)

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
