// 比赛工作流类型定义 — 机房、座位、比赛

export interface Seat {
  id: number
  room_id: number
  label: string
  sort_order: number
}

export interface Room {
  id: number
  name: string
  seat_count: number
  seats: Seat[]
  created_at: string
  updated_at: string
}

export interface RoomCreate {
  name: string
}

export interface RoomUpdate {
  name: string
}

export interface SeatBatchCreate {
  mode: 'rule' | 'manual'
  prefix?: string
  start?: number
  end?: number
  labels?: string[]
}

// --- 比赛 ---

export type ContestStatus = 'preparing' | 'running' | 'finished' | 'archiving' | 'archived'

export interface Contest {
  id: number
  name: string
  prefix: string
  status: ContestStatus
  form_id: number
  oj_config_id: number | null
  oj_contest_id: string | null
  oj_warmup_id: string | null
  password_length: number
  start_time: string | null
  duration: string | null
  freeze_duration: string | null
  penalty_time: number
  warmup_start_time: string | null
  warmup_duration: string | null
  is_public: boolean
  export_fields: string[]
  medal_config: { mode: 'percent' | 'count'; gold: number; silver: number; bronze: number } | null
  room_ids: number[]
  group_mappings: GroupRoomMapping[]
  registration_count: number
  assigned_count: number
  account_count: number
  created_at: string
  updated_at: string
}

export interface ContestListItem {
  id: number
  name: string
  status: ContestStatus
  form_name: string
  registration_count: number
  created_at: string
}

export interface GroupRoomMapping {
  group_name: string
  room_ids: number[]
}

export interface ContestCreate {
  name: string
  prefix: string
  form_id: number
  oj_config_id?: number | null
  room_ids?: number[]
  start_time?: string
  duration?: string
  freeze_duration?: string
  penalty_time?: number
  warmup_start_time?: string
  warmup_duration?: string
}

// --- 座位分配 ---

export interface SeatAssignment {
  id: number
  seat_id: number
  seat_label: string
  room_id: number
  room_name: string
  registration_id: number
  registration_data: Record<string, string>
}

export interface RoomAssignmentGroup {
  room_id: number
  room_name: string
  total_seats: number
  assigned_count: number
  assignments: SeatAssignment[]
}

export interface SeatAssignmentsResponse {
  rooms: RoomAssignmentGroup[]
  unassigned_count: number
}

export interface AssignSeatsResult {
  assigned_count: number
  errors: string[]
}

// --- 账号 ---

export type AccountPushStatus = 'pending' | 'pushing' | 'pushed' | 'failed'

export type AccountType = 'warmup' | 'contest'

export interface ContestAccount {
  id: number
  account_type: AccountType
  username: string
  password: string
  display_name: string
  seat_label: string | null
  room_name: string | null
  registration_data: Record<string, string>
  push_status: AccountPushStatus
  push_error: string | null
  pushed_at: string | null
}

export interface GenerateAccountsResult {
  generated_count: number
  errors: string[]
}

export interface PushToOjResult {
  ok: boolean
  message: string
}

export interface PushTaskStatus {
  status: 'idle' | 'running' | 'completed' | 'failed'
  total: number
  success: number
  failed: number
  errors: string[]
  started_at: string | null
  finished_at: string | null
}

export interface VerifyPushIssue {
  username: string
  display_name: string
  issue: string
  detail: string
}

export interface VerifyPushResult {
  total_checked: number
  consistent: number
  issues: VerifyPushIssue[]
  orphans: VerifyPushIssue[]
}
