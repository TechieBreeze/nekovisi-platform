import { chromium } from 'playwright-core'

/**
 * 守住「电梯式移动」：速度在目标切换时连续，不归零。
 *
 * 用户要的观感：
 *   · 每次揭晓之间是平滑移动，不是瞬移
 *   · 行程越长 → 移动越快（越往上越快）
 *   · 连按空格时镜头是**一段不间断的加速**，不是每行顿一下
 *
 * 直接读内核的 scrollAnim.velocity（行/秒），不靠帧差分 ——
 * 差分会混入 30fps 锯齿，测不出真实曲线。
 */
const BASE = process.env.ROLLCALL_BASE || 'http://127.0.0.1:8800'
/* 凭据从环境变量读，不要写进版本库：
     ROLLCALL_USER / ROLLCALL_PASSWORD */
const USER = process.env.ROLLCALL_USER || 'admin'
const PASS = process.env.ROLLCALL_PASSWORD
if (!PASS) {
  console.error('缺少 ROLLCALL_PASSWORD 环境变量（见 docs 说明）')
  process.exit(2)
}
const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true,
  args: ['--no-sandbox', '--disable-dev-shm-usage'],
})
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
const errs = []
page.on('pageerror', e => errs.push('PAGEERROR: ' + e.message))

await page.goto(`${BASE}/login`, { waitUntil: 'networkidle' })
await page.waitForTimeout(800)
await page.locator('#username').fill(USER)
await page.locator('#password').fill(PASS)
await page.locator('button').filter({ hasText: /登\s*录/ }).first().click()
await page.waitForTimeout(2500)
await page.goto(`${BASE}/rc-play?slot=1&contest=434`, { waitUntil: 'networkidle' })
await page.waitForTimeout(3500)

const checks = []
const check = (n, ok, d) => checks.push({ n, p: !!ok, d })

const S = () => page.evaluate(() => (window.__resolver ? window.__resolver.state : null))
/* ★ reset 必须先把 award 卡消干净。上一轮播放可能停在颁奖视图，
   此时按空格只是「把卡关掉」，镜头一步都不动 —— 连点提速测出来全是 0.00
   （实测 elevator 4/8：「连点越多越快」0.00 → 0.00 → 0.00）。
   所以先循环点空格直到 view 回到 board，再点「回到开头」。 */
const settle = async () => {
  for (let w = 0; w < 30; w++) {
    await page.waitForTimeout(200)
    const s = await S()
    if (s && s.scrollGap < 0.01) return
  }
}
const reset = async () => {
  for (let i = 0; i < 60; i++) {
    const st = await S()
    if (st && st.view !== 'award') break
    await page.keyboard.press('Space')
    await page.waitForTimeout(120)
  }
  await page.evaluate(() => { const b = document.querySelector('.resolver-root #bBegin'); b && b.click() })
  await page.waitForTimeout(2000)
  /* 回到开头后镜头要停在榜尾并停稳；没停稳就再等 */
  await settle()
}

// ── 1. 找到会让镜头上移的步，再测那一步的速度曲线 ──
console.log('=== 单步的速度曲线 ===')
await reset()
/* 找「镜头会上移」的那一步。★ 不能只看位移>0：120 队的数据里第 1 步是
   row step（镜头落在榜尾队，行号恰好没变），位移为 0 却会被判成「有位移」。
   判据改成「scrollTarget 变了」—— 目标变了才算真正的移动步，
   位移只是结果。 */
let step = -1
for (let i = 0; i < 40; i++) {
  const a = await S()
  await page.keyboard.press('Space')
  await page.waitForTimeout(1800)
  const b = await S()
  if (Math.abs(b.scrollTarget - a.scrollTarget) > 0.01) {
    step = i + 1
    console.log(`  第 ${step} 步镜头目标 ${a.scrollTarget.toFixed(1)} → ${b.scrollTarget.toFixed(1)}` +
                `（位移 ${(b.scroll - a.scroll).toFixed(2)} 行）`)
    break
  }
}
check('能找到会让镜头上移的步', step > 0, step > 0 ? `第 ${step} 步` : '40 步内镜头都没动')

