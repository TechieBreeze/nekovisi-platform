// 确认：① /jury/problems/add 是全局题库还是当前比赛内题  ② 怎么把题挂到指定比赛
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

  // 当前选中比赛（change-contest 下拉）
  const cur = await page.evaluate(() => {
    const sel = document.querySelector('select[name=contest]');
    return sel ? { value: sel.value, selected: sel.options[sel.selectedIndex]?.text } : null;
  })
  console.log('当前选中比赛:', cur)

  // /jury/problems/add 页面上是否有 contest 上下文
  await page.goto(`${B}/jury/problems/add`, { waitUntil: 'domcontentloaded' })
  const ctx = await page.evaluate(() => {
    const body = document.body.innerText.slice(0, 600);
    const forms = [...document.querySelectorAll('form')].map(f => f.getAttribute('action'));
    return { bodyHead: body, formActions: forms, url: location.href };
  })
  console.log('\n=== add 页正文前 400 字 ===')
  console.log(ctx.bodyHead)
  console.log('\nform action:', ctx.formActions, 'url:', ctx.url)

  // 比赛详情页有没有「添加题目」入口
  const cid = 74 // 之前查到的数字 cid
  await page.goto(`${B}/jury/contests/${cid}`, { waitUntil: 'domcontentloaded' })
  const contestLinks = await page.$$eval('a[href]', (as) => as.map((a) => ({ h: a.getAttribute('href'), t: a.textContent.trim() })).filter((x) => /problem|add|edit|import/i.test(x.h || '')))
  console.log(`\n=== /jury/contests/${cid} 上的 problem 相关链接 ===`)
  console.log(contestLinks.length ? contestLinks : '(无)')

  // 是否有 problems 独立页（带 contest 参数）
  for (const p of [`/jury/contests/${cid}/problems`, `/jury/contests/${cid}/problems/add`, `/jury/problems?cid=${cid}`]) {
    const r = await page.goto(B + p, { waitUntil: 'domcontentloaded' })
    const h1 = await page.$eval('h1', e => e.textContent.trim()).catch(() => '(无)')
    console.log(`${r.status()}  ${p.padEnd(38)} h1=${h1}`)
  }

  // 全局题库页
  const r2 = await page.goto(`${B}/jury/problems?cid=-1`, { waitUntil: 'domcontentloaded' })
  const h1b = await page.$eval('h1', e => e.textContent.trim()).catch(() => '(无)')
  console.log(`${r2.status()}  /jury/problems?cid=-1${' '.repeat(18)} h1=${h1b}`)

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
