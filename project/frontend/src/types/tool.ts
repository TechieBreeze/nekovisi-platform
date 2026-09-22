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
  options?: { label: string; value: string }[]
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
