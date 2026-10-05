// 实测 Resolver 的单步体验：按 N 次键，统计多少次画面真的变了
// 目的：为键盘设计提供数据支撑（"51 pauses / 2 pending" 到底浪费在哪）
import { execSync, spawn } from 'node:child_process'
import { readFileSync } from 'node:fs'
import { createHash } from 'node:crypto'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

// 项目根（本文件在 docs/设计/<目录>/scripts/ 下，上溯 4 层）
const PROJECT = resolve(dirname(fileURLToPath(import.meta.url)), '../../../..')

const DISPLAY = ':100'
const FEED = process.argv[2]
const MAX_KEYS = parseInt(process.argv[3] || '60', 10)
const RESOLVER_DIR = resolve(PROJECT, 'project/data/tools/resolver')

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

function shotHash() {
  const out = `/tmp/rc-key-${Date.now()}.png`
  execSync(`DISPLAY=${DISPLAY} import -window root ${out}`, { stdio: 'ignore' })
  const buf = readFileSync(out)
  execSync(`rm -f ${out}`)
  return createHash('md5').update(buf).digest('hex')
}

// 实测 xdotool key 不被 SWT 窗口接收，click 才有效
function clickStep() {
  execSync(`DISPLAY=${DISPLAY} xdotool mousemove 960 540 click 1`, { stdio: 'ignore' })
}

;(async () => {
  const proc = spawn('java', [
    '-Xmx2048m', '-Dfile.encoding=UTF-8',
    '-cp', 'lib/*', 'org.icpc.tools.resolver.Resolver', FEED,
  ], {
    cwd: RESOLVER_DIR,
    env: { ...process.env, DISPLAY, ICPC_TOOLS_IP: '10.0.0.12', ICPC_FONT: 'Noto Sans CJK SC' },
    stdio: 'ignore',
  })

  await sleep(28000) // 等 Resolver 起窗口

  let prev = shotHash()
  const stats = { keys: 0, changed: 0, unchanged: 0, seq: [] }
  for (let i = 1; i <= MAX_KEYS; i++) {
    clickStep()
    await sleep(1400)
    const h = shotHash()
    stats.keys++
    const changed = h !== prev
    if (changed) stats.changed++
    else stats.unchanged++
    stats.seq.push({ i, changed })
    prev = h
  }

  console.log(`\n=== 单步体验实测（feed: ${FEED.split('/').slice(-2).join('/')}）===`)
  console.log(`按键 ${stats.keys} 次：画面变化 ${stats.changed} 次，未变化 ${stats.unchanged} 次`)
  console.log(`有效率 ${((stats.changed / stats.keys) * 100).toFixed(0)}%`)

  // 找出连续无变化的区段
  const runs = []
  let cur = null
  for (const h of stats.seq) {
    if (h.changed) { if (cur) runs.push(cur); cur = { from: h.i, to: h.i } }
    else if (cur) cur.to = h.i
  }
  if (cur) runs.push(cur)

  const dead = runs.filter((r) => r.to - r.from > 0)
  console.log(`\n连续无变化区段: ${dead.length} 段`)
  dead.slice(0, 10).forEach((r) => {
    console.log(`  第 ${r.from}–${r.to} 次按键中，有 ${r.to - r.from + 1} 次按了没反应`)
  })

  const wasted = stats.seq.filter((h) => !h.changed).length
  console.log(`\n无效按键总计: ${wasted}/${stats.keys} (${((wasted / stats.keys) * 100).toFixed(0)}%)`)

  proc.kill('SIGTERM')
  await sleep(1500)
  process.exit(0)
})().catch((e) => { console.error('失败:', e.message); process.exit(1) })
