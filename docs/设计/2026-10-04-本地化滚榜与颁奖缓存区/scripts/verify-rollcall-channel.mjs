import { chromium } from 'playwright-core'

/**
 * 跨标签页同步通道验证（不依赖设置页登录）。
 *
 * 真实同源双标签页 + 真实 BroadcastChannel。设置页在 AppShell 里要登录，
 * 密码不在仓库里，所以这个脚本用**播放器自己**作为命令发起方：
 *   标签页 A = 播放台（public，���开）
 *   标签页 B = 第二个播放台（模拟设置页角色：只发命令 + 收状态）
 * 这样能完整验证通道的收发、seq 去重、心跳 —— 也就是设置页/播放台之间的
 * 全部交互逻辑。设置页的 UI（按钮、键盘）另行用有登录态时验证。
 */
const BASE = 'http://127.0.0.1:5199'
const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'],
})
const ctx = await browser.newContext({ viewport: { width: 1920, height: 1080 } })
const errs = []
const hook = (p, tag) => {
  p.on('pageerror', e => errs.push(`[${tag}] ${e.message}`))
  p.on('console', m => {
    if (m.type() === 'error') errs.push(`[${tag}] ${m.text().slice(0, 200)}`)
    else if (m.text().includes('resolver')) console.log(`  [${tag}:${m.type()}]`, m.text().slice(0, 180))
  })
}

// ── 标签页 A：播放台 ──
const player = await ctx.newPage()
hook(player, '播放台A')
await player.goto(`${BASE}/rc-play`, { waitUntil: 'networkidle' })
await player.waitForTimeout(2500)

const checks = []
const check = (n, p, d) => checks.push({ n, p, d })

const mounted = await player.evaluate(() => ({
  url: location.pathname,
  rows: document.querySelectorAll('.row').length,
  cubes: document.querySelectorAll('.cube').length,
  hudShown: document.querySelector('#hud')
    ? getComputedStyle(document.querySelector('#hud')).display !== 'none' : false,
  step: +(document.querySelector('#stStep')?.textContent || '').match(/step (\d+)/)?.[1] ?? -1,
  total: +(document.querySelector('#stStep')?.textContent || '').match(/\/ (\d+)/)?.[1] ?? -1,
  pending: document.querySelectorAll('.cube.pending').length,
}))
check('播放台免登录直接打开', mounted.url === '/rc-play', mounted.url)
check('内核已挂载 20 队', mounted.rows === 20, `${mounted.rows} 行 / ${mounted.cubes} 格`)
check('播放台无 HUD 控制条', mounted.hudShown === false, `HUD ${mounted.hudShown ? '显示' : '隐藏'}`)
check('plan 已生成', mounted.total > 0, `${mounted.step}/${mounted.total} 步 · pending ${mounted.pending}`)
console.log(`  初始: ${mounted.step}/${mounted.total}, ${mounted.rows} 队, ${mounted.cubes} 格`)

// ── 标签页 B：扮演设置页 —— 手动发命令 + 收状态 ──
const ctrl = await ctx.newPage()
hook(ctrl, '控制端')
await ctrl.goto(`${BASE}/`, { waitUntil: 'domcontentloaded' })
await ctrl.evaluate(() => {
  window.__log = []
  const ch = new BroadcastChannel('nekovisi.rollcall.v1')
  let seq = 0
  // msgId 必须是全局唯一（发送方 id + 自增 seq）—— 通道按它做窗口去重，
  // 用裸 seq 会被其他发送方的大 seq 挡掉
  window.__send = (name, payload) => {
    ch.postMessage({
      type: 'command', protocol: 1, msgId: `test-ctrl#${++seq}`,
      name, payload, from: 'test-ctrl',
    })
  }
  ch.onmessage = (ev) => {
    const m = ev.data
    if (m?.type === 'state') window.__log.push({ t: Date.now(), ...m.state })
  }
  window.__states = () => window.__log
})

const state = () => player.evaluate(() => ({
  step: +(document.querySelector('#stStep')?.textContent || '').match(/step (\d+)/)?.[1] ?? -1,
  total: +(document.querySelector('#stStep')?.textContent || '').match(/\/ (\d+)/)?.[1] ?? -1,
  view: [...document.querySelectorAll('.view')].find(v => v.classList.contains('on'))?.id,
  legend: document.querySelector('#legend')
    ? getComputedStyle(document.querySelector('#legend')).display !== 'none' : false,
  ifbox: document.querySelector('#ifbox')
    ? getComputedStyle(document.querySelector('#ifbox')).display !== 'none' : false,
  speedTxt: document.querySelector('#bSpeed')?.textContent || '',
  pending: document.querySelectorAll('.cube.pending').length,
  solved: document.querySelectorAll('.cube.solved,.cube.fts').length,
}))

