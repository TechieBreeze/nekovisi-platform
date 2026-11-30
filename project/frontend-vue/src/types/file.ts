// 文件管理类型（契约对齐 project/frontend/src/types/file.ts + 后端 FilesController 实测）
// 后端 GET /api/files/tree 返回递归树；upload/folder/rename/delete 均为相对 data/files 目录操作。

export interface FileNode {
  name: string
  path: string
  is_dir: boolean
  /** 目录为 null（后端目录节点不返回 size） */
  size: number | null
  children: FileNode[] | null
  /** 最近修改时间 ISO 字符串 */
  updated_at?: string | null
}

export type FileTaskStatus = 'uploading' | 'completed' | 'failed'

/** 单个文件上传任务（Phase 3 /files 多文件独立进度） */
export interface UploadTask {
  id: string
  name: string
  /** 目标目录（相对 data/files） */
  dir: string
  file: File
  status: FileTaskStatus
  /** 0-100 */
  progress: number
  error?: string
}
