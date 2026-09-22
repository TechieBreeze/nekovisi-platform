import { useEffect, useState, useCallback, useRef } from 'react'
import { useParams } from 'react-router-dom'
import { fetchAPI } from '@/lib/api'
import type { ResolverData, MedalConfig } from '@/types/scoreboard'

/** 解析 contest_time 字符串为秒数 */
function parseContestTime(ct: string): number {
  // 格式: "H:MM:SS" 或 "H:MM:SS.xxx"
  const parts = ct.split(':')
  if (parts.length < 3) return 0
  return parseInt(parts[0]) * 3600 + parseInt(parts[1]) * 60 + parseFloat(parts[2])
}

/** 解析 duration 字符串为秒数 */
function parseDuration(d: string | null): number {
  if (!d) return 18000 // 默认5小时
  return parseContestTime(d)
}

interface TeamState {
  team_id: string
  name: string
  organization: string
  solved: number
  penalty: number
  problems: Record<string, { solved: boolean; attempts: number; time: number; pending: number }>
  medal: string | null
  rank: number
}

export function ResolverPage() {
  const { contestId } = useParams<{ contestId: string }>()
  const [data, setData] = useState<ResolverData | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  // Resolver 状态
  const [teams, setTeams] = useState<TeamState[]>([])
  const [currentTeamId, setCurrentTeamId] = useState<string | null>(null) // 当前揭晓的队伍 ID
  const [started, setStarted] = useState(false)
  const [finished, setFinished] = useState(false)

  // 使用 ref 保存最新值，避免闭包过期问题
  const dataRef = useRef<ResolverData | null>(null)
  const currentTeamIdRef = useRef<string | null>(null)

  // 同步 ref
  useEffect(() => { dataRef.current = data }, [data])
  useEffect(() => { currentTeamIdRef.current = currentTeamId }, [currentTeamId])

  // 加载数据
  useEffect(() => {
    if (!contestId) return
    fetchAPI<ResolverData>(`/contests/${contestId}/scoreboard/resolver-data`)
      .then((d) => {
        setData(d)
        dataRef.current = d
        initializeTeams(d)
      })
      .catch((e) => setError(e instanceof Error ? e.message : '加载失败'))
      .finally(() => setLoading(false))
  }, [contestId])

  /** 初始化队伍状态（封榜时刻的排名） */
  const initializeTeams = (d: ResolverData) => {
    const durationSec = parseDuration(d.config.duration)
    const freezeSec = d.config.freeze_duration ? parseDuration(d.config.freeze_duration) : 0
    const freezeStart = durationSec - freezeSec

    // 按队伍分组提交
    const teamRuns: Record<string, typeof d.runs> = {}
    for (const run of d.runs) {
      if (!teamRuns[run.team_id]) teamRuns[run.team_id] = []
      teamRuns[run.team_id].push(run)
    }

    // 计算封榜时刻的状态
    const teamStates: TeamState[] = []
    for (const [tid, info] of Object.entries(d.teams)) {
      const runs = teamRuns[tid] || []
      const problems: Record<string, { solved: boolean; attempts: number; time: number; pending: number }> = {}

      for (const p of d.problems) {
        problems[p.id] = { solved: false, attempts: 0, time: 0, pending: 0 }
      }

      let solved = 0
      let penalty = 0

      // 按时间排序
      const sortedRuns = [...runs].sort((a, b) => parseContestTime(a.contest_time) - parseContestTime(b.contest_time))

      for (const run of sortedRuns) {
        const t = parseContestTime(run.contest_time)
        const pid = run.problem_id
        if (!problems[pid]) continue
        if (problems[pid].solved) continue // 已AC的题不再处理

        if (t < freezeStart) {
          // 封榜前的提交，正常计算
          if (run.status === 'correct') {
            problems[pid].solved = true
            problems[pid].time = Math.floor(t / 60)
            solved++
            penalty += Math.floor(t / 60) + problems[pid].attempts * d.config.penalty_time
          } else if (run.status === 'incorrect') {
            problems[pid].attempts++
          }
        } else {
          // 封榜后的提交，标记为 pending
          problems[pid].pending++
        }
      }

      teamStates.push({
        team_id: tid,
        name: info.name || info.display_name || tid,
        organization: info.organization,
        solved,
        penalty,
        problems,
        medal: null,
        rank: 0,
      })
    }

    // 排序并分配排名
    sortAndRank(teamStates, d.medal_config)
    setTeams(teamStates)
    // 从最后一名（底部）开始揭晓
    if (teamStates.length > 0) {
      setCurrentTeamId(teamStates[teamStates.length - 1].team_id)
      currentTeamIdRef.current = teamStates[teamStates.length - 1].team_id
    } else {
      setFinished(true)
    }
  }

  const sortAndRank = (ts: TeamState[], medalConfig?: MedalConfig | null) => {
    ts.sort((a, b) => {
      if (b.solved !== a.solved) return b.solved - a.solved
      if (a.penalty !== b.penalty) return a.penalty - b.penalty
      return 0 // 稳定排序：解题数和罚时相同时保持原序
    })
    ts.forEach((t, i) => { t.rank = i + 1 })
    // 计算奖牌
    const cfg = medalConfig ?? dataRef.current?.medal_config
    if (cfg) {
      applyMedals(ts, cfg)
    }
  }

  const applyMedals = (ts: TeamState[], config: MedalConfig) => {
    const solvedTeams = ts.filter((t) => t.solved > 0)
    const total = solvedTeams.length
    let gold: number, silver: number, bronze: number
    if (config.mode === 'percent') {
      gold = Math.max(1, Math.ceil(total * config.gold / 100))
      silver = Math.max(gold, Math.ceil(total * config.silver / 100))
      bronze = Math.max(silver, Math.ceil(total * config.bronze / 100))
    } else {
      gold = Math.min(config.gold, total)
      silver = Math.min(config.silver, total)
      bronze = Math.min(config.bronze, total)
    }
    for (const t of ts) {
      if (t.solved === 0) { t.medal = null; continue }
      if (t.rank <= gold) t.medal = 'gold'
      else if (t.rank <= silver) t.medal = 'silver'
      else if (t.rank <= bronze) t.medal = 'bronze'
      else t.medal = null
    }
  }

  /** 推进一步：揭晓当前队伍的一个 pending 提交 */
  const step = useCallback(() => {
    const d = dataRef.current
    if (!d || finished) return

    setTeams((prev) => {
      const newTeams = prev.map((t) => ({ ...t, problems: { ...t.problems } }))

      // 通过 team_id 找到当前队伍的位置（排序后位置可能变化）
      let teamId = currentTeamIdRef.current
      let idx = teamId ? newTeams.findIndex((t) => t.team_id === teamId) : -1

      // 从当前队伍往上找有 pending 的队伍
      while (idx >= 0) {
        const team = newTeams[idx]
        // 找到该队伍的第一个 pending 题目
        const pendingPid = Object.entries(team.problems).find(([, v]) => v.pending > 0)?.[0]

        if (pendingPid) {
          // 揭晓这个题目
          const prob = { ...team.problems[pendingPid] }

          const teamRuns = d.runs
            .filter((r) => r.team_id === team.team_id && r.problem_id === pendingPid)
            .sort((a, b) => parseContestTime(a.contest_time) - parseContestTime(b.contest_time))

          // 找到封榜后的提交结果
          const durationSec = parseDuration(d.config.duration)
          const freezeSec = d.config.freeze_duration ? parseDuration(d.config.freeze_duration) : 0
          const freezeStart = durationSec - freezeSec

          let gotAC = false
          let extraAttempts = 0
          let acTime = 0

          for (const run of teamRuns) {
            const t = parseContestTime(run.contest_time)
            if (t < freezeStart) continue
            if (run.status === 'correct') {
              gotAC = true
              acTime = Math.floor(t / 60)
              break
            } else if (run.status === 'incorrect') {
              extraAttempts++
            }
          }

          prob.pending = 0
          if (gotAC) {
            prob.solved = true
            prob.time = acTime
            prob.attempts += extraAttempts
            team.solved++
            team.penalty += acTime + (prob.attempts) * d.config.penalty_time
          } else {
            prob.attempts += extraAttempts
          }

          team.problems[pendingPid] = prob

          // 重新排序
          sortAndRank(newTeams)

          // 检查该队伍是否还有 pending
          const stillHasPending = Object.values(team.problems).some((v) => v.pending > 0)
          if (!stillHasPending) {
            // 排序后找到该队伍上方的队伍作为下一个目标
            const newIdx = newTeams.findIndex((t) => t.team_id === team.team_id)
            if (newIdx <= 0) {
              setCurrentTeamId(null)
              currentTeamIdRef.current = null
              setFinished(true)
            } else {
              const nextTeamId = newTeams[newIdx - 1].team_id
              setCurrentTeamId(nextTeamId)
              currentTeamIdRef.current = nextTeamId
            }
          }
          // 如果还有 pending，保持 currentTeamId 不变（排序后自动跟踪）

          return newTeams
        } else {
          // 该队伍没有 pending，往上移
          idx--
          if (idx < 0) {
            setCurrentTeamId(null)
            currentTeamIdRef.current = null
            setFinished(true)
            return newTeams
          }
          const nextTeamId = newTeams[idx].team_id
          setCurrentTeamId(nextTeamId)
          currentTeamIdRef.current = nextTeamId
        }
      }

      setFinished(true)
      return newTeams
    })
  }, [finished])

  // 键盘控制
  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      if (e.key === ' ' || e.key === 'ArrowRight' || e.key === 'Enter') {
        e.preventDefault()
        if (!started) setStarted(true)
        else step()
      }
    }
    window.addEventListener('keydown', handler)
    return () => window.removeEventListener('keydown', handler)
  }, [started, step])

  if (loading) {
    return (
      <div className="h-screen w-screen bg-slate-900 flex items-center justify-center text-white text-xl">
        加载中...
      </div>
    )
  }

  if (error) {
    return (
      <div className="h-screen w-screen bg-slate-900 flex items-center justify-center text-red-400 text-xl">
        {error}
      </div>
    )
  }

  if (!started) {
    return (
      <div
        className="h-screen w-screen bg-slate-900 flex flex-col items-center justify-center text-white cursor-pointer"
        onClick={() => setStarted(true)}
      >
        <h1 className="text-4xl font-bold mb-4">{data?.config.contest_name}</h1>
        <p className="text-xl text-slate-400">滚榜 Resolver</p>
        <p className="text-sm text-slate-500 mt-8">按空格键或点击开始</p>
      </div>
    )
  }

  const medalBg: Record<string, string> = {
    gold: 'bg-yellow-500/20 border-yellow-500',
    silver: 'bg-gray-400/20 border-gray-400',
    bronze: 'bg-orange-500/20 border-orange-400',
  }

  // 当前活跃队伍 ID（用于高亮，避免渲染中 O(n) findIndex）
  const activeTeamId = currentTeamId

  return (
    <div className="h-screen w-screen bg-slate-900 text-white flex flex-col overflow-hidden">
      {/* 标题栏 */}
      <div className="shrink-0 px-6 py-3 border-b border-slate-700 flex items-center justify-between">
        <h1 className="text-lg font-semibold">{data?.config.contest_name} — 滚榜</h1>
        <div className="flex items-center gap-4 text-sm text-slate-400">
          <span>按空格/回车推进</span>
          {finished && <span className="text-green-400 font-medium">✓ 揭晓完毕</span>}
        </div>
      </div>

      {/* 题目表头 */}
      <div className="shrink-0 px-6 py-2 border-b border-slate-800 flex items-center text-xs text-slate-500">
        <span className="w-10 text-center">#</span>
        <span className="w-48">队伍</span>
        <span className="w-32">学校</span>
        <span className="w-12 text-center">AC</span>
        <span className="w-14 text-center">罚时</span>
        <span className="w-14 text-center">奖项</span>
        <div className="flex-1 flex">
          {data?.problems.map((p) => (
            <span key={p.id} className="flex-1 text-center">{p.label}</span>
          ))}
        </div>
      </div>

      {/* 队伍列表 */}
      <div className="flex-1 overflow-auto px-6">
        {teams.map((team) => {
          const isActive = team.team_id === activeTeamId
          return (
            <div
              key={team.team_id}
              className={`flex items-center py-1.5 border-b border-slate-800 text-sm transition-all duration-300
                ${isActive ? 'bg-slate-700/50 scale-[1.01]' : ''}
                ${team.medal ? medalBg[team.medal] + ' border-l-2' : ''}
              `}
            >
              <span className="w-10 text-center font-mono text-slate-400">{team.rank}</span>
              <span className="w-48 truncate font-medium">{team.name}</span>
              <span className="w-32 truncate text-slate-400 text-xs">{team.organization}</span>
              <span className="w-12 text-center font-bold text-green-400">{team.solved}</span>
              <span className="w-14 text-center text-slate-400">{team.penalty}</span>
              <span className="w-14 text-center text-xs">
                {team.medal === 'gold' && '🥇'}
                {team.medal === 'silver' && '🥈'}
                {team.medal === 'bronze' && '🥉'}
              </span>
              <div className="flex-1 flex">
                {data?.problems.map((p) => {
                  const ps = team.problems[p.id]
                  if (!ps) return <span key={p.id} className="flex-1 text-center">·</span>
                  if (ps.solved) {
                    return (
                      <span key={p.id} className="flex-1 text-center text-green-400 text-xs">
                        +{ps.attempts > 0 ? ps.attempts : ''}
                      </span>
                    )
                  }
                  if (ps.pending > 0) {
                    return (
                      <span key={p.id} className="flex-1 text-center text-blue-400 text-xs animate-pulse">
                        ?{ps.pending}
                      </span>
                    )
                  }
                  if (ps.attempts > 0) {
                    return (
                      <span key={p.id} className="flex-1 text-center text-red-400 text-xs">
                        -{ps.attempts}
                      </span>
                    )
                  }
                  return <span key={p.id} className="flex-1 text-center text-slate-700">·</span>
                })}
              </div>
            </div>
          )
        })}
      </div>
    </div>
  )
}

