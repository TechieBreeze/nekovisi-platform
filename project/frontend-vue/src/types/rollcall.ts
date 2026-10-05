// 滚榜播放台数据契约
// 形状与 static replica 的 contest-data.json 一致 —— 那是经过验证的模型，
// 后端按这个结构产出，前端零转换直接喂给 ResolverBoard 内核。

/** 每队每题的结果。null = 从未提交（格子显示题号） */
export type ProblemResult =
  | {
      /** SOLVED = 已解出 / PENDING = 封榜后待揭晓 / FAILED = 已知失败 */
      status: 'SOLVED' | 'PENDING' | 'FAILED'
      /** 尝试次数（含成功的这次） */
      attempts: number
      /** 比赛用时（分钟） */
      time: number
      /** 是否本题首杀 */
      fts: boolean
    }
  | null

export interface ResolverTeam {
  id: string
  name: string
  /** 地区/组织 */
  org: string
  /** 榜上显示的短标签 */
  label: string
  /** 队员名单，颁奖屏用；最后一位可为教练 */
  members: string[]
}

export interface ResolverContestData {
  contest: {
    name: string
    subtitle?: string
    /** 比赛时长（分钟） */
    duration: number
  }
  /** 题号列表，按顺序 */
  problems: string[]
  teams: ResolverTeam[]
  /** 开局时的名次顺序（team id 数组） */
  initialOrder: string[]
  /** teamId → problem → 结果 */
  results: Record<string, Record<string, ProblemResult>>
  /**
   * 待揭晓队列：**只含封榜后的提交**。
   * 这是滚榜的步进来源 —— 每条占一个步数，无论最终 solved 真假。
   * 从未提交过的队伍不在这里（它们不占步数，但仍在榜上）。
   */
  pending: Array<{
    team: string
    problem: string
    attempts: number
    time: number
    /** 这条封榜后提交最终是否 AC */
    solved: boolean
  }>
  /** 各题首杀（题号 → 队伍与用时） */
  firstToSolve?: Record<string, { team: string; time: number }>
}
