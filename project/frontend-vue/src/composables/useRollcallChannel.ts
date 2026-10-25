/**
 * 滚榜跨标签页同步通道。
 *
 * 场景：设置页（AppShell 内）配好比赛和数据源 → 点「开始滚榜」**新开标签页**
 * 播放。设置页的改动（切比赛、换缓存槽、开关图例、下一���）要**立刻**反映到
 * 已打开的播放台。
 *
 * 选 BroadcastChannel：同源多标签页原生支持，零服务端、零轮询、零延迟；
 * 结构化克隆，不用自己序列化。用户已定平台不用 SSE/WebSocket —— 这个不违背，
 * 它是浏览器 API 不是网络协议。
 *
 * 方向：
 *   设置页 → 播放台   command  { seq, name, payload }
 *   播放台 → 设置页   state    { step, total, view, auto, speed }
 *
 * ⚠️ 关于 seq 去重的一个坑（实测踩过）：
 *   最初用「seq 单调递增 + 播放台丢弃 <= consumed 的消息」做幂等。问题是
 *   seq 由**发送方**各自维护，两个发送方（甚至测试脚本和设置页）的 seq 空间
 *   互不相关 —— 一旦某个发送方发了大 seq，后续所有小 seq 都被误判为重复而
 *   丢弃，通道直接"哑掉"（实测 5 项之后全部失效）。
 *
 *   改为：命令消息带**唯一 id**（发送方 id + 自增 seq 组合），播放台只记住
 *   最近 N 个已处理的 id 做窗口去重。这样不同发送方互不干扰，且短时间内
 *   的重复投递（BroadcastChannel 不会重复投递，主要是防御性）仍会被挡掉。
 */

import { ref } from 'vue'

import type { ResolverCommandName } from '@/components/rollcall/ResolverBoard.vue'

const CHANNEL = 'nekovisi.rollcall.v1'
/** 协议版本：不一致直接拒收，避免字段错位 */
const PROTOCOL = 1

export interface RollcallState {
  step: number
  total: number
  view: string
  auto: boolean
  speed: number
  currentRow?: number
  phase?: 'ready' | 'moving' | 'award' | 'complete'
  complete?: boolean
  counts?: { rows: number; reveals: number; awards: number }
}

export interface PlaybackStatus extends RollcallState {
  /** 最后一次心跳时间 —— 3 秒内有心跳算播放台在线 */
  lastSeen: number
}

const TAB_ID = `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 8)}`

const ch: BroadcastChannel | null =
  typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel(CHANNEL) : null

/** 本浏览器是否支持跨标签页同步（不支持时退化为"仅本标签页"） */
export const rollcallChannelAvailable = ch !== null

/* ══════════════════════════════════════════════════════════
   设置页侧
   ══════════════════════════════════════════════════════════ */

const seq = ref(0)
/**
 * 播放台回传的最新状态；null = 还没连上（播放台没打开）。
 *
 * 设置页读它来显示「第 N 步 / 共几步」和在线指示。必须 export ——
 * 它是跨标签页的唯一反馈通道（BroadcastChannel 不保留历史消息，
 * 设置页后加载时只能靠这个 ref 拿到播放台的当前状态）。
 */
export const playback = ref<PlaybackStatus | null>(null)

/** 播放台在线判定：3 秒内有心跳 */
export function isPlaybackLive() {
  const p = playback.value
  return p !== null && Date.now() - p.lastSeen < 3000
}

/**
 * 设置页 → 播放台。
 * msgId = `${TAB_ID}:${seq}`，全局唯一（不同发送方不会撞），播放台用它做
 * 窗口去重 —— 不能用裸 seq，不同发送方的 seq 空间互不相关。
 */
export function sendRollcallCommand(name: ResolverCommandName, payload?: string) {
  const s = ++seq.value
  const msgId = `${TAB_ID}#${s}`
  ch?.postMessage({ type: 'command', protocol: PROTOCOL, msgId, name, payload, from: TAB_ID })
  return msgId
}

/* ══════════════════════════════════════════════════════════
   播放台侧
   ══════════════════════════════════════════════════════════ */

type Handlers = {
  onCommand: (name: ResolverCommandName, payload?: string) => void
  /** 内核状态变化时调用（用于心跳 + 回传） */
  getState: () => RollcallState
}

let handlers: Handlers | null = null
let hb: ReturnType<typeof setInterval> | null = null
/** 最近处理过的 msgId（窗口去重，容量 64 —— 足够覆盖任何瞬时重投） */
const seen = new Set<string>()
const SEEN_MAX = 64
function markSeen(id: string) {
  if (seen.has(id)) return false
  seen.add(id)
  if (seen.size > SEEN_MAX) {
    // 丢最旧的一个（Set 保持插入顺序）
    const first = seen.values().next().value
    if (first !== undefined) seen.delete(first)
  }
  return true
}

/** 心跳：定时把当前状态推给设置页（判断播放台是否还开着） */
function report() {
  if (!handlers) return
  reportRollcallState(handlers.getState())
}

/** 播放台挂载：接管通道并开始心跳 */
export function attachRollcallListener(h: Handlers) {
  handlers = h
  seen.clear()
  if (hb) clearInterval(hb)
  hb = setInterval(report, 1000)
  report()
}

/**
 * 播放台主动回报状态。
 * 内核的 onState 回调（步进/变速/切视图都会触发）调它 —— 设置页据此
 * 实时显示「第 N 步 / 共几步」。心跳之外再主动报，能让设置页零延迟更新。
 */
export function reportRollcallState(state: RollcallState) {
  if (!handlers) return
  ch?.postMessage({ type: 'state', protocol: PROTOCOL, state, from: TAB_ID })
}

export function detachRollcallListener() {
  handlers = null
  if (hb) { clearInterval(hb); hb = null }
}

/* ══════════════════════════════════════════════════════════
   消息路由（两个角色共用一个 channel，但各自只处理相关类型）
   ══════════════════════════════════════════════════════════ */

if (ch) {
  ch.onmessage = (ev: MessageEvent<Record<string, unknown>>) => {
    const m = ev.data
    if (!m || m.protocol !== PROTOCOL || m.from === TAB_ID) return

    if (m.type === 'state' && !handlers) {
      // 我们是设置页：记下播放台状态
      playback.value = { ...(m.state as RollcallState), lastSeen: Date.now() }
    } else if (m.type === 'command' && handlers) {
      // 我们是播放台：执行命令。msgId 窗口去重。
      const id = (m.msgId as string) || `${m.from}#${m.seq}`
      if (!markSeen(id)) return
      handlers.onCommand(m.name as ResolverCommandName, m.payload as string | undefined)
      report()   // 立刻回报，让设置页知道这条已被消费
    }
  }
}
