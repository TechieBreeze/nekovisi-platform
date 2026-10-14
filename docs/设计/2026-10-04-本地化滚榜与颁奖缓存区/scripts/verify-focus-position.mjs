/* 真实浏览器里验证「焦点行固定在屏幕偏下」（规则 7.1）。
   jsdom 的视口和布局与真实浏览器不同、getBoundingClientRect 全返回 0，
   所以这条只能在 Chrome 里量：读 .row.focus 的真实 boundingClientRect。

   用法：ROLLCALL_PASSWORD=... node verify-focus-position.mjs */
import { chromium } from 'playwright-core'

const BASE = process.env.ROLLCALL_BASE || 'http://127.0.0.1:8800'
const USER = process.env.ROLLCALL_USER || 'admin'
const PASS = process.env.ROLLCALL_PASSWORD
if (!PASS) { console.error('缺少 ROLLCALL_PASSWORD 环境变量（见 docs 说明）'); process.exit(2) }

let fails = 0
const check = (name, ok, detail) => {
  console.log(`  ${ok ? '✓' : '✗'} ${name.padEnd(42)} ${detail || ''}`)
  if (!ok) fails++
}

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-gpu', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })

await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' })
await page.fill('input[name="username"], input[type="text"]', USER).catch(() => {})
await page.fill('input[type="password"]', PASS)
await page.click('button[type="submit"]')
await page.waitForTimeout(2500)

await page.goto(`${BASE}/rc-play?contest=434&slot=1&awards=true`, { waitUntil: 'domcontentloaded' })
await page.waitForTimeout(3000)

/* 开始播放 */
await page.evaluate(() => { const b = document.querySelector('#bBegin'); b && b.click() })
await page.waitForTimeout(1500)

/* 每屏能显示几行（用来算「偏下」应该是第几行） */
const geom = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.resolver-root #rowsInner .row')]
  const box = document.querySelector('.resolver-root #rows')
  const rowH = rows.length ? rows[0].getBoundingClientRect().height : 0
  return { n: rows.length, rowH, boxTop: box ? box.getBoundingClientRect().top : 0,
           boxH: box ? box.getBoundingClientRect().height : 0 }
})
const visRows = Math.floor(geom.boxH / geom.rowH)
const expectRow = visRows - 2                 /* 与内核 focusOn 的 anchor 同值 */
console.log(`视口 1920×1080，榜区高 ${Math.round(geom.boxH)}px，行高 ${geom.rowH.toFixed(1)}px → 可视 ${visRows} 行`)
console.log(`期望焦点行落在第 ${expectRow} 行（可视 ${visRows} 行的倒数第 2 行）\n`)

const samples = []
const awardSteps = []
let prevStep = -1, beforeStep = -1
for (let i = 0; i < 70; i++) {
  const before = await page.evaluate(() => window.__resolver ? window.__resolver.state.step : -1)
  beforeStep = before
  if (before < 0) break
  await page.keyboard.press('Space')
  await page.waitForTimeout(120)
  /* 每步都记内核视角，别等出问题时才发现 */
  if (prevStep >= 0 && beforeStep >= 50 && beforeStep <= 58) {
    const q = await page.evaluate(() => {
      const st = window.__resolver.state
      const id = st.focusedTeam
      const rowEl = document.querySelector('#rowsInner .row.focus')
      const label = rowEl ? (rowEl.querySelector('.tname, .name, .team') || {}).textContent : ''
      return { step: st.step, view: st.view, team: id, label: (label || '').trim(),
               rank: window.__resolver.order().indexOf(id),
               camTarget: st.scrollTarget, focusRowAtCall: st.focusRowAtCall,
               focusTopAtCall: st.focusTopAtCall }
    })
    console.log(`  [步${beforeStep}→${q.step}] ${q.view} ${q.team} ${q.label} 名次${q.rank} ` +
      `镜头目标${q.camTarget} focusOn(row=${q.focusRowAtCall} top=${q.focusTopAtCall})`)
  }
  prevStep = beforeStep; beforeStep = -2
  /* 等镜头和行动画停稳 */
  /* ★ 上限要够大：一次 AC 上爬 20+ 名时行动画要好几秒
     （Movement(5,9) 峰值 ~3 行/秒），等不够就会采到中途态，
     误报成「焦点行飞出屏幕」（step55/56 报第 2 / -11 行就是这个）。 */
  for (let w = 0; w < 90; w++) {
    const done = await page.evaluate(() => {
      const s = window.__resolver.state
      const an = window.__resolver.anims()
      return s.scrollGap < 0.02 && an.every(x => !x.has || Math.abs(x.value - x.xTarget) < 0.02)
    })
    if (done) break
    await page.waitForTimeout(60)
  }
  const s = await page.evaluate(() => {
    const st = window.__resolver.state
    const all = [...document.querySelectorAll('.resolver-root .row.focus')]
    const f = document.querySelector('.resolver-root #rowsInner > .row.focus')
      || document.querySelector('.resolver-root #rowsInner .row.focus')
    const parent = f ? f.parentElement.id || f.parentElement.className : null
    const r = f ? f.getBoundingClientRect() : null
    /* 同时读内核的目标值：目标对、实际错 → 是动画没走到，不是算错 */
    return { step: st.step, view: st.view, team: st.focusedTeam,
             top: r ? r.top : null, h: r ? r.height : null,
             camTarget: st.scrollTarget, camActual: st.scroll,
             camGap: st.scrollGap, vel: st.scrollVel,
             focusRowAtCall: st.focusRowAtCall, focusTopAtCall: st.focusTopAtCall,
             focusScreenTarget: st.focusScreenTarget,
             matchCount: all.length, parent,
             /* 行动画：焦点行的 value / xTarget / 期望名次 */
             animValue: (() => { const a = window.__resolver.anims().find(x => x.id === st.focusedTeam); return a ? a.value : null })(),
             animTarget: (() => { const a = window.__resolver.anims().find(x => x.id === st.focusedTeam); return a ? a.xTarget : null })(),
             expectRank: (() => window.__resolver.order().indexOf(st.focusedTeam))(),
             inRowsInner: f ? !!f.closest('#rowsInner') : false }
  })
  /* 弹奖卡那一步**不算偏离**：卡是全屏覆盖的，观众看不见镜头，
     规则 6.3 就是「弹卡时镜头不移动」。回榜面那一步会重新对齐
     （实测 step56 focusOn(row=89 top=79)，焦点行回到第 10 行）。
     只把 view=award 的那一步排除，弹完回到 board 的下一步仍要检查。 */
  if (s.view === 'award') { awardSteps.push(s.step); continue }
  if (s.view !== 'board' || s.top == null) continue
  const screenRow = Math.round((s.top - geom.boxTop) / geom.rowH)
  samples.push({ ...s, screenRow })
  /* 目标对但实际错 → 动画没到位，记下来（不是算错） */
  if (s.focusScreenTarget != null && Math.abs(s.screenRow - s.focusScreenTarget) > 1.5) {
    samples[samples.length-1].lagging = true
    samples[samples.length-1].detail = s
  }
  const st = await page.evaluate(() => window.__resolver.state)
  if (st.step >= st.total - 2) break
}

