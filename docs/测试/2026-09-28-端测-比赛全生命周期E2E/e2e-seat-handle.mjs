/**
 * 编号把手 E2E：四方向 + 不规则形状
 * 前提：房间有编号 1-9 的 3x3 实心块
 */
import pkg from '/home/ubuntu/.npm/_npx/e41f203b7505f1fb/node_modules/playwright/index.js'
const { chromium } = pkg
import http from 'http'

const BASE = 'http://127.0.0.1:8800'
const results = []
function log(name, ok, detail = '') {
  results.push({ name, ok })
  console.log(`${ok ? '✅' : '❌'} ${name}${detail ? ' — ' + detail : ''}`)
}
function login() {
  return new Promise((resolve, reject) => {
    const req = http.request(`${BASE}/api/auth/login`, { method: 'POST', headers: { 'Content-Type': 'application/json' } },
      (res) => {
        const cookies = (res.headers['set-cookie'] || []).map(c => c.split(';')[0]).join('; ')
        let d = ''; res.on('data', c => d += c); res.on('end', () => resolve(cookies))
      })
    req.on('error', reject)
    req.write(JSON.stringify({ username: 'admin', password: 'contesthelper-admin-2026' }))
    req.end()
  })
}
function api(cookie, method, path, body) {
  return new Promise((resolve, reject) => {
    const req = http.request(`${BASE}${path}`, { method, headers: { 'Content-Type': 'application/json', 'Cookie': cookie } },
      (res) => { let d = ''; res.on('data', c => d += c); res.on('end', () => { try { resolve(JSON.parse(d)) } catch { resolve(d) } }) })
    req.on('error', reject)
    if (body) req.write(JSON.stringify(body))
    req.end()
  })
}

const cookie = await login()
const room = await api(cookie, 'POST', '/api/rooms/', { name: `E2E-H3-${Date.now()}` })
const roomId = room.id
// 规则块 (5,5)-(7,7) 编号 1-9（row-major）
const block = []
for (let y = 5; y <= 7; y++) for (let x = 5; x <= 7; x++) block.push({ x, y, seat_no: (y - 5) * 3 + (x - 5) + 1 })
await api(cookie, 'POST', `/api/rooms/${roomId}/seats/batch-upsert`, { items: block })
console.log(`房间 ${roomId} 3x3 编号 1-9`)

const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'] })
const context = await browser.newContext({ viewport: { width: 1600, height: 900 } })
await context.addCookies([{ name: 'JSESSIONID', value: cookie.match(/JSESSIONID=([^;]+)/)?.[1] || '', domain: '127.0.0.1', path: '/' }])
const page = await context.newPage()


async function getSeat1() {
  return page.evaluate(() => {
    const dlg = [...document.querySelectorAll('[role="dialog"]')].find(d => !(d.getAttribute('style') || '').includes('display: none'))
    if (!dlg) return null
    const divs = [...dlg.querySelectorAll('div')]
    const cell = divs.find(el => {
      const s = el.getAttribute('style') || ''
      return s.includes('rgb(69, 185, 185)') && s.includes('32px')
    })
    if (!cell) return null
    const r = cell.getBoundingClientRect()
    return { x: r.left, y: r.top }
  })
}
async function getHandle() {
  return page.evaluate(() => {
    const dlg = [...document.querySelectorAll('[role="dialog"]')].find(d => !(d.getAttribute('style') || '').includes('display: none'))
    if (!dlg) return null
    const divs = [...dlg.querySelectorAll('div')]
    const h = divs.find(el => {
      const s = el.getAttribute('style') || ''
      return s.includes('width: 10px') && s.includes('height: 10px')
    })
    if (!h) return null
    const r = h.getBoundingClientRect()
    return { x: r.left + r.width / 2, y: r.top + r.height / 2 }
  })
}
async function boxSelect3x3(s) {
  await page.mouse.move(s.x, s.y); await page.mouse.down()
  await page.mouse.move(s.x + 2.5 * 32, s.y + 2.5 * 32, { steps: 8 }); await page.mouse.up()
  await page.waitForTimeout(700)
}
async function dragHandle(hp, dx, dy) {
  await page.mouse.move(hp.x, hp.y); await page.mouse.down()
  await page.mouse.move(hp.x + dx, hp.y + dy, { steps: 8 }); await page.mouse.up()
  await page.waitForTimeout(1500)
}
async function getMaxNo() {
  const rooms = await api(cookie, 'GET', '/api/rooms/')
  const r = rooms.find(x => x.id === roomId)
  const nos = r.seats.filter(s => s.seat_no != null).map(s => s.seat_no)
  return { max: nos.length ? Math.max(...nos) : 0, min: nos.length ? Math.min(...nos) : 0, count: r.seats.length }
}
/** 清空房间座位并写入指定源块，重开编辑器 */
async function resetBlock(items) {
  const rooms = await api(cookie, 'GET', '/api/rooms/')
  const rr = rooms.find(x => x.id === roomId)
  for (const st of rr.seats) await api(cookie, 'DELETE', `/api/seats/${st.id}`)
  await api(cookie, 'POST', `/api/rooms/${roomId}/seats/batch-upsert`, { items })
  await page.reload(); await page.waitForTimeout(1500)
  const c = page.locator(`text=${room.name}`).locator('xpath=ancestor::*[contains(@class,"rounded-xl")]').first()
  await c.waitFor({ timeout: 10000 })
  await c.getByRole('button', { name: /布局编辑器/ }).click(); await page.waitForTimeout(1200)
}
/** 框选 w 列 × h 行（从 getSeat1 起点） */
async function boxSelectWH(s, w, h) {
  await page.mouse.move(s.x, s.y); await page.mouse.down()
  await page.mouse.move(s.x + (w - 0.5) * 32, s.y + (h - 0.5) * 32, { steps: 6 }); await page.mouse.up()
  await page.waitForTimeout(700)
}