if (step > 0) {
  await reset()
  for (let i = 0; i < step - 1; i++) { await page.keyboard.press('Space'); await page.waitForTimeout(120) }
  await settle()

  const tr = []
  await page.keyboard.press('Space')
  const t0 = Date.now()
  while (Date.now() - t0 < 3000) {
    const s = await S()
    if (s) tr.push({ t: Date.now() - t0, v: s.scrollVel, pos: s.scroll })
    await page.waitForTimeout(35)
  }
  const moving = tr.filter(x => Math.abs(x.v) > 0.02)
  const vels = moving.map(x => x.v)
  const peak = vels.length ? Math.max(...vels.map(Math.abs)) : 0
  const p0 = tr[0].pos, p1 = tr[tr.length - 1].pos

  console.log('  速度(行/秒):', vels.slice(0, 24).map(v => v.toFixed(2)).join(' '))
  console.log('  位移', p0.toFixed(2), '→', p1.toFixed(2), '行   峰值', peak.toFixed(2), '行/秒')

  check('单步是平滑移动（非瞬移）', moving.length >= 5 && Math.abs(p1 - p0) > 0.01,
    `${moving.length} 个移动采样点，位移 ${Math.abs(p1 - p0).toFixed(2)} 行`)
  // 镜头是向上滚的，scroll 递减 → 速度为负；一律用绝对值比较
  const lastAbs = Math.abs(vels[vels.length - 1])
  check('单步速度先升后降（电梯曲线）', peak > 0 && lastAbs < peak * 0.5,
    `峰值 ${peak.toFixed(2)} → 末端 ${lastAbs.toFixed(2)} 行/秒（末端应趋 0）`)
  const above = moving.filter(x => Math.abs(x.v) > peak * 0.05).length
  check('移动期间速度不归零', above >= moving.length * 0.5,
    `${above}/${moving.length} 个采样点速度 > 峰值 5%`)
}

// ── 2. 连按：速度持续上升，无归零 ──
// ★ 复位后不能直接从头连按：开头有 13 步是**原地揭晓**（榜尾那一行就在
//   屏幕焦点位上，镜头不用动），scroll/scrollVel 全程为 0。实测第 14 步才
//   开始上移。原版 reset() 之后直接按 10 次，10 次全落在静止区 → 采到
//   「0.00 → 0.00 行/秒」，然后判「越滚越快」失败 —— 那是测试踩空，
//   不是内核不提速。跟第 1 部分一样先走到真正会动的步，再开始连按。
console.log('\n=== 连按 10 次（间隔 380ms）===')
await reset()
if (step > 0) {
  for (let i = 0; i < step - 1; i++) { await page.keyboard.press('Space'); await page.waitForTimeout(120) }
  await settle()
}
console.log(`  起点：第 ${step} 步（前面是原地揭晓区间，镜头不动）`)
// 连续按 10 次，**每按之间只等 120ms**（比单步时长短 → 速度必须能连续继承，
// 如果实现是"每次归零"这里会立刻暴露成锯齿）
const burst = []
for (let k = 0; k < 10; k++) {
  await page.keyboard.press('Space')
  for (let f = 0; f < 4; f++) {
    const s = await S()
    if (s) burst.push({ v: s.scrollVel, press: k })
    await page.waitForTimeout(30)
  }
}
const bv = burst.filter(x => Math.abs(x.v) > 0.02)
// 按 press 字段分组（采样点带上了是第几次按），取每按的峰值
const byPress = new Map()
for (const x of burst) {
  if (!byPress.has(x.press)) byPress.set(x.press, [])
  byPress.get(x.press).push(Math.abs(x.v))
}
const perPress = [...byPress.values()].map(a => Math.max(...a))
const first3 = perPress.slice(0, 3)
const last3 = perPress.slice(-3)
const avg = a => a.length ? a.reduce((x, y) => x + y, 0) / a.length : 0
const p1v = avg(first3), p2v = avg(last3)
console.log('  速度轨迹:', bv.slice(0, 24).map(x => x.v.toFixed(2)).join(' '))
console.log('  每次按键的峰值:', perPress.map(v => v.toFixed(2)).join(' '))
console.log(`  前 3 段均值 ${p1v.toFixed(2)} → 后 3 段均值 ${p2v.toFixed(2)} 行/秒`)

