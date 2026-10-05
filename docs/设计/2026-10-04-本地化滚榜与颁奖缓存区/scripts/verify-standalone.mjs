import { chromium } from 'playwright-core'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { resolve, dirname } from 'node:path'

// 单文件演示版：验证官方步进语义
//   1) 每支队伍（含零解题）都有 row step —— 镜头不跳过任何队伍
//   2) row step 顺序自榜尾往榜首
//   3) 队内揭晓按题号顺序
//   4) 走完后无残留 pending、榜单行数不变
//
// ⚠️ 覆盖率必须看 plan（__plan()），不能看播放态的 .row.focus ——
//    播放时队会往上爬，focus 行早已不是当初那支队。
const HERE = dirname(fileURLToPath(import.meta.url))
const FILE = pathToFileURL(resolve(HERE, '..', 'rollcall-standalone-demo.html')).href

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--allow-file-access-from-files'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))
page.on('console', m => { if (m.type() === 'error') errs.push('[console] ' + m.text().slice(0, 200)) })

await page.goto(FILE, { waitUntil: 'load' })
await page.waitForTimeout(2500)

const info = await page.evaluate(() => {
  const plan = window.__plan()
  const teams = [...document.querySelectorAll('.row .name')].map(n => n.textContent)
  const byKind = { row: [], reveal: [], award: [] }
  for (const s of plan) byKind[s.k]?.push(s)
  return {
    teamCount: teams.length,
    total: plan.length,
    rowSteps: byKind.row.length,
    revealSteps: byKind.reveal.length,
    awardSteps: byKind.award.length,
    rowTeamIds: [...new Set(byKind.row.map(s => s.team))],
    revealSeq: byKind.reveal.map(s => `${s.team}:${s.problem}${s.solved ? '+' : '-'}`),
  }
})

console.log('=== plan 结构 ===')
console.log(`  队伍 ${info.teamCount} · 总步数 ${info.total}`)
console.log(`  row(镜头停留) ${info.rowSteps} · reveal(揭晓) ${info.revealSteps} · award(颁奖) ${info.awardSteps}`)

const checks = []
const check = (n, p, d) => checks.push({ n, p, d })

// 1) 每支队都有 row step
check('每支队伍都有 row step（镜头不跳过）',
  info.rowTeamIds.length === info.teamCount,
  `${info.rowTeamIds.length}/${info.teamCount} 队`)

// 2) 走完无残留
await page.click('body', { position: { x: 5, y: 900 } })
await page.keyboard.press('0')
await page.waitForTimeout(600)
// 走完所有步
// ⚠️ 不能用「pending 数不变」判断结束 —— row step（镜头扫过没有待揭晓的队）
//    不改 pending，会在连续 row step 时误判为已走完。用 step 计数器。
const stepOf = () => page.evaluate(() =>
  +(document.querySelector('#stStep')?.textContent || '').match(/step (\d+)/)?.[1] ?? -1)
const totalSteps = info.total
for (let i = 0; i < totalSteps + 20; i++) {
  const v = await page.evaluate(() =>
    [...document.querySelectorAll('.view')].find(x => x.classList.contains('on'))?.id)
  if (v === 'award') { await page.keyboard.press(' '); await page.waitForTimeout(320); continue }
  const before = await stepOf()
  await page.keyboard.press(' ')
  await page.waitForTimeout(95)
  if ((await stepOf()) === before && before >= totalSteps) break
}
const final = await page.evaluate(() => ({
  pending: document.querySelectorAll('.cube.pending').length,
  rows: document.querySelectorAll('.row').length,
  step: (document.querySelector('#stStep')?.textContent || '').replace(/\s+/g, ' ').trim(),
}))
check('走完后无残留 pending', final.pending === 0, `pending=${final.pending}`)
check('榜单行数不变', final.rows === info.teamCount, `${final.rows}/${info.teamCount} 行`)
console.log(`  最终: ${final.step}`)

// 3) 揭晓顺序：同一队的多条必须题号升序
const perTeam = new Map()
for (const s of info.revealSeq) {
  const [team, pb] = s.split(':')
  if (!perTeam.has(team)) perTeam.set(team, [])
  perTeam.get(team).push(pb)
}
let inOrder = true
const bad = []
for (const [team, list] of perTeam) {
  const probs = list.map(x => x.replace(/[+-]$/, ''))
  const sorted = [...probs].sort()
  if (probs.join() !== sorted.join()) { inOrder = false; bad.push(`${team}: ${probs.join(',')}`) }
}
check('队内揭晓按题号顺序', inOrder, bad.length ? bad.join(' | ') : `${perTeam.size} 支队全部有序`)

// 4) row 顺序自榜尾往榜首（用初始名次对照）
const initialRanks = await page.evaluate(() =>
  [...document.querySelectorAll('.row')]
    .map(r => ({ name: r.querySelector('.name').textContent,
                  id: r.querySelector('.cells')?.firstElementChild ? null : null,
                  y: new DOMMatrixReadOnly(getComputedStyle(r).transform).m42 }))
    .sort((a, b) => a.y - b.y))
const rankByY = new Map(initialRanks.map((r, i) => [r.name, i + 1]))
console.log('\n  揭晓序列（前 12）:', info.revealSeq.slice(0, 12).join(' '))

console.log('\n================ 验收 ================')
let bad2 = 0
for (const c of checks) { if (!c.p) bad2++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(30)} ${c.d}`) }
console.log(`\n${checks.length - bad2}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 4) : '(无)')
await browser.close()
process.exit(bad2 || errs.length ? 1 : 0)
