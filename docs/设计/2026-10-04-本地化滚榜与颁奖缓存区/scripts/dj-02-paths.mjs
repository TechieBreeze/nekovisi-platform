// 确认 DJ 9.0 的题库/建题真实路径
import { chromium } from 'playwright-core'

/* DOMjudge 凭据：优先读环境变量，未设置时用 DJ 官方默认口令。
   DJ_ADMIN / DJ_PASSWORD */
const DJ_USER = process.env.DJ_ADMIN || 'admin'
const DJ_PASS = process.env.DJ_PASSWORD || DJ_PASS
const AUTH = `${DJ_USER}:${DJ_PASS}`
const B = 'http://127.0.0.1:12345'
const U = 'admin'
const P = DJ_PASS

const PATHS = [
  '/jury', '/jury/problems', '/problems', '/jury/problem', '/jury/problems/add',
  '/jury/contests', '/jury/teams', '/jury/affiliations', '/jury/organizations',
]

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
  console.log('登录后:', page.url())

  for (const p of PATHS) {
    const resp = await page.goto(B + p, { waitUntil: 'domcontentloaded' })
    const title = await page.title()
    const h1 = await page.$eval('h1, h2', (e) => e.textContent.trim().slice(0, 50)).catch(() => '(无标题)')
    // 抓页面上的主要链接
    const links = await page.$$eval('a[href]', (as) => as.map((a) => a.getAttribute('href')).filter((h) => h && /problem|contest|add|new/i.test(h)))
    const uniq = [...new Set(links)].slice(0, 8)
    console.log(`${String(resp.status()).padEnd(4)} ${p.padEnd(24)} ${title.slice(0, 30).padEnd(32)} h1=${h1}`)
    if (uniq.length) console.log(`     相关链接: ${uniq.join(', ')}`)
  }

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
