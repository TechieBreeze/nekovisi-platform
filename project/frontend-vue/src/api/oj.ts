import { request } from './http'

import type {
  OjConfig,
  OjConfigCreate,
  OjConfigUpdate,
  OjProxyCategory,
  OjProxyContest,
  OjProxyOrganization,
  OjProxyTeam,
  OjProxyUser,
  TestConnectionResult,
} from '@/types/oj'

/** GET /api/oj-configs/ */
export function listOjConfigs(): Promise<OjConfig[]> {
  return request<OjConfig[]>('/api/oj-configs/')
}

/** GET /api/oj-configs/active（无激活实例返回 JSON null） */
export function getActiveOjConfig(): Promise<OjConfig | null> {
  return request<OjConfig | null>('/api/oj-configs/active')
}

/** POST /api/oj-configs/ */
export function createOjConfig(data: OjConfigCreate): Promise<OjConfig> {
  return request<OjConfig>('/api/oj-configs/', { method: 'POST', body: JSON.stringify(data) })
}

/** PUT /api/oj-configs/{id} */
export function updateOjConfig(id: number, data: OjConfigUpdate): Promise<OjConfig> {
  return request<OjConfig>(`/api/oj-configs/${id}`, { method: 'PUT', body: JSON.stringify(data) })
}

/** DELETE /api/oj-configs/{id} */
export function deleteOjConfig(id: number): Promise<{ ok: boolean }> {
  return request<{ ok: boolean }>(`/api/oj-configs/${id}`, { method: 'DELETE' })
}

/** POST /api/oj-configs/{id}/activate */
export function activateOjConfig(id: number): Promise<{ ok: boolean; id?: number }> {
  return request<{ ok: boolean; id?: number }>(`/api/oj-configs/${id}/activate`, {
    method: 'POST',
  })
}

/** POST /api/oj-configs/{id}/test */
export function testOjConnection(id: number): Promise<TestConnectionResult> {
  return request<TestConnectionResult>(`/api/oj-configs/${id}/test`, { method: 'POST' })
}

// ─── OJ 代理只读视图 ───────────────────────────────────────────────
//
// 全部带 skipAuthRedirect: true —— 这条链路的 401 来自 DOMjudge（账号密码不对），
// 不是本站会话过期。实测 bug：OJ 概览页默认视图是 teams，OJ 鉴权失败时
// 请求返回 401 → 前端全局处理器 clearSession() + 跳 /login → /login 的路由守卫
// 又 fetchMe() 发现 cookie 还在（已登录）→ 重定向回 / → 表现为
//「OJ 概览页自己弹回首页」。skipAuthRedirect 让 401 按普通错误由页面 ErrorState
// 展示，而不是踢会话。
// 后端 AccountsController.upstreamHttpError 也已把上游 401/403 转 502，两端一致。

export function ojProxyContests(configId: number): Promise<OjProxyContest[]> {
  return request<OjProxyContest[]>(`/api/oj-proxy/${configId}/contests`, {
    skipAuthRedirect: true,
  })
}

export function ojProxyTeams(configId: number, contestId?: string): Promise<OjProxyTeam[]> {
  const qs = contestId ? `?contest_id=${encodeURIComponent(contestId)}` : ''
  return request<OjProxyTeam[]>(`/api/oj-proxy/${configId}/teams${qs}`, { skipAuthRedirect: true })
}

export function ojProxyUsers(configId: number): Promise<OjProxyUser[]> {
  return request<OjProxyUser[]>(`/api/oj-proxy/${configId}/users`, { skipAuthRedirect: true })
}

export function ojProxyCategories(configId: number, contestId: string): Promise<OjProxyCategory[]> {
  return request<OjProxyCategory[]>(
    `/api/oj-proxy/${configId}/categories?contest_id=${encodeURIComponent(contestId)}`,
    { skipAuthRedirect: true },
  )
}

export function ojProxyOrganizations(
  configId: number,
  contestId: string,
): Promise<OjProxyOrganization[]> {
  return request<OjProxyOrganization[]>(
    `/api/oj-proxy/${configId}/organizations?contest_id=${encodeURIComponent(contestId)}`,
    { skipAuthRedirect: true },
  )
}
