// 实测：编辑页上传 testdata 归档（problem_upload[archive]）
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
  z.file('problem.yaml', 'name: PW Data Sum\nauthor: probe\n')
  z.file('problem_statement/problem.en.tex', '\\begin{problem}\nSum.\n\\end{problem}\n')
  z.file('data/sample/1.in', '2 3\n'); z.file('data/sample/1.ans', '5\n')
  z.file('data/secret/1.in', '10 20\n'); z.file('data/secret/1.ans', '30\n')
  writeFileSync('/tmp/pw-data.zip', await z.generateAsync({ type: 'nodebuffer' }))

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

  // 找一道 testcases=0 的题（之前建的那批）
  await page.goto(`${B}/jury/problems`, { waitUntil: 'domcontentloaded' })
  const rows = await page.$$eval('table tr', (trs) => trs.slice(1).map((tr) => {
    const a = tr.querySelector('a[href*="/jury/problems/"]');
    const m = tr.id.match(/\d+/) || (a ? a.getAttribute('href').match(/(\d+)/) : null);
    return { probid: m ? m[0] : null, text: tr.textContent.replace(/\s+/g, ' ').trim() };
  }).filter((r) => r.probid))
  console.log('=== 比赛题目 ===')
  rows.forEach((r) => console.log(`  probid=${r.probid}  ${r.text.slice(0, 70)}`))

  // 挑 testcases 少的那道（0 的优先）
  const target = rows.find((r) => /\s0\s/.test(r.text)) || rows[0]
  console.log(`\n目标题目: probid=${target.probid}  ${target.text.slice(0, 60)}`)

  // 编辑页字段全览
  await page.goto(`${B}/jury/problems/${target.probid}/edit`, { waitUntil: 'domcontentloaded' })
  const fields = await page.$$eval('form input, form select, form textarea', (els) => els.map((e) => ({
    tag: e.tagName.toLowerCase(), type: e.type || '', name: e.name || '',
    value: (e.value || '').slice(0, 30),
  })).filter((f) => f.name))
  console.log('\n=== 编辑页字段 ===')
  fields.forEach((f) => console.log(`  ${f.tag.padEnd(8)} type=${(f.type || '-').padEnd(9)} name=${f.name.padEnd(40)} val=${f.value}`))

  // 上传数据归档。
  // 注意：归档字段在**独立的 form** 里（DJ 把「上传数据」做成单独表单），
  // 不能用 form.first()——必须按 name 精确定位所属 form。
  const archInput = page.locator('input[name="problem_upload[archive]"]')
  await archInput.setInputFiles('/tmp/pw-data.zip')
  console.log('\n归档已挂载')

  // 归档 form 上还有 problem_upload[contest]（目标比赛），确认默认值
  const uploadForm = page.locator('form:has(input[name="problem_upload[archive]"])')
  const contestSel = uploadForm.locator('select[name="problem_upload[contest]"]')
  const selInfo = await contestSel.evaluate((s) => ({
    value: s.value,
    selected: s.options[s.selectedIndex]?.text?.trim(),
    count: s.options.length,
  })).catch(() => null)
  console.log('problem_upload[contest] =', selInfo)

  await Promise.all([
    page.waitForNavigation({ waitUntil: 'domcontentloaded' }).catch(() => {}),
    uploadForm.locator('button[type=submit], input[type=submit]').first().click(),
  ])
  await page.waitForTimeout(3500)

  const body = await page.evaluate(() => document.body.innerText)
  console.log('\n提交后 URL:', page.url())
  const msgs = await page.$$eval('.alert, .flash, .notification, .messages', (as) => as.map((a) => a.textContent.replace(/\s+/g, ' ').trim()).filter(Boolean))
  console.log('消息:', msgs)
  console.log('正文前 600:', body.slice(0, 600).replace(/\n+/g, ' | '))

  // 回题库看 testcases 数
  await page.goto(`${B}/jury/problems`, { waitUntil: 'domcontentloaded' })
  const after = await page.$$eval('table tr', (trs) => trs.slice(1).map((tr) => tr.textContent.replace(/\s+/g, ' ').trim()).filter(Boolean))
  console.log('\n=== 上传后题库 ===')
  after.slice(0, 6).forEach((t) => console.log('  ' + t.slice(0, 75)))

  await browser.close()
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
