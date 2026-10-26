// On a local Vite /rc-play page:
// playwright-cli -s=rollcall-timing run-code --filename=docs/设计/2026-10-25-滚榜流程校准与改造/06-焦点时序回归.mjs
async (page) => {
  const origin = new URL(page.url()).origin
  const errors = []
  page.on('pageerror', e => errors.push(e.message))
  const pending = time => ({ status: 'PENDING', attempts: 1, time, fts: false })
  const data = {
    contest: { name: 'Focus before climb', duration: 300 }, problems: ['A', 'B'],
    teams: ['X', 'Y', 'Z'].map(id => ({ id, name: id, label: id, org: '', members: [] })),
    initialOrder: ['X', 'Y', 'Z'],
    results: { X: { A: pending(250), B: null }, Y: { A: pending(260), B: pending(270) },
      Z: { A: pending(280), B: null } },
    pending: [['X', 'A', 250], ['Y', 'A', 260], ['Y', 'B', 270], ['Z', 'A', 280]]
      .map(([team, problem, time]) => ({ team, problem, time, attempts: 1, solved: true })),
  }
  await page.route('**/api/rollcall/slots/1', route => route.fulfill({ json: {
    slot: { slot: 1, contest_name: data.contest.name }, data,
  } }))
  await page.goto(`${origin}/rc-play?slot=1`)
  await page.locator('.row[data-team="Z"]').waitFor()
  const sample = () => page.evaluate(() => ({
    ...window.__resolver.state, revealed: window.__dbg().revealed,
    order: window.__dbg().order.map(t => t.id),
    rows: [...document.querySelectorAll('.row')].map(r => ({
      team: r.dataset.team, focus: r.classList.contains('focus'), transform: r.style.transform,
    })),
  }))
  const check = (ok, message) => { if (!ok) throw new Error(message) }
  const press = key => page.evaluate(key => window.dispatchEvent(
    new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true })), key)
  const settle = async () => {
    for (let i = 0; i < 100; i++) {
      if ((await sample()).phase !== 'moving') return
      await page.waitForTimeout(100)
    }
    throw new Error('animation did not settle')
  }
  await press(' '); await settle()
  const before = await sample()
  check(before.team === 'Z', 'bottom team must be selected first')
  // Dispatch and sample in one browser task: no animation frame can intervene.
  const immediate = await page.evaluate(() => {
    const rows = () => [...document.querySelectorAll('.row')].map(r => ({
      team: r.dataset.team, focus: r.classList.contains('focus'), transform: r.style.transform,
    }))
    const before = rows()
    window.dispatchEvent(new KeyboardEvent('keydown', { key: ' ', bubbles: true, cancelable: true }))
    return { before, after: rows(), ...window.__resolver.state, revealed: window.__dbg().revealed }
  })
  check(immediate.team === 'Y' && immediate.currentRow === 2, 'focus must transfer to original-row occupant')
  check(immediate.phase === 'moving' && immediate.revealed.length === 1, 'reveal identity must stay independent')
  check(immediate.after.filter(r => r.focus).map(r => r.team).join() === 'Y', 'DOM must select only displaced team')
  check(immediate.after.every((r, i) => r.transform === immediate.before[i].transform), 'focus must switch before transforms move')
  await page.waitForTimeout(120)
  const moving = await sample()
  check(moving.phase === 'moving' && moving.team === 'Y', 'focus must stay on displaced team while moving')
  check(moving.rows.some(r => r.transform !== immediate.after.find(b => b.team === r.team).transform), 'rows must animate')
  await page.screenshot({ path: 'output/playwright/rollcall-focus-before-climb.png' })
  await press(' '); await press(' '); await press(' ')
  await settle()
  const after = await sample()
  check(after.team === 'Y' && after.revealed.length === 1, 'rapid clicks must not reveal displaced team early')
  check(after.scrollTarget === before.scrollTarget, 'camera must keep processing-row anchor')
  // Finish with the production automatic clock, including medal cards.
  await page.evaluate(() => {
    const c = new BroadcastChannel('nekovisi.rollcall.v1')
    c.postMessage({ type: 'command', protocol: 1, from: 'focus-timing', msgId: `speed:${Date.now()}`,
      name: 'applySettings', payload: JSON.stringify({ speed: 8 }) })
    c.close()
  })
  await page.waitForFunction(() => window.__resolver.state.speed === 8)
  await press('p')
  await page.waitForFunction(() => window.__resolver.state.complete, null, { timeout: 30000 })
  const final = await sample()
  check(final.complete && final.revealed.length === 4, 'automatic continuation must finish all cells')
  check(final.order.join() === 'Y,X,Z', 'final ranking must remain correct')
  check(errors.length === 0, `page errors: ${errors.join('; ')}`)
  console.log(JSON.stringify({ immediate, moving, after, final }))
}
