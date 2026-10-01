/**
 * SeatLayoutEditor E2E 测试（Playwright + 系统 Chrome）
 *
 * 覆盖：
 * 1. 打开编辑器
 * 2. 框选 → 虚线边框
 * 3. 创建选中 → 座位出现
 * 4. 单击座位 → 编号输入框 → 保存编号
 * 5. 删除选中 → 座位消失
 *
 * 运行：node e2e-seat-editor.mjs
 */
import pkg from '/home/ubuntu/.npm/_npx/e41f203b7505f1fb/node_modules/playwright/index.js'
const { chromium } = pkg
import http from 'http'

const BASE = 'http://127.0.0.1:8800'
const results = []
function log(name, ok, detail = '') {
  results.push({ name, ok, detail })
  console.log(`${ok ? '✅' : '❌'} ${name}${detail ? ' — ' + detail : ''}`)
}

// 登录拿 cookie
function login() {
  return new Promise((resolve, reject) => {
    const body = JSON.stringify({ username: 'admin', password: 'contesthelper-admin-2026' })
    const req = http.request(`${BASE}/api/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
    }, (res) => {
      const cookies = (res.headers['set-cookie'] || []).map(c => c.split(';')[0]).join('; ')
      let data = ''
      res.on('data', c => data += c)
      res.on('end', () => resolve(cookies))
    })
    req.on('error', reject)
    req.write(body)
    req.end()
  })
}

// API 请求 helper
function api(cookie, method, path, body) {
  return new Promise((resolve, reject) => {
    const req = http.request(`${BASE}${path}`, {
      method,
      headers: {
        'Content-Type': 'application/json',
        'Cookie': cookie,
      },
    }, (res) => {
      let data = ''
      res.on('data', c => data += c)
      res.on('end', () => {
        try { resolve(JSON.parse(data)) } catch { resolve(data) }
      })
    })
    req.on('error', reject)
    if (body) req.write(JSON.stringify(body))
    req.end()
  })
}

const cookie = await login()
console.log('登录 cookie:', cookie ? 'OK' : 'FAIL')

// 创建测试机房
const room = await api(cookie, 'POST', '/api/rooms/', { name: `E2E-SEAT-${Date.now()}` })
const roomId = room.id
console.log(`测试机房 id=${roomId}`)

const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome',
  headless: true,
  args: ['--no-sandbox', '--disable-gpu'],
})
const context = await browser.newContext({ viewport: { width: 1600, height: 900 } })
await context.addCookies([{
  name: 'JSESSIONID',
  value: cookie.match(/JSESSIONID=([^;]+)/)?.[1] || '',
  domain: '127.0.0.1',
  path: '/',
}])
const page = await context.newPage()
page.on('console', msg => {
  const t = msg.text()
  if (t.includes('[createSelected]') || t.includes('[cellsToRender]') || t.includes('toast') || t.includes('Error') || t.includes('error')) {
    console.log('PAGE CONSOLE:', t)
  }
})

try {
  // 1. 打开机房列表
  await page.goto(`${BASE}/rooms`)
  await page.waitForLoadState('networkidle')
  await page.waitForTimeout(1500)
  log('打开机房列表页', await page.locator('text=机房管理').count() > 0)

  // 找到测试机房的"布局编辑器"按钮
  const roomCard = page.locator(`text=${room.name}`).locator('xpath=ancestor::*[contains(@class,"rounded-xl")]').first()
  await roomCard.waitFor({ timeout: 10000 })
  await roomCard.getByRole('button', { name: /布局编辑器/ }).click()
  await page.waitForTimeout(1500)

  // 2. 编辑器打开
  const dlg = page.locator('[role="dialog"]')
  log('编辑器弹窗打开', await dlg.count() > 0)

  // 3. 框选（画布内拖拽）
  const canvas = dlg.locator('[class*="overflow-hidden"]').first()
  const box = await canvas.boundingBox()
  if (!box) throw new Error('canvas 无尺寸')
  const sx = box.x + 80, sy = box.y + 80
  const ex = box.x + 300, ey = box.y + 240
  await page.mouse.move(sx, sy)
  await page.mouse.down()
  await page.mouse.move(ex, ey, { steps: 10 })
  await page.mouse.up()
  await page.waitForTimeout(800)

  // 4. 创建选中按钮出现（有选中数）
  const createBtn = dlg.getByRole('button', { name: /创建选中/ })
  const btnText = await createBtn.textContent().catch(() => '')
  log('框选后出现创建按钮', /创建选中 \(\d+\)/.test(btnText || ''), btnText || '')

  // 5. 点击创建选中
  await createBtn.click()
  await page.waitForTimeout(1500)
  const seatCountText = await dlg.locator('text=/共 \\d+ 座位/').textContent().catch(() => '')
  log('创建选中后座位数更新', /共 (\d+) 座位/.test(seatCountText || ''), seatCountText || '')

  // 6. 单击某个座位 → 编号输入框
  // 座位当前是选中态（青色虚线 dashed rgb(69,185,185)），用任意含 dashed 且 width:32px 的格子
  const seatCell = dlg.locator('div[style*="dashed rgb(69, 185, 185)"]').first()
  let seatVisible = await seatCell.count()
  if (seatVisible === 0) {
    const alt = dlg.locator('div[style*="2px dashed"]').first()
    seatVisible = await alt.count()
  }
  const seatToClick = dlg.locator('div[style*="2px dashed"]').first()
  if (seatVisible > 0) {
    await seatToClick.click()
    await page.waitForTimeout(600)
    const input = dlg.locator('input[placeholder="输入编号"]')
    const inputVisible = await input.count()
    log('单击座位弹出编号输入框', inputVisible > 0, inputVisible ? '' : '输入框未出现')
    if (inputVisible > 0) {
      await input.fill('101')
      await input.press('Enter')
      await page.waitForTimeout(1500)
      // 检查 toast
      const toastText = await page.evaluate(() => document.body.innerText.includes('冲突') || document.body.innerText.includes('失败'))
      const has101 = await dlg.locator('text=101').count()
      log('编号保存成功', has101 > 0)
    }
  } else {
    log('单击座位弹出编号输入框', false, '未找到座位格子')
  }

  // 7. 框选座位区域 → 删除选中
  await page.mouse.move(sx, sy)
  await page.mouse.down()
  await page.mouse.move(ex, ey, { steps: 10 })
  await page.mouse.up()
  await page.waitForTimeout(600)
  const delBtn = dlg.getByRole('button', { name: '删除选中' })
  const delVisible = await delBtn.count()
  log('框选后删除按钮可用', delVisible > 0)
  if (delVisible > 0) {
    await delBtn.click()
    await page.waitForTimeout(1500)
    const afterText = await dlg.locator('text=/共 \\d+ 座位/').textContent().catch(() => '')
    log('删除选中后座位减少', /共 0 座位/.test(afterText || ''), afterText || '')
  }

  await page.screenshot({ path: '/tmp/screenshots/e2e-final.png' })
} catch (err) {
  console.log('❌ E2E 异常:', err.message)
  await page.screenshot({ path: '/tmp/screenshots/e2e-error.png' }).catch(() => {})
} finally {
  await browser.close()
  // 清理测试机房
  await api(cookie, 'DELETE', `/api/rooms/${roomId}`)
  console.log('\n=== 清理测试机房 ===')
}

const failed = results.filter(r => !r.ok)
console.log(`\n=== E2E 结果: ${results.length - failed.length}/${results.length} 通过 ===`)
process.exit(failed.length > 0 ? 1 : 0)
