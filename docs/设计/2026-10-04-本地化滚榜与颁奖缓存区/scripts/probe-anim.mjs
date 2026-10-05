import { chromium } from 'playwright-core'

const BASE = 'http://127.0.0.1:5199'
const browser = await chromium.launch({
  executablePath: '/usr/bin/google-chrome', headless: true, args: ['--no-sandbox'],
})
const ctx = await browser.newContext({ viewport: { width: 1920, height: 1080 } })
const player = await ctx.newPage()
player.on('pageerror', e => console.log('PAGEERROR:', e.message))
await player.goto(`${BASE}/rc-play`, { waitUntil: 'networkidle' })
await player.waitForTimeout(2500)

const probe = () => player.evaluate(() => {
  const dbg = window.__dbg()
  const notAt = dbg.anims.filter(a => a.value !== null && Math.abs(a.value - a.targetRank) > 0.01)
  return {
    step: dbg.step,
    planLength: dbg.planLength,
    notAt: notAt.length,
    detail: notAt.slice(0, 4).map(a => `#${a.targetRank}${a.id} v=${a.value}`),
  }
})

// 一步一步走，每步等 2.5 秒（足够动画完成）
console.log('step | 未到位 | 详情')
for (let i = 0; i < 12; i++) {
  await player.keyboard.press(' ')   // 播放台自己有键盘监听
  await player.waitForTimeout(2500)
  const p = await probe()
  console.log(`${String(p.step).padStart(4)} | ${String(p.notAt).padStart(6)} | ${p.detail.join(' ')}`)
}

await browser.close()
