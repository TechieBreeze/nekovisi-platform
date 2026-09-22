import { useEffect, useState, useCallback } from 'react'
import { useParams, useSearchParams } from 'react-router-dom'
import { fetchAPI } from '@/lib/api'
import type { ScoreboardData, ScoreboardRow } from '@/types/scoreboard'

interface AwardSlide {
  group: string
  medal: string
  label: string
  emoji: string
  color: string
  bgColor: string
  rows: ScoreboardRow[]
  round: number
  totalRounds: number
}

const MEDAL_DEFS = [
  { medal: 'bronze', label: '铜奖', emoji: '🥉', color: 'text-orange-300', bgColor: 'from-orange-950 to-slate-900' },
  { medal: 'silver', label: '银奖', emoji: '🥈', color: 'text-gray-300', bgColor: 'from-gray-800 to-slate-900' },
  { medal: 'gold', label: '金奖', emoji: '🥇', color: 'text-yellow-300', bgColor: 'from-yellow-950 to-slate-900' },
]

export function AwardPage() {
  const { contestId } = useParams<{ contestId: string }>()
  const [searchParams] = useSearchParams()
  const [data, setData] = useState<ScoreboardData | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const [currentPage, setCurrentPage] = useState(0)

  const perRound = parseInt(searchParams.get('perRound') || '0', 10)

  useEffect(() => {
    if (!contestId) return
    fetchAPI<ScoreboardData>(`/contests/${contestId}/scoreboard`)
      .then(setData)
      .catch((e) => setError(e instanceof Error ? e.message : '加载失败'))
      .finally(() => setLoading(false))
  }, [contestId])

  // 按组 → 奖牌 → 轮次 构建页面
  const pages: AwardSlide[] = []
  if (data) {
    // 提取所有组别（保持顺序）
    const groupSet = new Set<string>()
    for (const row of data.rows) {
      if (row.group) groupSet.add(row.group)
    }
    const groups = groupSet.size > 0 ? [...groupSet] : ['']

    for (const def of MEDAL_DEFS) {
      for (const group of groups) {
        const rows = data.rows.filter((r) => {
          const matchMedal = r.medal === def.medal
          const matchGroup = group === '' ? true : r.group === group
          return matchMedal && matchGroup
        })
        if (rows.length === 0) continue

        if (perRound > 0) {
          const totalRounds = Math.ceil(rows.length / perRound)
          const reversed = [...rows].reverse()
          for (let i = 0; i < totalRounds; i++) {
            const chunk = reversed.slice(i * perRound, (i + 1) * perRound)
            pages.push({ ...def, group, rows: chunk, round: i + 1, totalRounds })
          }
        } else {
          pages.push({ ...def, group, rows, round: 1, totalRounds: 1 })
        }
      }
    }
  }

  const navigate = useCallback(
    (dir: 1 | -1) => {
      setCurrentPage((p) => Math.max(0, Math.min(pages.length - 1, p + dir)))
    },
    [pages.length]
  )

  useEffect(() => {
    const handler = (e: KeyboardEvent) => {
      if (e.key === 'ArrowRight' || e.key === ' ' || e.key === 'Enter') {
        e.preventDefault()
        navigate(1)
      } else if (e.key === 'ArrowLeft') {
        e.preventDefault()
        navigate(-1)
      }
    }
    window.addEventListener('keydown', handler)
    return () => window.removeEventListener('keydown', handler)
  }, [navigate])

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

  if (pages.length === 0) {
    return (
      <div className="h-screen w-screen bg-slate-900 flex items-center justify-center text-slate-400 text-xl">
        暂无获奖数据，请先配置奖牌并拉取榜单
      </div>
    )
  }

  const page = pages[currentPage]

  return (
    <div
      className={`h-screen w-screen bg-gradient-to-b ${page.bgColor} flex flex-col items-center justify-center cursor-pointer select-none`}
      onClick={() => navigate(1)}
    >
      {/* 奖项标题 */}
      <div className="mb-8 text-center">
        <span className="text-6xl">{page.emoji}</span>
        <h1 className={`text-5xl font-bold mt-4 ${page.color}`}>
          {page.group && <span className="text-3xl opacity-70 mr-3">{page.group}</span>}
          {page.label}
        </h1>
        {page.totalRounds > 1 && (
          <p className={`text-2xl mt-2 opacity-70 ${page.color}`}>
            第 {page.round}/{page.totalRounds} 轮
          </p>
        )}
        <p className="text-slate-500 text-sm mt-2">{page.rows.length} 支队伍</p>
      </div>

      {/* 获奖队伍列表 */}
      <div className="w-full max-w-3xl px-8 space-y-3 max-h-[60vh] overflow-auto">
        {page.rows.map((row) => (
          <div
            key={row.team_id}
            className="flex items-center gap-4 px-6 py-3 rounded-lg bg-white/5 border border-white/10 backdrop-blur-sm"
          >
            <span className="text-2xl font-bold text-slate-500 w-10 text-right">
              {row.rank}
            </span>
            <div className="flex-1 min-w-0">
              <p className="text-xl font-semibold text-white truncate">{row.team_name}</p>
              {row.organization && (
                <p className="text-sm text-slate-400 truncate">{row.organization}</p>
              )}
            </div>
            <div className="text-right shrink-0">
              <p className="text-lg font-mono text-green-400">{row.num_solved} 题</p>
              <p className="text-xs text-slate-500">{row.total_time} 罚时</p>
            </div>
          </div>
        ))}
      </div>

      {/* 页码指示 */}
      <div className="mt-8 flex items-center gap-2">
        {pages.map((_, i) => (
          <button
            key={i}
            className={`w-3 h-3 rounded-full transition-all ${
              i === currentPage ? 'bg-white scale-125' : 'bg-slate-600'
            }`}
            onClick={(e) => {
              e.stopPropagation()
              setCurrentPage(i)
            }}
          />
        ))}
      </div>
      <p className="text-slate-600 text-xs mt-4">← → 翻页 | 点击下一页 | {currentPage + 1}/{pages.length}</p>
    </div>
  )
}