// ── 1) 命令：advance ──
const s0 = await state()
await ctrl.evaluate(() => window.__send('advance'))
await player.waitForTimeout(900)
const s1 = await state()
check('跨标签页 advance 生效', s1.step === s0.step + 1, `${s0.step} → ${s1.step}`)

// ── 2) 连续 3 步 ──
for (let i = 0; i < 3; i++) {
  await ctrl.evaluate(() => window.__send('advance'))
  await player.waitForTimeout(450)
}
const s2 = await state()
check('连续多步', s2.step === s0.step + 4, `${s1.step} → ${s2.step}`)

// ── 3) reverse ──
await ctrl.evaluate(() => window.__send('reverse'))
await player.waitForTimeout(800)
const s3 = await state()
check('跨标签页 reverse 生效', s3.step === s2.step - 1, `${s2.step} → ${s3.step}`)

// ── 4) 重复 seq 去重（同 seq 发两次应只执行一次）──
const before = (await state()).step
await ctrl.evaluate(() => {
  // 同一条 msgId 发两次 —— 播放台应只执行一次（窗口去重）
  const ch = new BroadcastChannel('nekovisi.rollcall.v1')
  const msg = {
    type: 'command', protocol: 1, msgId: 'test-ctrl#dup',
    name: 'advance', from: 'test-ctrl',
  }
  ch.postMessage(msg); ch.postMessage(msg)
})
await player.waitForTimeout(900)
const after = (await state()).step
check('重复 seq 被去重（只执行一次）', after === before + 1, `${before} → ${after}`)

// ── 5) 图例 ──
await ctrl.evaluate(() => window.__send('toggleLegend'))
await player.waitForTimeout(700)
const s5 = await state()
check('跨标签页关图例', s5.legend === false, `legend=${s5.legend}`)

// ── 6) what-if ──
await ctrl.evaluate(() => window.__send('toggleInfo'))
await player.waitForTimeout(700)
const s6 = await state()
check('跨标签页关 what-if 框', s6.ifbox === false, `ifbox=${s6.ifbox}`)

// ── 7) 调速 ──
await ctrl.evaluate(() => window.__send('speedUp'))
await player.waitForTimeout(600)
const s7 = await state()
check('跨标签页加速', /1\.5/.test(s7.speedTxt), `播放台 HUD: ${s7.speedTxt}`)

// ── 8) 视图切换 ──
await ctrl.evaluate(() => window.__send('view', 'splash'))
await player.waitForTimeout(700)
const s8 = await state()
check('跨标签页切到封面', s8.view === 'splash', `view=${s8.view}`)
await ctrl.evaluate(() => window.__send('view', 'board'))
await player.waitForTimeout(700)

// ── 9) 回到开头 ──
await ctrl.evaluate(() => window.__send('begin'))
await player.waitForTimeout(1000)
const s9 = await state()
check('跨标签页回到开头', s9.step === 0, `step=${s9.step}`)

// ── 10) 状态回传（心跳）──
await player.waitForTimeout(2500)
const beats = await ctrl.evaluate(() => window.__states())
check('播放台持续回传状态（心跳）', beats.length >= 2,
  `${beats.length} 条心跳, 最新 step=${beats.at(-1)?.step}/${beats.at(-1)?.total}`)

// ── 11) giveAwards 切换会改总步数（plan() 是纯函数，长度固定）──
await ctrl.evaluate(() => window.__send('begin'))
await player.waitForTimeout(1000)
const on1 = (await state()).total
await ctrl.evaluate(() => window.__send('setGiveAwards', 'false'))
await player.waitForTimeout(1200)
const off = (await state()).total
check('关颁奖停顿后总步数减少', off < on1, `${on1} → ${off} 步`)
// 重新 begin 再开回来，对照的是"从 step 0 重算"的 plan
await ctrl.evaluate(() => window.__send('setGiveAwards', 'true'))
await player.waitForTimeout(1200)
await ctrl.evaluate(() => window.__send('begin'))
await player.waitForTimeout(1200)
const on2 = (await state()).total
check('重开颁奖停顿后步数恢复', on2 === on1, `${off} → ${on2} 步（对照 ${on1}）`)

