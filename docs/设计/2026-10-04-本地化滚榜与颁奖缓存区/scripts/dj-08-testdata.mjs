// 查 DJ 9.0 的 testdata（数据）上传入口——题面和数据是两条路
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
    executablePath: '/usr/bin/google-chrome', headless: true,
    args: ['--no-sandbox', '--disable-dev-shm-usage'],
  })
  const page = await browser.newPage()
  await page.goto(`${B}/login`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[name="_username"]', U)
  await page.fill('input[name="_password"]', P)
  await Promise.all([page.waitForNavigation({ waitUntil: 'domcontentloaded' }), page.click('button[type=submit]')])
  await page.goto(`${B}/jury/change-contest/74`, { waitUntil: 'domcontentloaded' })

  // 题库页每行有哪些操作链接（编辑/数据/删除…）
  await page.goto(`${B}/jury/problems`, { waitUntil: 'domcontentloaded' })
  const rowLinks = await page.$$eval('table tr', (trs) => trs.slice(1, 4).map((tr) => ({
    text: tr.textContent.replace(/\s+/g, ' ').trim().slice(0, 60),
    links: [...tr.querySelectorAll('a[href]')].map((a) => ({ h: a.getAttribute('href'), t: a.textContent.trim() })),
  })))
  console.log('=== 题库行操作链接 ===')
  console.log(JSON.stringify(rowLinks, null, 1))

  // 导航栏 admin 下拉（可能有 import 入口）
  await page.goto(`${B}/jury`, { waitUntil: 'domcontentloaded' })
  const navAll = await page.$$eval('a[href]', (as) => as.map((a) => a.getAttribute('href')).filter((h) => h && !h.startsWith('/jury/change-contest')))
  console.log('\n=== /jury 全部链接（去重）===')
  console.log([...new Set(navAll)].join('\n'))

  // 试几个可能的 testdata 路径
  for (const p of ['/jury/problems/7', '/jury/problems/7/edit', '/jury/problems/7/testdata', '/jury/problems/7/data', '/jury/import', '/jury/problem_data']) {
    const r = await page.goto(B + p, { waitUntil: 'domcontentloaded' })
    const h1 = await page.$eval('h1', (e) => e.textContent.trim()).catch(() => '(无)')
    const inputs = await page.$$eval('input[type=file]', (f) => f.map((x) => x.name))
    console.log(`${r.status()}  ${p.padEnd(30)} h1=${h1.padEnd(30)} fileInputs=${JSON.stringify(inputs)}`)
  }

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
