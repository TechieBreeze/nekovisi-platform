// Run against a local Vite /rc-play page:
// playwright-cli -s=rollcall run-code --filename=docs/设计/2026-10-25-滚榜流程校准与改造/04-浏览器回归.mjs
// Only the slot HTTP response is a fixture. Vue, kernel, DOM and animation scheduler are production code.
async (page) => {
  const origin = new URL(page.url()).origin
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  const fixtures = await page.evaluate(async () => {
    const { largeRollcallContest } = await import('/src/__tests__/rollcallFixtures.ts')
    return [largeRollcallContest(40), largeRollcallContest(120)]
  })
  await page.clock.install()
  const reports = []
  for (const data of fixtures) {
    await page.unroute('**/api/rollcall/slots/1')
    await page.route('**/api/rollcall/slots/1', route => route.fulfill({ json: {
      slot: { slot: 1, contest_name: data.contest.name }, data,
    } }))
    await page.goto(`${origin}/rc-play?slot=1`)
    await page.waitForFunction(() => !!window.__resolver && !!window.__dbg)
    await page.evaluate(() => {
      const channel = new BroadcastChannel('nekovisi.rollcall.v1')
      channel.postMessage({ type: 'command', protocol: 1, from: 'browser-regression',
        msgId: `settings:${Date.now()}`, name: 'applySettings', payload: JSON.stringify({ speed: 8 }) })
      channel.close()
      window.__checks = { samples: 0, awards: [], errors: [] }
      let last = ''
      setInterval(() => {
        if (!window.__resolver || !window.__dbg) return
        const d = window.__dbg(), s = window.__resolver.state, checks = window.__checks
        const signature = `${s.step}:${s.phase}`
        if (signature === last) return
        last = signature; checks.samples++
        const settled = window.__resolver.anims().every(a => a.gap < 0.004) && s.scrollGap < 0.004
        if (s.phase === 'award') {
          const row = document.querySelector(`.row[data-team="${s.team}"]`)
          if (row.querySelector('.pending')) checks.errors.push(`award-before-revealed:${s.team}`)
          if (!settled) checks.errors.push(`award-before-settled:${s.team}`)
          if (d.order.findIndex(t => t.id === s.team) !== s.currentRow) checks.errors.push(`award-wrong-row:${s.team}`)
          checks.awards.push({ team: s.team, text: document.querySelector('#awCite').textContent })
        }
        if (s.phase === 'ready' && s.team && settled) {
          const row = document.querySelector(`.row[data-team="${s.team}"]`)
          const board = document.querySelector('#rows').getBoundingClientRect()
          const rect = row.getBoundingClientRect()
          if (rect.top < board.top - 2 || rect.bottom > board.bottom + 2) checks.errors.push(`focus-outside:${s.team}`)
          const visual = [...document.querySelectorAll('.row')].map(r => ({
            top: r.getBoundingClientRect().top, rank: Number(r.querySelector('.rank').textContent),
          })).sort((a, b) => a.top - b.top)
          if (visual.some((r, i) => i && r.rank <= visual[i - 1].rank)) checks.errors.push('inverted-rows')
        }
      }, 16)
    })
    await page.waitForFunction(() => window.__resolver.state.speed === 8)
    await page.keyboard.press('p')
    let complete = false
    for (let i = 0; i < 600; i++) {
      await page.clock.runFor(1000)
      complete = await page.evaluate(() => window.__resolver.state.complete)
      if (complete) break
    }
    const report = await page.evaluate(() => {
      const d = window.__dbg()
      return { ...window.__checks, complete: d.complete, finalized: d.finalized.length,
        revealed: d.revealed.length, pending: document.querySelectorAll('.cube.pending').length,
        order: d.order.map(t => t.id), announced: d.announced }
    })
    const expected = data.teams.map((t, frozen) => {
      const ac = data.pending.filter(s => s.team === t.id && s.solved)
      return { id: t.id, n: ac.length, pen: ac.reduce((sum, s) => sum + s.time, 0),
        last: ac.length ? Math.max(...ac.map(s => s.time)) : -1, frozen }
    }).sort((a, b) => b.n - a.n || a.pen - b.pen || a.last - b.last || a.frozen - b.frozen).map(t => t.id)
    if (!complete || report.finalized !== data.teams.length || report.revealed !== data.pending.length
        || report.pending || report.errors.length || JSON.stringify(report.order) !== JSON.stringify(expected)) {
      throw new Error(JSON.stringify({ teams: data.teams.length, ...report }))
    }
    await page.screenshot({ path: `output/playwright/rollcall-${data.teams.length}-complete.png` })
    reports.push({ teams: data.teams.length, ...report })
  }
  if (errors.length) throw new Error(JSON.stringify(errors))
  return { pageErrors: errors, reports: reports.map(({ order, awards, ...summary }) => summary) }
}
