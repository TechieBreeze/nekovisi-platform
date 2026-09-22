export interface OjConfig {
  id: number
  name: string
  base_url: string
  username: string
  oj_type: 'domjudge'
  is_active: boolean
  created_at: string
  updated_at: string
}

export interface OjConfigCreate {
  name: string
  base_url: string
  username: string
  password: string
  oj_type: 'domjudge'
}

export interface OjConfigUpdate {
  name?: string
  base_url?: string
  username?: string
  password?: string
}

export interface TestConnectionResult {
  success: boolean
  message: string
}

export type AccountStatus = 'pending' | 'pushed' | 'failed' | 'abandoned'

export interface Account {
  id: number
  batch_id: number
  registration_id: number | null
  username: string
  password: string
  display_name: string
  status: AccountStatus
  oj_config_id: number | null
  push_error: string | null
  pushed_at: string | null
  created_at: string
}

export interface AccountBatch {
  id: number
  form_id: number
  prefix: string
  password_length: number
  created_at: string
  account_count: number
  pushed_count: number
  failed_count: number
}

export interface GenerateRequest {
  form_id: number
  prefix: string
  password_length?: number
}

export interface PushRequest {
  oj_config_id: number
}
