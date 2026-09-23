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

export function ojProxyContests(configId: number): Promise<OjProxyContest[]> {
  return request<OjProxyContest[]>(`/api/oj-proxy/${configId}/contests`)
}

export function ojProxyTeams(configId: number): Promise<OjProxyTeam[]> {
  return request<OjProxyTeam[]>(`/api/oj-proxy/${configId}/teams`)
}

export function ojProxyUsers(configId: number): Promise<OjProxyUser[]> {
  return request<OjProxyUser[]>(`/api/oj-proxy/${configId}/users`)
}

export function ojProxyCategories(configId: number, contestId: string): Promise<OjProxyCategory[]> {
  return request<OjProxyCategory[]>(
    `/api/oj-proxy/${configId}/categories?contest_id=${encodeURIComponent(contestId)}`,
  )
}

export function ojProxyOrganizations(
  configId: number,
  contestId: string,
): Promise<OjProxyOrganization[]> {
  return request<OjProxyOrganization[]>(
    `/api/oj-proxy/${configId}/organizations?contest_id=${encodeURIComponent(contestId)}`,
  )
}