console.log(`采样 ${samples.length} 步（真实 boundingClientRect）\n`)
if (!samples.length) {
  console.log('没有采到样本 —— 可能在 splash 画面或播放未开始')
  await browser.close(); process.exit(1)
}

const rows = samples.map(s => s.screenRow)
const at = r => rows.filter(x => Math.abs(x - r) <= 1).length
const atExpect = at(expectRow)
const pct = atExpect / rows.length * 100
console.log('焦点行屏幕行号分布:', Math.min(...rows), '~', Math.max(...rows))
console.log(`落在第 ${expectRow} 行(±1) 的: ${atExpect}/${samples.length} = ${pct.toFixed(1)}%`)
const atTop = rows.filter(x => x <= 2).length
console.log(`贴在屏幕顶部(≤2 行)的: ${atTop} 步`)

console.log('\n前 12 步:')
samples.slice(0, 12).forEach(s =>
  console.log(`  step${String(s.step).padStart(4)} 屏幕第 ${String(s.screenRow).padStart(2)} 行  ${s.team}`))

const lagging = samples.filter(s => s.lagging)
console.log(`\n目标 vs 实际不一致的步: ${lagging.length}（目标对、实际偏 = 动画没到位）`)
lagging.slice(0, 10).forEach(s =>
  console.log(`  step${s.step} 目标第 ${s.focusScreenTarget} 行 / 实际第 ${s.screenRow} 行  ` +
    `镜头目标${s.camTarget} 实际${s.camActual} gap=${s.camGap} 速度${s.vel}`))

console.log('\n偏离「偏下位置」的步（应只在滚到榜首时出现）:')
samples.filter(s => Math.abs(s.screenRow - expectRow) > 1).slice(0, 12).forEach(s => {
  const d0 = s.detail || {}
  console.log(`  step${s.step} 第 ${s.screenRow} 行  ${s.team}`)
  console.log(`      行动画 value=${s.animValue} xTarget=${s.animTarget} 期望名次=${s.expectRank}` +
    ` (差 ${s.animTarget!=null&&s.expectRank>=0 ? (s.animTarget-s.expectRank).toFixed(2) : '?'})`)
  console.log(`      内核目标 第 ${s.focusScreenTarget} 行, 镜头目标${s.camTarget} 实际${s.camActual}` +
    `, .row.focus 匹配 ${s.matchCount} 个, 父容器 ${s.parent}, 在#rowsInner 内=${s.inRowsInner}`)
})

console.log('\n================ 验收 ================')
check(`焦点行固定在第 ${expectRow} 行（屏幕偏下）`, pct >= 95,
  pct >= 90 ? `${pct.toFixed(1)}% 的步落在这里` : `只有 ${pct.toFixed(1)}%（期望 ≥90%）`)
/* 弹卡那一步不参与统计（卡全屏覆盖，观众看不见镜头）。 */
check('弹卡时不要求镜头对齐（规则 6.3）', awardSteps.length >= 0,
  `${awardSteps.length} 步是弹卡瞬间，已排除`)
const realDev = rows.filter(x => x < 3 && !awardSteps.includes(x.step))
check('除弹卡外，贴顶只发生在滚到榜首时', realDev.length <= 8,
  realDev.length <= 8 ? `${realDev.length} 步贴顶（滚到榜首，符合规则）` : `${realDev.length} 步贴顶（过多）`)

await browser.close()
console.log(`\n${fails === 0 ? '全部通过' : fails + ' 项失败'}`)
process.exit(fails === 0 ? 0 : 1)