// 最终实测：externalid 对齐后上传 testdata，验证 testcases 真的进库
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
const PROBID = process.argv[3] || '1'
// 目标题的 externalid（从题库页读到的，这里硬编码以便脚本可复现）
const TARGET_EXTID = process.argv[4] || 'p'

;(async () => {
  // zip 文件名必须与目标题 externalid 一致（DJ 用它做校验）
  const zipName = `${TARGET_EXTID}.zip`
  const z = new JSZip()
  // yaml 里显式声明 externalid（DJ Problem metadata 支持 id 字段）
  z.file('problem.yaml', `id: ${TARGET_EXTID}\nname: PW Data Sum\nauthor: probe\n`)
  z.file('problem_statement/problem.en.tex', '\\begin{problem}\nOutput the sum.\n\\end{problem}\n')
  z.file('data/sample/1.in', '2 3\n'); z.file('data/sample/1.ans', '5\n')
  z.file('data/secret/1.in', '10 20\n'); z.file('data/secret/1.ans', '30\n')
  const buf = await z.generateAsync({ type: 'nodebuffer' })
  writeFileSync(`/tmp/${zipName}`, buf)
  console.log(`zip: /tmp/${zipName} (${buf.length} bytes)，目标 externalid=${TARGET_EXTID}`)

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

  const uploadForm = page.locator('form:has(input[name="problem_upload[archive]"])')
  await page.goto(`${B}/jury/problems/${PROBID}/edit`, { waitUntil: 'domcontentloaded' })
  const uf = page.locator('form:has(input[name="problem_upload[archive]"])')
  await page.locator('input[name="problem_upload[archive]"]').setInputFiles(`/tmp/${zipName}`)

  // 选目标比赛（不要 "Do not add / update contest data"）。
  // 按 **value 精确匹配 cid**——不能按 index：选项顺序不等于 cid 顺序，
  // 实测 index:1 选中的是 cid=73 而非当前比赛 74，导致数据挂错比赛（且静默无提示）。
  const sel = uf.locator('select[name="problem_upload[contest]"]')
  await sel.selectOption(String(CID))
  const picked = await sel.evaluate((s) => ({ v: s.value, t: s.options[s.selectedIndex]?.textContent.trim() }))
  console.log(`已选: value=${picked.v}（期望 ${CID}） text=${picked.t}`)
  if (picked.v !== String(CID)) throw new Error(`比赛选择失败：期望 ${CID}，实际 ${picked.v}`)

  await Promise.all([
    page.waitForNavigation({ waitUntil: 'domcontentloaded' }).catch(() => {}),
    uf.locator('button[type=submit], input[type=submit]').first().click(),
  ])
  await page.waitForTimeout(4000)

  const msgs = await page.$$eval('.alert, .flash, .notification, .messages, .danger', (as) => as.map((a) => a.textContent.replace(/\s+/g, ' ').trim()).filter(Boolean))
  console.log('\n消息:', msgs)
  console.log('URL:', page.url())

  // 验证 testcases
  const body = await page.evaluate(() => document.body.innerText)
  const tc = body.match(/Testcases\s+([^\n]*)/)
  console.log('题目页 Testcases 字段:', tc ? tc[1].trim().slice(0, 80) : '(未找到)')

  await page.goto(`${B}/jury/problems`, { waitUntil: 'domcontentloaded' })
  const rows = await page.$$eval('table tr', (trs) => trs.slice(1).map((tr) => tr.textContent.replace(/\s+/g, ' ').trim()).filter(Boolean))
  console.log('\n=== 题库（看 testcases 列）===')
  rows.slice(0, 5).forEach((t) => console.log('  ' + t.slice(0, 75)))

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
