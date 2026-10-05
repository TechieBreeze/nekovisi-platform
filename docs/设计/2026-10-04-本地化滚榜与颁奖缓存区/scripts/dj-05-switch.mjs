// 确认 DJ 9.0 如何切换「当前比赛」——这是把题挂到指定比赛的关键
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

  // change-contest 下拉的实现
  const info = await page.evaluate(() => {
    const sels = [...document.querySelectorAll('select')].map((s) => ({
      name: s.name, id: s.id, cls: s.className,
      value: s.value,
      options: [...s.options].slice(0, 5).map((o) => ({ v: o.value, t: o.textContent.trim(), sel: o.selected })),
      onchange: s.getAttribute('onchange'),
    }));
    return sels;
  })
  console.log('=== 页面上的 select ===')
  console.log(JSON.stringify(info, null, 1).slice(0, 1500))

  // change-contest 是个链接还是表单
  const cc = await page.$$eval('a[href*="change-contest"]', (as) => as.slice(0, 3).map((a) => ({ h: a.getAttribute('href'), t: a.textContent.trim() })))
  console.log('\nchange-contest 链接:', cc)

  // 切到指定比赛后再看 problems 页
  const target = process.argv[2] || '74'
  console.log(`\n--- 切到 contest cid=${target} ---`)
  await page.goto(`${B}/jury/change-contest/${target}`, { waitUntil: 'domcontentloaded' })
  console.log('切换后 URL:', page.url())
  await page.goto(`${B}/jury/problems`, { waitUntil: 'domcontentloaded' })
  const h1 = await page.$eval('h1', (e) => e.textContent.trim())
  console.log('/jury/problems h1 =', h1)

  // 现在建题页的正文，看是否提到该比赛
  await page.goto(`${B}/jury/problems/add`, { waitUntil: 'domcontentloaded' })
  const addH1 = await page.$eval('h1', (e) => e.textContent.trim())
  const contestCtx = await page.evaluate(() => {
    const t = document.body.innerText;
    const m = t.match(/(FT|SB|ADV|LCK|AG)\d+/g);
    return [...new Set(m || [])].slice(0, 5);
  })
  console.log('/jury/problems/add h1 =', addH1, ' 页面内比赛标识:', contestCtx)

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
