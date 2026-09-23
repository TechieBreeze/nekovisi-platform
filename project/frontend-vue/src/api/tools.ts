import { request } from './http'

import type { ExecutionResult, ToolManifest } from '@/types/tool'

// ─── 工具（/api/tools*） ────────────────────────────────────────

/** GET /api/tools */
export function listTools(): Promise<ToolManifest[]> {
  return request<ToolManifest[]>('/api/tools')
}

/** GET /api/tools/{toolId} */
export function getTool(toolId: string): Promise<ToolManifest> {
  return request<ToolManifest>(`/api/tools/${toolId}`)
}

/** POST /api/tools/{toolId}/execute（params 为表单值 JSON） */
export function executeTool(toolId: string, params: Record<string, unknown>): Promise<ExecutionResult> {
  return request<ExecutionResult>(`/api/tools/${toolId}/execute`, {
    method: 'POST',
    body: JSON.stringify(params),
  })
}

/** GET /api/tools/{toolId}/page（custom-page 类型工具的页面脚本 URL） */
export function toolPageUrl(toolId: string): string {
  return `/api/tools/${toolId}/page`
}

/** GET /api/tools/download?path=...（download 输出下载） */
export function toolDownloadUrl(path: string): string {
  return `/api/tools/download?path=${encodeURIComponent(path)}`
}
