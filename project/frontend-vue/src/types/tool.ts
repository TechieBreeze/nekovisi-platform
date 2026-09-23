// 工具类型（契约对齐 project/frontend/src/types/tool.ts + 后端 ToolRegistry 实测）
// 后端扫描 data/tools/*/manifest.json；inputs 已规范化补齐全部声明键（缺失为 null）；
// execute 通过 python3 子进程调用插件 handler.py 的 run(params)，返回 { success, outputs, error? }。

export interface ManifestInput {
  name: string
  type: 'text' | 'number' | 'select' | 'file' | 'checkbox' | 'textarea'
  label: string
  required?: boolean
  default?: unknown
  placeholder?: string
  description?: string
  min?: number
  max?: number
  /** select 选项：{label,value}（兼容 {value,label} 顺序） */
  options?: Array<{ label?: string; value?: string }>
  accept?: string
  rows?: number
}

export interface ManifestOutput {
  type: 'table' | 'download' | 'text' | 'chart'
  filename?: string
}

export interface ToolManifest {
  id: string
  name: string
  description: string
  version: string
  category: string
  icon: string
  type: 'declarative' | 'custom-page'
  inputs: ManifestInput[]
  outputs: ManifestOutput[]
}

export interface ExecutionResult {
  success: boolean
  outputs: OutputData[]
  error?: string
}

export type OutputData =
  | { type: 'text'; content: string }
  | { type: 'table'; columns: string[]; rows: string[][] }
  | { type: 'download'; filename: string; path: string }
  | {
      type: 'chart'
      chart_type: string
      data: Record<string, unknown>[]
      x_key: string
      y_key: string
    }

/** 表单值（提交给 execute 的 params） */
export interface ToolFormValues {
  [name: string]: unknown
}
