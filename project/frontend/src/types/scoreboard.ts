/** 榜单相关类型定义 */

export interface ScoreboardProblem {
  id: string
  label: string
  name: string
}

export interface ProblemResult {
  problem_id: string
  num_judged: number
  num_pending: number
  solved: boolean
  time: number
  first_to_solve: boolean
}

export interface ScoreboardRow {
  rank: number
  team_id: string
  team_name: string
  organization: string
  num_solved: number
  total_time: number
  problems: ProblemResult[]
  registration_data: Record<string, string>
  medal: 'gold' | 'silver' | 'bronze' | null
  group?: string | null
}

export interface ScoreboardState {
  started?: string
  frozen?: string
  ended?: string
  thawed?: string
  finalized?: string
}

export interface ScoreboardData {
  rows: ScoreboardRow[]
  problems: ScoreboardProblem[]
  contest_time: string
  state: ScoreboardState
  medal_config: MedalConfig | null
}

export type ScoreboardSource = 'draft' | 'last_good' | 'mock' | 'none'

export interface ScoreboardCacheEntryMeta {
  source: 'oj'
  created_at: string
  team_count: number
  problem_count: number
  warnings: string[]
}

export interface ScoreboardCacheResponse {
  has_draft: boolean
  has_last_good: boolean
  current_default: 'last_good' | 'draft' | 'none'
  draft: ScoreboardCacheEntryMeta | null
  last_good: ScoreboardCacheEntryMeta | null
  scoreboard: ScoreboardData | null
}

export interface GroupMedalConfig {
  gold: number      // 百分比
  gold_max: number  // 上限，0=无上限
  silver: number
  silver_max: number
  bronze: number
  bronze_max: number
}

export interface MedalConfig {
  mode: 'percent' | 'count'
  gold: number
  silver: number
  bronze: number
  groups?: Record<string, GroupMedalConfig>
}

export interface ResolverRun {
  team_id: string
  problem_id: string
  contest_time: string
  status: 'correct' | 'incorrect' | 'pending'
  submission_id: string
}

export interface ResolverTeam {
  name: string
  display_name: string
  organization: string
}

export interface ResolverData {
  config: {
    contest_name: string
    duration: string | null
    freeze_duration: string | null
    penalty_time: number
  }
  teams: Record<string, ResolverTeam>
  runs: ResolverRun[]
  problems: ScoreboardProblem[]
  medal_config: MedalConfig | null
  scoreboard: {
    rows: Array<{
      rank: number
      team_id: string
      score: { num_solved: number; total_time: number }
      problems: ProblemResult[]
    }>
  }
}
