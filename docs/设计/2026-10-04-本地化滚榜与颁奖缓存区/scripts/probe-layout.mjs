import { chromium } from 'playwright-core'

// 需先起 dev server：cd project/frontend-vue && npx vite --port 5199
const URL = process.env.RC_PROBE_URL || 'http://127.0.0.1:5199/__probe/resolver'
const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'] })
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } })
await page.goto(URL, { waitUntil: 'networkidle' })
await page.waitForTimeout(2000)

const m = await page.evaluate(() => {
  const root = document.querySelector('.resolver-root')
  const cs = getComputedStyle(root)
  const out = {
    vars: {},
    rows: [],
  }
  for (const v of ['--rb-rowH','--rb-rowFont','--rb-cubeW','--rb-cubeH','--rb-rankCol','--rb-colW','--rb-hdr','--rb-stripe','--rb-rowBg','--rb-indent','--rb-nameH','--rb-cubeTop'])
    out.vars[v] = cs.getPropertyValue(v).trim()

  for (const r of root.querySelectorAll('.row')) {
    const rb = r.getBoundingClientRect()
    const before = getComputedStyle(r, '::before')
    out.rows.push({
      name: r.querySelector('.name')?.textContent,
      rect: { x: Math.round(rb.x), w: Math.round(rb.width), y: Math.round(rb.y), h: Math.round(rb.height) },
      beforeBg: before.backgroundColor,
      zIndex: r.style.zIndex,
      transform: r.style.transform,
      nameColor: getComputedStyle(r.querySelector('.name')).color,
      nameFont: getComputedStyle(r.querySelector('.name')).fontSize,
      nameRect: (() => { const b = r.querySelector('.name').getBoundingClientRect(); return {x:Math.round(b.x),y:Math.round(b.y),w:Math.round(b.width),h:Math.round(b.height)} })(),
      cellsRect: (() => { const b = r.querySelector('.cells').getBoundingClientRect(); return {x:Math.round(b.x),y:Math.round(b.y),w:Math.round(b.width),h:Math.round(b.height)} })(),
      cube0: (() => { const b = r.querySelector('.cube')?.getBoundingClientRect(); return b ? {x:Math.round(b.x),y:Math.round(b.y),w:Math.round(b.width),h:Math.round(b.height)} : null })(),
    })
  }
  // 是否有溢出到榜单外的元素（模型说的"孤立数字"）
  const stray = []
  for (const el of root.querySelectorAll('#stats, #statsCube > div')) {
    const b = el.getBoundingClientRect()
    stray.push({ id: el.id || 'statsCubeDiv', text: el.textContent.trim(), y: Math.round(b.y), x: Math.round(b.x) })
  }
  out.stray = stray
  out.statsRootTransform = root.querySelector('#stats')?.style.transform
  return out
})
console.log(JSON.stringify(m, null, 1))
await browser.close()