// 收尾：恢复默认显示（图例开、what-if 开），走到一个典型中间步再截图
await ctrl.evaluate(() => window.__send('setGiveAwards', 'true'))
await ctrl.evaluate(() => window.__send('toggleLegend'))    // 之前关过 → 开回来
await ctrl.evaluate(() => window.__send('toggleInfo'))      // 同上
await ctrl.evaluate(() => window.__send('begin'))
await player.waitForTimeout(1000)
// 每步之间要给动画留时间：行位移动画是 PresContest 的梯形速度曲线，
// 位移大时要跑 1~2 秒。命令连发后统一等落定（下面有轮询）。
for (let i = 0; i < 9; i++) {
  await ctrl.evaluate(() => window.__send('advance'))
  await player.waitForTimeout(300)
}
const shot = await player.evaluate(() => {
  const rows = [...document.querySelectorAll('.row')].filter(r => {
    const b = r.getBoundingClientRect()
    return b.top >= 0 && b.bottom <= innerHeight
  })
  return {
    visibleRows: rows.length,
    legend: getComputedStyle(document.querySelector('#legend')).display !== 'none',
    step: (document.querySelector('#stStep')?.textContent || '').replace(/\s+/g, ' ').trim(),
  }
})
// TEAMS_PER_SCREEN=12 是官方值：布局按 12 行算高，但 #stats 汇总行占了
// 底部一行，第 12 行会略微溢出可视区 —— 官方同样如此（镜头会滚过去）。
// 这里只要求"满屏"（≥11 队）且图例可见。
check('典型播放态：满屏 + 图例可见',
  shot.visibleRows >= 11 && shot.legend, `${shot.visibleRows} 队同屏, legend=${shot.legend}, ${shot.step}`)
console.log(`  截图态: ${shot.step}, ${shot.visibleRows} 队同屏, 图例${shot.legend ? '开' : '关'}`)

// 等动画真正落定：轮询内核的 animator，全部到达目标名次才算稳。
// ⚠️ 不能只等「行距连续两次一致」—— 队伍卡在半路时行距也是稳定的，
// 那正是我们要抓的 bug。必须等 value == targetRank。
// （2026-10 教训：曾用行距判断落定，误判 6 支队伍卡在半路为「已稳定」。）
const settled = await (async () => {
  for (let i = 0; i < 40; i++) {
    await player.waitForTimeout(250)
    const d = await player.evaluate(() => {
      const dbg = window.__dbg?.()
      if (!dbg) return { ok: false, n: -1 }
      const notAt = dbg.anims.filter(a => a.value !== null && Math.abs(a.value - a.targetRank) > 0.01)
      return { ok: notAt.length === 0, n: notAt.length }
    })
    if (d.ok) return { stable: true, waited: (i + 1) * 250 }
    if (i === 39) return { stable: false, waited: 10000, stuck: d.n }
  }
  return { stable: false, waited: 10000 }
})()
console.log(`  动画落定: ${settled.stable ? '已全部到位' : `仍有 ${settled.stuck} 支未到位`} (等 ${settled.waited}ms)`)

const layout = await player.evaluate(() => {
  const rows = [...document.querySelectorAll('.row')].map(r => {
    const b = r.getBoundingClientRect()
    return {
      rank: +r.querySelector('.rank').textContent,
      name: r.querySelector('.name').textContent.slice(0, 22),
      y: Math.round(b.top), h: Math.round(b.height),
      transform: getComputedStyle(r).transform,
      inlineTf: r.style.transform,
    }
  }).filter(r => r.rank > 0)
  // 诊断：row 的 transform（= animator.value * rowH）与 rank 文本的关系
  const tf = rows.map(r => ({
    rank: r.rank,
    name: r.name,
    y: r.y,
    transform: r.transform,
    inlineTf: r.inlineTf,
  })).sort((a, b) => a.y - b.y)
  const byY = rows.slice().sort((a, b) => a.y - b.y)
  const byRank = rows.slice().sort((a, b) => a.rank - b.rank)
  const rankAtY = byY.map(r => r.rank)
  // 关键诊断：y 序 vs rank 序 对照到队名
  const pairs = byY.map(r => `${r.rank}:${r.name.slice(0,12)}@${r.y}`)
  const monotonic = rankAtY.every((r, i) => i === 0 || r > rankAtY[i - 1])
  const gaps = byY.slice(1).map((r, i) => r.y - byY[i].y)
  return {
    monotonic,
    tf: tf.map(x => `#${x.rank} tf=${x.inlineTf} y=${x.y}`),
    pairs,
    rankAtY,
    gaps: [...new Set(gaps)],
    rowH: byY[0]?.h,
    sameAsRankOrder: byY.every((r, i) => r.rank === byRank[i].rank),
  }
})
check('名次随 y 严格递增（无错序）', layout.monotonic, layout.rankAtY.join(',') + ' | ' + JSON.stringify(layout))
check('所有队伍动画已到位', settled.stable, `gaps=${layout.gaps.join('/')} rowH=${layout.rowH}`)
console.log('  行布局:', JSON.stringify(layout.rankAtY), 'gaps', layout.gaps)