try {
  await page.goto(`${BASE}/rooms`); await page.waitForTimeout(2000)
  const card = page.locator(`text=${room.name}`).locator('xpath=ancestor::*[contains(@class,"rounded-xl")]').first()
  await card.waitFor({ timeout: 10000 })
  await card.getByRole('button', { name: /布局编辑器/ }).click()
  await page.waitForTimeout(1500)
  const dlg = page.locator('[role="dialog"]')

  // ── 场景1：向右 ──
  let s = await getSeat1(); await boxSelect3x3(s)
  let hp = await getHandle()
  log('场景1 向右：把手出现', hp != null)
  if (hp) { await dragHandle(hp, 3 * 32, 0); let r = await getMaxNo(); log('向右填充 (新增3列, 续号>9)', r.count > 9 && r.min > 0 && r.max > 9, `座位=${r.count} min=${r.min} max=${r.max}`) }

  // ── 场景2：向下（先清掉右侧扩展列）──
  let rooms = await api(cookie, 'GET', '/api/rooms/')
  let rr = rooms.find(x => x.id === roomId)
  for (const st of rr.seats.filter(x => x.x > 7)) await api(cookie, 'DELETE', `/api/seats/${st.id}`)
  await page.reload(); await page.waitForTimeout(1500)
  await card.getByRole('button', { name: /布局编辑器/ }).click(); await page.waitForTimeout(1200)
  s = await getSeat1(); await boxSelect3x3(s)
  hp = await getHandle()
  log('场景2 向下：把手出现', hp != null)
  if (hp) { await dragHandle(hp, 0, 3 * 32); let r = await getMaxNo(); log('向下填充 (新增3行, 续号>9)', r.count > 9 && r.min > 0 && r.max > 9, `座位=${r.count} min=${r.min} max=${r.max}`) }

  // ── 场景3：向左（单行源 7,8,9 → 左续 6,5,4；验证无负号、不撞号）──
  await resetBlock([{ x: 5, y: 7, seat_no: 7 }, { x: 6, y: 7, seat_no: 8 }, { x: 7, y: 7, seat_no: 9 }])
  s = await getSeat1(); await boxSelectWH(s, 3, 1)
  hp = await getHandle()
  log('场景3 向左：把手出现', hp != null)
  if (hp) { await dragHandle(hp, -6 * 32, 0); let r = await getMaxNo(); log('向左填充 (新增3格, 续 6,5,4)', r.count > 3 && r.min > 0 && r.max === 9, `座位=${r.count} min=${r.min} max=${r.max}`) }

  // ── 场景4：向上（单列源 7,8,9 → 上续 6,5,4）──
  await resetBlock([{ x: 5, y: 5, seat_no: 7 }, { x: 5, y: 6, seat_no: 8 }, { x: 5, y: 7, seat_no: 9 }])
  s = await getSeat1(); await boxSelectWH(s, 1, 3)
  hp = await getHandle()
  log('场景4 向上：把手出现', hp != null)
  if (hp) { await dragHandle(hp, 0, -6 * 32); let r = await getMaxNo(); log('向上填充 (新增3格, 续 6,5,4)', r.count > 3 && r.min > 0 && r.max === 9, `座位=${r.count} min=${r.min} max=${r.max}`) }

  // ── 场景5：不规则形状（L 形选中）──
  // 创建 L 形座位块：列(10,10)-(12,12) + 额外 (10,13)-(11,13)，编号 101+
  const lSeats = [
    { x: 10, y: 10, seat_no: 101 }, { x: 11, y: 10, seat_no: 102 }, { x: 12, y: 10, seat_no: 103 },
    { x: 10, y: 11, seat_no: 104 }, { x: 11, y: 11, seat_no: 105 }, { x: 12, y: 11, seat_no: 106 },
    { x: 10, y: 12, seat_no: 107 }, { x: 11, y: 12, seat_no: 108 }, { x: 12, y: 12, seat_no: 109 },
    { x: 10, y: 13, seat_no: 110 }, { x: 11, y: 13, seat_no: 111 },
  ]
  await api(cookie, 'POST', `/api/rooms/${roomId}/seats/batch-upsert`, { items: lSeats })
  await page.reload(); await page.waitForTimeout(1500)
  await card.getByRole('button', { name: /布局编辑器/ }).click(); await page.waitForTimeout(1200)
  // 找编号 101 座位位置（L 形左上）
  const l1 = await page.evaluate(() => {
    const dlg = [...document.querySelectorAll('[role="dialog"]')].find(d => !(d.getAttribute('style') || '').includes('display: none'))
    if (!dlg) return null
    const divs = [...dlg.querySelectorAll('div')]
    const cell = divs.find(el => {
      const s = el.getAttribute('style') || ''
      return s.includes('rgb(69, 185, 185)') && s.includes('32px') && el.textContent.trim() === '101'
    })
    if (!cell) return null
    const r = cell.getBoundingClientRect()
    return { x: r.left, y: r.top }
  })
  log('场景5 不规则 L 形：座位可见', l1 != null)
  if (l1) {
    // 框选 L 形完整 bbox (10,10)-(12,13) = 4x3，但右下角 (12,13) 是空格 → 非完整矩形
    await page.mouse.move(l1.x, l1.y); await page.mouse.down()
    await page.mouse.move(l1.x + 2.5 * 32, l1.y + 3.5 * 32, { steps: 8 }); await page.mouse.up()
    await page.waitForTimeout(700)
    hp = await getHandle()
    log('场景5 L形（非完整矩形）：无把手（期望）', hp == null)
    // L 形中全座位的子矩形 (10,10)-(12,12) 3x3 应该有把手
    await page.mouse.move(l1.x, l1.y); await page.mouse.down()
    await page.mouse.move(l1.x + 2.5 * 32, l1.y + 2.5 * 32, { steps: 8 }); await page.mouse.up()
    await page.waitForTimeout(700)
    hp = await getHandle()
    log('场景5 L形子矩形3x3：有把手', hp != null)
    if (hp) {
      // 向下拖（L 形下方 (12,13) 是空格，但填充逻辑会跳过已存在）
      await dragHandle(hp, 0, 2 * 32)
      let r = await getMaxNo()
      log('场景5 向下填充', r.count > 11, `座位=${r.count}`)
    }
  }

  // ── 场景6：单击单个编号座位 → 1x1 选中 → 拖把手填充（用户实际路径）──
  await resetBlock([{ x: 5, y: 5, seat_no: 7 }, { x: 6, y: 5, seat_no: 8 }, { x: 7, y: 5, seat_no: 9 }])
  const seatPos = await page.evaluate(() => {
    const dlg = [...document.querySelectorAll('[role="dialog"]')].find(d => !(d.getAttribute('style') || '').includes('display: none'))
    if (!dlg) return null
    const cell = [...dlg.querySelectorAll('div')].find(el => {
      const st = el.getAttribute('style') || ''
      return st.includes('rgb(69, 185, 185)') && st.includes('32px') && el.textContent.trim() === '9'
    })
    if (!cell) return null
    const r = cell.getBoundingClientRect(); return { x: r.left, y: r.top }
  })
  log('场景6 座位9可见', seatPos != null)
  if (seatPos) {
    await page.mouse.click(seatPos.x + 16, seatPos.y + 16)
    await page.waitForTimeout(700)
    hp = await getHandle()
    log('场景6 单击编号座位出现把手', hp != null)
    if (hp) {
      await dragHandle(hp, 3 * 32, 0)
      let r = await getMaxNo()
      log('场景6 单击后拖把手填充 (续 10,11,12)', r.count === 6 && r.min > 0 && r.max === 12, `座位=${r.count} min=${r.min} max=${r.max}`)
    }
    // 无编号座位不应显示把手
    await resetBlock([{ x: 5, y: 5, seat_no: null }])
    const emptyCell = dlg.locator('div[style*="rgba(148"]').first()
    if ((await emptyCell.count()) > 0) {
      const eb = await emptyCell.boundingBox()
      if (eb) {
        await page.mouse.click(eb.x + eb.width / 2, eb.y + eb.height / 2)
        await page.waitForTimeout(700)
        hp = await getHandle()
        log('场景6 无编号座位不显示把手', hp == null)
      } else {
        log('场景6 无编号座位不显示把手', false, '无尺寸')
      }
    } else {
      log('场景6 无编号座位不显示把手', false, '未找到无编号座位')
    }
  }

  await page.screenshot({ path: '/tmp/screenshots/handle-all.png' })
} catch (err) {
  console.log('❌ 异常:', err.message)
  await page.screenshot({ path: '/tmp/screenshots/handle-all-err.png' }).catch(() => {})
} finally {
  await browser.close()
  await api(cookie, 'DELETE', `/api/rooms/${roomId}`)
}
const failed = results.filter(r => !r.ok)
console.log(`\n结果: ${results.length - failed.length}/${results.length} 通过`)
process.exit(failed.length ? 1 : 0)
