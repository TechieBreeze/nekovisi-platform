import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query'
import { fetchAPI, API_BASE } from '@/lib/api'
import type { FileNode } from '@/types/file'

export function useFileTree() {
  return useQuery({
    queryKey: ['files', 'tree'],
    queryFn: () => fetchAPI<FileNode[]>('/files/tree'),
  })
}

export function useUploadFile() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ file, path }: { file: File; path: string }) => {
      const formData = new FormData()
      formData.append('file', file)
      formData.append('path', path)
      const res = await fetch(`${API_BASE}/files/upload`, { method: 'POST', body: formData })
      if (!res.ok) {
        let detail = '上传失败'
        try {
          const body = await res.json()
          if (body.detail) detail = body.detail
        } catch { /* ignore */ }
        throw new Error(detail)
      }
      return res.json()
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['files', 'tree'] }),
  })
}

export function useCreateFolder() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ path, name }: { path: string; name: string }) => {
      return fetchAPI<{ name: string; path: string }>('/files/folder', {
        method: 'POST',
        body: JSON.stringify({ path, name }),
      })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['files', 'tree'] }),
  })
}

export function useRenameFile() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async ({ path, new_name }: { path: string; new_name: string }) => {
      return fetchAPI<{ name: string; path: string }>('/files/rename', {
        method: 'PUT',
        body: JSON.stringify({ path, new_name }),
      })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['files', 'tree'] }),
  })
}

export function useDeleteFile() {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: async (path: string) => {
      return fetchAPI<{ deleted: string }>(`/files/delete?path=${encodeURIComponent(path)}`, {
        method: 'DELETE',
      })
    },
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['files', 'tree'] }),
  })
}