// 终极诊断：直接读内核的 S.order（窗口暴露的 getDebug）
const kernel = await player.evaluate(() => {
  const dbg = window.__dbg?.()
  if (dbg) {
    const byRank = [...dbg.order].sort((a, b) => a.rank - b.rank)
    let bad = []
    for (let i = 1; i < byRank.length; i++) {
      const a = byRank[i - 1], b = byRank[i]
      if (a.solved < b.solved || (a.solved === b.solved && a.penalty > b.penalty))
        bad.push(`#${a.rank}(${a.solved}/${a.penalty}) → #${b.rank}(${b.solved}/${b.penalty})`)
    }
    return {
      fromKernel: true,
      violation: dbg.violation,
      anims: dbg.anims,
      seq: byRank.map(r => `${r.rank}|${r.solved}|${r.penalty}|${r.id}`),
      violations: bad,
      sorted: bad.length === 0 && !dbg.violation,
      step: dbg.step, planLength: dbg.planLength,
    }
  }
  // 兜底：从 DOM 反推
  const rows = [...document.querySelectorAll('.row')].map(r => ({
    rank: +r.querySelector('.rank').textContent,
    name: r.querySelector('.name').textContent.slice(0, 20),
    solved: r.querySelector('.solvedCol').textContent,
    time: r.querySelector('.timeCol').textContent,
    y: Math.round(r.getBoundingClientRect().top),
  })).sort((a, b) => a.y - b.y)
  // 校验：按 (solved desc, time asc) 应该名次递增
  const seq = rows.map(r => `${r.rank}|${r.solved}|${r.time}`)
  let bad = []
  for (let i = 1; i < rows.length; i++) {
    const a = rows[i - 1], b = rows[i]
    const as = +a.solved, bs = +b.solved
    const at = +a.time, bt = +b.time
    if (as < bs || (as === bs && at > bt)) bad.push(`${a.rank}(${as}/${at}) → ${b.rank}(${bs}/${bt})`)
  }
  return { fromKernel: false, seq, violations: bad, sorted: bad.length === 0 }
})
if (kernel.anims) {
  console.log('  animator 快照 (targetRank vs value):')
  kernel.anims.forEach(a => console.log(
    `    #${a.targetRank} ${a.id.padEnd(9)} has=${a.has} value=${String(a.value).padStart(8)} xTarget=${a.xTarget}`))
  const bad = kernel.anims.filter(a => a.value !== null && Math.abs(a.value - a.targetRank) > 0.01)
  console.log('  未到位:', bad.length ? bad.map(b => `#${b.targetRank} ${b.id} value=${b.value}`) : '无 ✓')
}
console.log('  名次/解题/罚时序列:')
kernel.seq.forEach(s => console.log('    ' + s))
console.log('  规则违反:', kernel.violations.length ? kernel.violations : '无 ✓')
check('名次严格满足 (解题降序, 罚时升序)', kernel.sorted, kernel.violations.join(' | ') || '✓')

await player.bringToFront()
await player.waitForTimeout(500)
await player.screenshot({ path: '/tmp/rcx-player.png' })

console.log('\n================ 验收 ================')
let bad = 0
for (const c of checks) { if (!c.p) bad++; console.log(`  ${c.p ? '✓' : '✗'} ${c.n.padEnd(30)} ${c.d}`) }
console.log(`\n${checks.length - bad}/${checks.length} 通过`)
console.log('错误:', errs.length ? errs.slice(0, 5) : '(无)')
await browser.close()
process.exit(bad || errs.length ? 1 : 0)