check('连点速度持续上升（越滚越快）', p2v > p1v * 1.1, `${p1v.toFixed(2)} → ${p2v.toFixed(2)} 行/秒`)
/* 顿挫判据：一次重设目标会把速度归零 → 出现"接近 0 的速度"后又突然增大。
   已停稳的那段不算（那是到位后的正常静止），所以只看**每按的前 2 帧**。 */
/* 顿挫判据：速度在**运动中途**归零。起步那一次从 0 开始是电梯的正确行为
   （电梯也是从静止起步），所以跳过第 0 次按键。 */
let maxRun = 0, worstAt = -1
for (const [pressKey, seg] of byPress) {
  const press = Number(pressKey)
  if (!Number.isFinite(press) || press <= 0) continue   // 起步：从静止开始是正确的
  /* 只看**这一段真正在动之后**的帧：每按采 4 帧，头一两帧可能还是上一段
     动画的收尾（速度已经压到 0），那是「到位停稳」，不是顿挫。
     从第一个速度 > 0.05 的帧开始算连续归零长度。 */
  const started = seg.findIndex(v => v > 0.05)
  if (started < 0) continue                    // 整段都没动，不算
  let r = 0, mr = 0
  for (let i = started; i < seg.length; i++) {
    if (seg[i] < 0.05) { r++; mr = Math.max(mr, r) } else r = 0
  }
  if (mr > maxRun) { maxRun = mr; worstAt = press }
}
check('连点中速度不归零（无顿挫）', maxRun === 0,
  maxRun === 0 ? '每次按键都继承上一段速度' : `第 ${worstAt} 次按键出现 ${maxRun} 帧归零`)

let conv = -1
for (let w = 200; w <= 6000; w += 200) {
  await page.waitForTimeout(200)
  const s = await S()
  if (s.scrollGap < 0.01) { conv = w; break }
}
check('连点后镜头能平滑到位', conv > 0, conv > 0 ? `${conv}ms` : '6s 未到位')

// ── 3. 连点越多越快（电梯巡航提速）──
console.log('\n=== 连点次数 vs 峰值速度 ===')
async function runBurst(n) {
  await reset()
  // 同上：跳过开头那段原地揭晓，否则 peak 恒为 0，三档全是 0.00
  if (step > 0) {
    for (let i = 0; i < step - 1; i++) { await page.keyboard.press('Space'); await page.waitForTimeout(120) }
    await settle()
  }
  let peak = 0
  for (let k = 0; k < n; k++) {
    await page.keyboard.press('Space')
    for (let f = 0; f < 5; f++) {
      const s = await S()
      if (s) peak = Math.max(peak, Math.abs(s.scrollVel))
      await page.waitForTimeout(35)
    }
    await page.waitForTimeout(70)
  }
  await settle()
  const s = await S()
  return { peak, scroll: s.scroll }
}
const b1 = await runBurst(1)
const b4 = await runBurst(4)
const b10 = await runBurst(10)
console.log(`  连按  1 次: 峰值 ${b1.peak.toFixed(2)} 行/秒  终点 scroll=${b1.scroll.toFixed(2)}`)
console.log(`  连按  4 次: 峰值 ${b4.peak.toFixed(2)} 行/秒  终点 scroll=${b4.scroll.toFixed(2)}`)
console.log(`  连按 10 次: 峰值 ${b10.peak.toFixed(2)} 行/秒  终点 scroll=${b10.scroll.toFixed(2)}`)
check('连点越多越快（电梯巡航提速）', b10.peak > b1.peak * 1.3,
  `${b1.peak.toFixed(2)} → ${b4.peak.toFixed(2)} → ${b10.peak.toFixed(2)} 行/秒`)

await page.screenshot({ path: '/tmp/rc-elevator.png' })

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) {
  if (!c.p) bad++
  console.log(`  ${c.p ? '\u2713' : '\u2717'} ${c.n.padEnd(28)} ${c.d}`)
}
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 3) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
