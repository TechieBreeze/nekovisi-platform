/**
 * 滚榜设置项的本地持久化。
 *
 * 为什么要有这个模块：设置页和播放台是**两个标签页**，两边都要读同一份
 * 设置，但各自的代码路径完全不同（设置页写、播放台读）。键名和校验规则
 * 必须只有一份实现 —— 复制两份的话，改了一处忘了另一处，症状是
 * 「设置页显示已保存，播放台不认」，而且极难定位。
 *
 * 为什么不放后端：这些是**本机操作者的偏好**（图例开不开、播多快），
 * 不是比赛数据。放后端会让「换机器接投影」变成必须重配一遍。
 */
import { watch } from 'vue'

/** 版本化：将来改字段语义时，老键自动作废而不是错读 */
const STORAGE_KEY = 'nekovisi.rollcall.setup.v1'

export interface RollcallSetup {
  /** '1' | '2' | '3' | '4'（只存槽位；拉数据的入口在比赛详情） */
  dataSource: string
  contestId: number | null
  showLegend: boolean
  showInfo: boolean
  giveAwards: boolean
  /** 播放倍率，夹取区间与内核 speedUp/speedDown 一致 */
  speed: number
}

export const DEFAULT_SETUP: RollcallSetup = {
  dataSource: '1',
  contestId: null,
  showLegend: true,
  showInfo: true,
  giveAwards: true,
  speed: 1,
}

const SLOT_RE = /^[1-4]$/

/**
 * 逐字段校验，不做整体信任。
 *
 * localStorage 是用户可编辑的（devtools 一改就生效），而这份数据在
 * setup 的顶层直接赋给响应式 ref —— 一个 `{"speed":"abc"}` 就能让
 * 停顿计算变成 NaN，投屏上表现为「自动播放卡住不动」。所以每个字段都
 * 按自己的类型和区间单独过，脏值退回默认而不是让页面崩。
 */
function sanitize(raw: unknown): Partial<RollcallSetup> {
  if (typeof raw !== 'object' || raw === null) return {}
  const v = raw as Record<string, unknown>
  const out: Partial<RollcallSetup> = {}

  if (typeof v.dataSource === 'string' && SLOT_RE.test(v.dataSource)) {
    out.dataSource = v.dataSource
  }
  if (typeof v.contestId === 'number' && Number.isFinite(v.contestId)) {
    out.contestId = v.contestId
  } else if (v.contestId === null) {
    out.contestId = null
  }
  for (const k of ['showLegend', 'showInfo', 'giveAwards'] as const) {
    if (typeof v[k] === 'boolean') out[k] = v[k]
  }
  if (typeof v.speed === 'number' && Number.isFinite(v.speed)
      && v.speed >= 0.25 && v.speed <= 8) {
    out.speed = v.speed
  }
  return out
}

/** 读已保存的设置。读不到/坏了都返回 {}，绝不抛。 */
export function loadSetup(): Partial<RollcallSetup> {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) return {}
    return sanitize(JSON.parse(raw))
  } catch {
    // JSON 坏了，或无痕模式下 localStorage 直接抛 SecurityError
    return {}
  }
}

function writeSetup(s: RollcallSetup) {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(s))
  } catch {
    // 配额满 / 无痕模式：功能不受影响，只是下次不记住
  }
}

/**
 * 恢复已保存的设置，并在这之后自动落盘。
 *
 * 刻意用「读快照 + 回填」两个函数，而不是接管一个整体 ref：设置页里这三项
 * 本来就是三个独立的 ref（dataSource / contestId / settings），32 处调用点
 * 全都是 `xxx.value.yyy`。包一层 computed 代理能让它们少改几行，但
 * `settings.value.speed = 2` 这种「写代理返回对象的属性」是靠巧合生效的
 * —— 读的人看不出它不是普通 ref，早晚有人踩。直接把函数接到原有 ref 上，
 * 调用点一行不动。
 *
 * @param snapshot  当前值（用于落盘）
 * @param applyRestored 把已保存的值写回各自的 ref
 */
export function usePersistentSetup(
  snapshot: () => RollcallSetup,
  applyRestored: (s: RollcallSetup) => void,
): void {
  const merged: RollcallSetup = { ...DEFAULT_SETUP, ...snapshot(), ...loadSetup() }
  applyRestored(merged)
  writeSetup(merged)

  watch(snapshot, (s) => writeSetup(s), { deep: true })
}

/** 清空持久化设置（设置页的「恢复默认」用） */
export function clearSetup() {
  try {
    localStorage.removeItem(STORAGE_KEY)
  } catch {
    // 同上
  }
}
