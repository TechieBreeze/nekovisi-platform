// OJ 配置与 OJ 代理只读视图（契约对齐 project/frontend/src/types/account.ts + 后端 AccountsController）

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

/** 后端 /oj-configs/{id}/test 返回 {ok, error?} 或 {ok: true, data: {...}} */
export interface TestConnectionResult {
  ok: boolean
  error?: string | null
  data?: unknown
}

/** OJ 代理只读实体（DOMjudge 原始字段，宽松类型） */
export interface OjProxyContest {
  id: string | number
  cid?: number | string
  name?: string
  formal_name?: string
  start_time?: string | null
  duration?: string | null
  scoreboard_freeze_duration?: string | null
  penalty_time?: string | number | null
}

export interface OjProxyTeam {
  id: string | number
  teamid?: number | string
  name?: string | null
  display_name?: string | null
  group_ids?: Array<string | number> | null
  organization_id?: string | number | null
}

export interface OjProxyUser {
  id: string | number
  userid?: number | string
  username?: string | null
  name?: string | null
  roles?: Array<{ roleid?: string } | string> | null
  team_id?: string | number | null
  enabled?: boolean
}

export interface OjProxyCategory {
  id: string | number
  categoryid?: number | string
  name?: string | null
  sortorder?: number | null
  color?: string | null
  hidden?: boolean
}

export interface OjProxyOrganization {
  id: string | number
  affilid?: number | string
  name?: string | null
  formal_name?: string | null
  shortname?: string | null
  country?: string | null
}
