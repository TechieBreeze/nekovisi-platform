import { request } from './http'

import type { FileNode } from '@/types/file'

// ─── 文件管理（/api/files*） ────────────────────────────────────

/** GET /api/files/tree（完整目录树） */
export function getFileTree(): Promise<FileNode[]> {
  return request<FileNode[]>('/api/files/tree')
}

/** POST /api/files/folder 新建文件夹 { path, name } */
export function createFolder(data: { path: string; name: string }): Promise<{ name: string; path: string }> {
  return request<{ name: string; path: string }>('/api/files/folder', {
    method: 'POST',
    body: JSON.stringify(data),
  })
}

/** PUT /api/files/rename 重命名 { path, new_name } */
export function renameFile(data: { path: string; new_name: string }): Promise<{ name: string; path: string }> {
  return request<{ name: string; path: string }>('/api/files/rename', {
    method: 'PUT',
    body: JSON.stringify(data),
  })
}

/** DELETE /api/files/delete?path=... */
export function deleteFile(path: string): Promise<{ deleted: string }> {
  return request<{ deleted: string }>(`/api/files/delete?path=${encodeURIComponent(path)}`, { method: 'DELETE' })
}

/**
 * 上传单个文件（multipart），带 XHR 进度回调。
 * 返回 { name, size }；非 2xx 抛 Error（detail 字段优先）。
 */
export function uploadFile(opts: {
  file: File
  dir: string
  onProgress?: (percent: number) => void
}): Promise<{ name: string; size: number }> {
  const { file, dir, onProgress } = opts
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest()
    xhr.open('POST', '/api/files/upload')
    xhr.withCredentials = true
    xhr.upload.onprogress = (e) => {
      if (e.lengthComputable && onProgress) {
        onProgress(Math.round((e.loaded / e.total) * 100))
      }
    }
    xhr.onload = () => {
      let body: { detail?: string } | null = null
      try {
        body = JSON.parse(xhr.responseText) as { detail?: string }
      } catch {
        /* 空响应 */
      }
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve({ name: file.name, size: (body as { size?: number })?.size ?? file.size })
      } else {
        reject(new Error(body?.detail || `上传失败（HTTP ${xhr.status}）`))
      }
    }
    xhr.onerror = () => reject(new Error('网络错误，上传失败'))
    const form = new FormData()
    form.append('file', file)
    form.append('path', dir)
    xhr.send(form)
  })
}

// ─── 预览 / 下载（浏览器直接导航，带 cookie；非 JSON） ─────────

function encodePathSegments(path: string): string {
  return path
    .split('/')
    .filter((s) => s.length > 0)
    .map((s) => encodeURIComponent(s))
    .join('/')
}

/** GET /api/files/preview/{*path} */
export function filePreviewUrl(path: string): string {
  return `/api/files/preview/${encodePathSegments(path)}`
}

/** GET /api/files/download/{*path} */
export function fileDownloadUrl(path: string): string {
  return `/api/files/download/${encodePathSegments(path)}`
}

/** 从资料管理下载文件并封装为浏览器 File 对象（供报名表导入、表格预览等复用） */
export async function fetchFileAsFile(path: string, fileName?: string): Promise<File> {
  const res = await fetch(fileDownloadUrl(path), { credentials: 'same-origin' })
  if (!res.ok) {
    let detail = ''
    try {
      const json = (await res.json()) as { detail?: string }
      detail = json.detail || ''
    } catch {
      /* 非 JSON 响应 */
    }
    throw new Error(detail || `读取文件失败（HTTP ${res.status}）`)
  }
  const blob = await res.blob()
  const name = fileName || path.split('/').pop() || 'file'
  return new File([blob], name, { type: blob.type })
}

/** 从目录树递归提取所有可导入的表格文件（.xlsx / .xls / .csv） */
export function collectSpreadsheetFiles(nodes: FileNode[]): FileNode[] {
  const out: FileNode[] = []
  const walk = (list: FileNode[]) => {
    for (const node of list) {
      if (node.is_dir) {
        if (node.children?.length) walk(node.children)
      } else if (/\.(xlsx|xls|csv)$/i.test(node.name)) {
        out.push(node)
      }
    }
  }
  walk(nodes)
  return out
}
