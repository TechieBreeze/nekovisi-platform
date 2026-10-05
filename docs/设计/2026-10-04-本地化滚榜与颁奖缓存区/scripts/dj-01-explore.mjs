// 探查 DOMjudge 9.0 的建题入口与表单结构（不提交，只观察）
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
  page.on('console', (m) => { if (m.type() === 'error') console.log('  [console.error]', m.text().slice(0, 120)) })

  // 1) 登录
  await page.goto(`${B}/login`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[name="_username"]', U)
  await page.fill('input[name="_password"]', P)
  await Promise.all([page.waitForNavigation({ waitUntil: 'domcontentloaded' }), page.click('button[type=submit], input[type=submit]')])
  console.log('登录后 URL:', page.url())

  // 2) 题库总览
  await page.goto(`${B}/problems`, { waitUntil: 'domcontentloaded' })
  const probLinks = await page.$$eval('a[href*="/problems/"]', (as) => as.slice(0, 8).map((a) => ({ href: a.getAttribute('href'), text: a.textContent.trim().slice(0, 50) })))
  console.log('\n=== /problems 页可见题目链接 ===')
  console.log(probLinks.length ? probLinks : '(无)')

  // 3) 找「新建题目」入口
  const addLinks = await page.$$eval('a', (as) => as.map((a) => ({ href: a.getAttribute('href'), text: a.textContent.trim() })).filter((x) => /add|new|create/i.test(x.href || '') || /add|new|create|新建|添加/i.test(x.text)))
  console.log('\n=== 含 add/new/create 的链接 ===')
  console.log(addLinks.length ? addLinks.slice(0, 12) : '(无)')

  // 4) 抓导航栏结构
  const nav = await page.$$eval('nav a, .navbar a, header a', (as) => as.map((a) => ({ href: a.getAttribute('href'), text: a.textContent.trim() })).filter((x) => x.text))
  console.log('\n=== 导航栏 ===')
  console.log(nav.slice(0, 25))

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
