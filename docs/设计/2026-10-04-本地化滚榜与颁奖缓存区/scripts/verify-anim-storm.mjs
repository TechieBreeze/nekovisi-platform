import { chromium } from 'playwright-core'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { resolve, dirname } from 'node:path'

/**
 * 命令风暴下的动画正确性。
 *
 * 复现真实操作：设置页（或自动播放）连续快速下发 advance 命令，
 * 每一支队伍都必须最终到达自己的目标名次 —— 不能卡在半路。
 *
 * ⚠️ 判据是内核的 animator（value == targetRank），不是行距：
 *    队伍卡在半路时行距也是"稳定"的。
 */
// 默认指到项目里的单文件 demo；可用 RC_DEMO 覆盖
const DEMO = process.env.RC_DEMO || resolve(
  '/home/ubuntu/projects/nekovisi-platform/docs/设计/' +
  '2026-10-04-本地化滚榜与颁奖缓存区/rollcall-standalone-demo.html')
const FILE = pathToFileURL(DEMO).href

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--allow-file-access-from-files'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push(e.message))
await page.goto(FILE, { waitUntil: 'load' })
await page.waitForTimeout(2500)

const dbg = () => page.evaluate(() => {
  const k = window.__rc
  const d = k.getDebug()
  return {
    step: d.step, planLength: d.planLength,
    anims: d.anims,
    notAt: d.anims.filter(a => a.value !== null && Math.abs(a.value - a.targetRank) > 0.01)
            .map(a => `#${a.targetRank}${a.id}:${a.value}`),
    order: d.order.map(o => `${o.rank}|${o.solved}|${o.penalty}|${o.id}`),
  }
})

const waitSettled = async (maxMs = 12000) => {
  const t0 = Date.now()
  while (Date.now() - t0 < maxMs) {
    await page.waitForTimeout(200)
    const d = await dbg()
    if (d.notAt.length === 0) return { ok: true, ms: Date.now() - t0 }
  }
  return { ok: false, ms: maxMs }
}

const checks = []
const check = (n, p, d) => checks.push({ n, p, d })

// 场景 1：慢速逐步（每步 1.2 秒，给动画留足时间）
console.log('\n[场景1] 慢速逐步（每步 1.2s）')
for (let i = 0; i < 9; i++) {
  await page.keyboard.press(' ')
  await page.waitForTimeout(1200)
}
let s1 = await waitSettled()
let d1 = await dbg()
check('慢速逐步：全部到位', s1.ok, `${d1.step} 步, ${d1.notAt.length} 支未到位 ${d1.notAt.slice(0,3).join(' ')}`)

// 场景 2：命令风暴（每 120ms 一步，连发 12 步）—— 模拟设置页狂按空格
console.log('\n[场景2] 命令风暴（每 120ms 一步 × 12）')
await page.keyboard.press('0')
await page.waitForTimeout(1500)
const before2 = (await dbg()).step
for (let i = 0; i < 12; i++) {
  await page.keyboard.press(' ')
  await page.waitForTimeout(120)
}
let s2 = await waitSettled(15000)
let d2 = await dbg()
check('命令风暴：全部到位', s2.ok, `${before2} → ${d2.step} 步, ${d2.notAt.length} 支未到位 ${d2.notAt.slice(0,3).join(' ')}`)

// 名次规则
let bad = []
for (let i = 1; i < d2.order.length; i++) {
  const a = d2.order[i - 1].split('|').map(Number)
  const b = d2.order[i].split('|').map(Number)
  if (a[1] < b[1] || (a[1] === b[1] && a[2] > b[2]))
    bad.push(`#${a[0]}(${a[1]}/${a[2]}) → #${b[0]}(${b[1]}/${b[2]})`)
}
check('名次满足 ICPC 规则', bad.length === 0, bad.join(' | ') || '✓')

// DOM 位置与名次一致
const domCheck = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.row')].map(r => ({
    rank: +r.querySelector('.rank').textContent,
    y: Math.round(r.getBoundingClientRect().top),
  })).sort((a, b) => a.y - b.y)
  const seq = rows.map(r => r.rank)
  const mono = seq.every((r, i) => i === 0 || r === seq[i - 1] + 1)
  return { seq, mono, gaps: rows.slice(1).map((r, i) => r.y - rows[i].y) }
})
check('DOM 行位置与名次一致', domCheck.mono, `y序名次=${domCheck.seq.join(',')}`)
check('行距均匀', new Set(domCheck.gaps).size === 1, `gaps=${[...new Set(domCheck.gaps)].join('/')}`)

await page.screenshot({ path: '/tmp/rc-storm.png' })

console.log('\n================ 验收 ================')
let n = 0
for (const c of checks) { if (!c.p) n++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(24)} ${c.d}`) }
console.log(`\n${checks.length - n}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(n || errs.length ? 1 : 0)
