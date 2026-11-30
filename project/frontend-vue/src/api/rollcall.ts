/**
 * 滚榜后端接口封装。
 *
 * 端点与后端 RollcallController 一一对应：
 *   GET    /api/rollcall/slots                 列出 4 个槽位
 *   GET    /api/rollcall/slots/{n}             读槽位完整数据
 *   DELETE /api/rollcall/slots/{n}             清空槽位
 *   POST   /api/rollcall/preview/{contestId}   拉实时数据（不入槽）
 *   POST   /api/rollcall/snapshot/{contestId}?slot=&overwrite=   拉实时并入槽
 *   POST   /api/rollcall/snapshot-from-cache/{contestId}?slot=…  用缓存入槽
 */
import type { AnyRollcallData } from '@/types/rollcall'

/**
 * 与后端 RollcallSlotService.SlotMeta 对应。
 *
 * ⚠️ 字段是 **snake_case** —— 平台在 application.yml 里全局配了
 * `property-naming-strategy: SNAKE_CASE`，所有后端 DTO 都输出 snake_case。
 */
export interface RollcallSlotMeta {
  slot: number
  occupied: boolean
  contest_id: number | null
  contest_name: string | null
  saved_at: string | null
  team_count: number
  problem_count: number
  pending_count: number
  freeze_enabled: boolean
}

export interface RollcallPayload {
  /** 数据来源描述：live / archive / draft / last_good / slot{n} */
  source: string
  contest_id: number
  contest_name: string
  data: AnyRollcallData
  warnings: string[]
  freeze_enabled: boolean
  pending_count: number
}

/** 存快照的返回值 */
export interface RollcallSnapshotResult {
  slot: RollcallSlotMeta
  warnings: string[]
  freeze_enabled: boolean
  pending_count: number
  source?: string
}

function qs(params: Record<string, string | number | boolean | undefined>) {
  const p = new URLSearchParams()
  for (const [k, v] of Object.entries(params)) {
    if (v !== undefined) p.set(k, String(v))
  }
  const s = p.toString()
  return s ? `?${s}` : ''
}

async function unwrap<T>(res: Response): Promise<T> {
  if (!res.ok) {
    // 后端的错误体是 {"detail": "..."}（GlobalExceptionHandler 约定）
    let detail = `${res.status} ${res.statusText}`
    try {
      const body = await res.json()
      if (body?.detail) detail = String(body.detail)
    } catch {
      // 非 JSON 响应，用状态行兜底
    }
    throw new Error(detail)
  }
  return res.json() as Promise<T>
}

/** 列出 4 个槽位（含空槽）。 */
export async function listRollcallSlots(): Promise<RollcallSlotMeta[]> {
  return unwrap<RollcallSlotMeta[]>(await fetch('/api/rollcall/slots', { credentials: 'include' }))
}

/** 读一个槽位的完整滚榜数据。空槽 → 404。 */
export async function readRollcallSlot(slot: number): Promise<{
  slot: RollcallSlotMeta
  data: AnyRollcallData
}> {
  return unwrap(await fetch(`/api/rollcall/slots/${slot}`, { credentials: 'include' }))
}

/** 清空槽位。 */
export async function clearRollcallSlot(slot: number): Promise<void> {
  const res = await fetch(`/api/rollcall/slots/${slot}`, {
    method: 'DELETE',
    credentials: 'include',
  })
  if (!res.ok) throw new Error(`清空槽位 ${slot} 失败：${res.status}`)
}

/** 拉 OJ 实时数据 → 播放台数据（不入槽）。 */
export async function previewRollcall(contestId: number, allowPending = false): Promise<RollcallPayload> {
  return unwrap<RollcallPayload>(await fetch(
    `/api/rollcall/preview/${contestId}${qs({ allow_pending: allowPending || undefined })}`,
    { method: 'POST', credentials: 'include' },
  ))
}

/** 拉 OJ 实时数据并存入槽位。槽位已占用且未 overwrite → 409。 */
export async function snapshotRollcall(
  contestId: number,
  slot: number,
  overwrite = false,
  allowPending = false,
): Promise<RollcallSnapshotResult> {
  return unwrap(await fetch(
    `/api/rollcall/snapshot/${contestId}${qs({ slot, overwrite, allow_pending: allowPending || undefined })}`,
    { method: 'POST', credentials: 'include' },
  ))
}

/** 用已有缓存（draft / last_good）组装并入槽 —— 不连 OJ。 */
export async function snapshotFromCache(
  contestId: number,
  slot: number,
  source: 'draft' | 'last_good' = 'last_good',
  overwrite = false,
): Promise<RollcallSnapshotResult> {
  return unwrap(await fetch(
    `/api/rollcall/snapshot-from-cache/${contestId}${qs({ slot, source, overwrite })}`,
    { method: 'POST', credentials: 'include' },
  ))
}
