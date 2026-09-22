import { useQuery, useMutation } from '@tanstack/react-query'
import { fetchAPI } from '@/lib/api'
import type { ToolManifest, ExecutionResult } from '@/types/tool'

export function useToolList() {
  return useQuery({
    queryKey: ['tools'],
    queryFn: () => fetchAPI<ToolManifest[]>('/tools'),
  })
}

export function useTool(toolId: string) {
  return useQuery({
    queryKey: ['tools', toolId],
    queryFn: () => fetchAPI<ToolManifest>(`/tools/${toolId}`),
    enabled: !!toolId,
  })
}

export function useToolExecute(toolId: string) {
  return useMutation({
    mutationFn: (params: Record<string, unknown>) =>
      fetchAPI<ExecutionResult>(`/tools/${toolId}/execute`, {
        method: 'POST',
        body: JSON.stringify(params),
      }),
  })
}
