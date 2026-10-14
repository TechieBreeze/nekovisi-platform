import { JSDOM } from 'jsdom'
import fs from 'fs'
import { createRequire } from 'node:module'
const require = createRequire(import.meta.url)
const dom = new JSDOM('<!DOCTYPE html><html><body><div id="root"></div></body></html>', { pretendToBeVisual: true, url: 'http://localhost/' })
global.window = dom.window; global.document = dom.window.document
Object.defineProperty(global, 'navigator', { value: dom.window.navigator, configurable: true, writable: true })
global.HTMLElement = dom.window.HTMLElement; global.CSS = dom.window.CSS
global.getComputedStyle = dom.window.getComputedStyle
global.innerWidth = 1920; global.innerHeight = 1080; global.devicePixelRatio = 1
global.requestAnimationFrame = cb => setTimeout(() => cb(Date.now()), 16)
global.cancelAnimationFrame = id => clearTimeout(id)
global.addEventListener = dom.window.addEventListener.bind(dom.window)
global.removeEventListener = dom.window.removeEventListener.bind(dom.window)
Object.defineProperty(dom.window, 'innerWidth', { value: 1920, configurable: true })
Object.defineProperty(dom.window, 'innerHeight', { value: 1080, configurable: true })
const { mountResolverKernel } = require('./resolverKernel.cjs')
const D = JSON.parse(fs.readFileSync('slot1.json', 'utf8'))
const nm = id => (D.teams.find(t => t.id === id) || {}).name || id
const root = document.getElementById('root')
root.innerHTML = fs.readFileSync('resolverBody.html', 'utf8')
const K = mountResolverKernel(root, D, { showHud: false, giveAwards: true })
const P = K.getPlan()
globalThis.__CAM_PUSH = () => {}
K.begin()
const tick = () => new Promise(r => setTimeout(r, 0))
for (let i = 0; i < P.length * 3; i++) {
  const st = window.__resolver.state
  if (st.step >= st.total) break
  globalThis.__CAM_PUSH = () => {}
  K.advance()
  const a = window.__resolver.state
  if (a.step >= 270 && a.step <= 275) {
    console.log('step' + a.step + ' target=' + a.target + ' appliedRow=' + a.appliedRow)
    globalThis.__CAM_LOG.forEach(x =>
      console.log('    ' + x.where + ' team=' + (nm(x.team) || x.team) + ' camRow=' + x.camRow +
        ' S.scrollTarget=' + x.target + ' anim.xTarget=' + (x.anim ?? ('from=' + x.from))))
  }
  await tick()
}
K.destroy(); process.exit(0)
