import { useState, useRef, useEffect } from 'react'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { toast } from 'sonner'
import { fetchAPI, API_BASE } from '@/lib/api'
import type { Contest } from '@/types/contest'
import type {
  MedalConfig,
  ScoreboardCacheResponse,
  ScoreboardData,
  ScoreboardSource,
} from '@/types/scoreboard'
import { ScoreboardToolbar } from './ScoreboardToolbar'
import { LiveControlPanel } from './LiveControlPanel'
import { MedalConfigPanel } from './MedalConfigPanel'
import { ScoreboardTable } from './ScoreboardTable'

interface ScoreboardTabProps {
  contestId: number
  contest: Contest
}

export function ScoreboardTab({ contestId, contest }: ScoreboardTabProps) {
  const qc = useQueryClient()
  const [scoreboard, setScoreboard] = useState<ScoreboardData | null>(null)
  const [scoreboardSource, setScoreboardSource] = useState<ScoreboardSource>('none')
  const [cacheStatus, setCacheStatus] = useState<ScoreboardCacheResponse | null>(null)
  const [isFetching, setIsFetching] = useState(false)
  const [isExporting, setIsExporting] = useState(false)
  const [isRestoring, setIsRestoring] = useState(false)
  const [mockMode, setMockMode] = useState(false)

  // 奖牌配置
  const [medalConfig, setMedalConfig] = useState<MedalConfig>(
    contest.medal_config || { mode: 'percent', gold: 10, silver: 20, bronze: 30 }
  )

  // 窗口引用
  const awardWinRef = useRef<Window | null>(null)

  // Resolver 状态
  const [resolverRunning, setResolverRunning] = useState(false)
  const [resolverStarting, setResolverStarting] = useState(false)
  const [resolverPhase, setResolverPhase] = useState('')

  // 组件 mount 时同步 Resolver 状态
  useEffect(() => {
    fetchAPI<{ running: boolean }>(`/contests/${contestId}/resolver/status`)
      .then((s) => setResolverRunning(s.running))
      .catch(() => {}) // 静默失败
  }, [contestId])

  // 组件 mount / 切换比赛时加载上次成功或草稿缓存
  useEffect(() => {
    let cancelled = false

    fetchAPI<ScoreboardCacheResponse>(`/contests/${contestId}/scoreboard/cache`)
      .then((status) => {
        if (cancelled) return
        setCacheStatus(status)
        if (status.current_default !== 'none' && status.scoreboard) {
          setScoreboard(status.scoreboard)
          setScoreboardSource(status.current_default)
        } else {
          setScoreboard(null)
          setScoreboardSource('none')
        }
      })
      .catch(() => {
        if (cancelled) return
        setCacheStatus(null)
        setScoreboard(null)
        setScoreboardSource('none')
      }) // 无缓存或读取失败时保持空状态

    return () => {
      cancelled = true
    }
  }, [contestId])

  const refreshCacheStatus = async () => {
    const status = await fetchAPI<ScoreboardCacheResponse>(`/contests/${contestId}/scoreboard/cache`)
    setCacheStatus(status)
    return status
  }

  // 拉取榜单（Mock 模式下生成 mock 数据）
  const handleFetch = async () => {
    setIsFetching(true)
    try {
      if (mockMode) {
        const mockData = await fetchAPI<ScoreboardData & { mock: boolean }>(
          `/contests/${contestId}/mock-generate`,
          { method: 'POST' }
        )
        setScoreboard(mockData)
        setScoreboardSource('mock')
        toast.success(`Mock 数据已生成，共 ${mockData.rows.length} 支队伍`)
      } else {
        const data = await fetchAPI<{
          source: 'draft'
          scoreboard: ScoreboardData
          warnings: string[]
        }>(`/contests/${contestId}/scoreboard/fetch`, { method: 'POST' })
        setScoreboard(data.scoreboard)
        setScoreboardSource('draft')
        await refreshCacheStatus()
        if (data.warnings?.length) {
          data.warnings.forEach((w) => toast.warning(w))
        }
        toast.success(`已拉取榜单，共 ${data.scoreboard.rows.length} 支队伍`)
      }
    } catch (err) {
      toast.error(`拉取失败：${err instanceof Error ? err.message : '未知错误'}`)
    } finally {
      setIsFetching(false)
    }
  }

  // 保存奖牌配置
  const saveMedalConfig = useMutation({
    mutationFn: (config: MedalConfig) =>
      fetchAPI(`/contests/${contestId}/medal-config`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(config),
      }),
    onSuccess: () => {
      toast.success('奖牌配置已保存')
      qc.invalidateQueries({ queryKey: ['contests', contestId] })
      if (scoreboard) handleFetch()
    },
  })

  // 导出 Excel
  const handleExport = async () => {
    setIsExporting(true)
    try {
      const response = await fetch(`${API_BASE}/contests/${contestId}/scoreboard/export`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ medal_config: medalConfig }),
      })
      if (!response.ok) {
        let detail = `${response.status}`
        try {
          const b = await response.json()
          if (b.detail) detail = b.detail
        } catch {}
        throw new Error(detail)
      }
      const blob = await response.blob()
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `${contest.name}_榜单.xlsx`
      document.body.appendChild(a)
      a.click()
      document.body.removeChild(a)
      URL.revokeObjectURL(url)
      toast.success('榜单导出成功')
    } catch (err) {
      toast.error(`导出失败：${err instanceof Error ? err.message : '未知错误'}`)
    } finally {
      setIsExporting(false)
    }
  }

  // 启动 ICPC Resolver
  const handleStartResolver = async () => {
    setResolverStarting(true)
    setResolverPhase('正在生成数据...')
    try {
      // Mock 模式下如果还没生成 mock 数据，先生成
      if (mockMode && !scoreboard) {
        setResolverPhase('正在生成 Mock 数据...')
        const mockData = await fetchAPI<ScoreboardData & { mock: boolean }>(
          `/contests/${contestId}/mock-generate`,
          { method: 'POST' }
        )
        setScoreboard(mockData)
        setScoreboardSource('mock')
      }

      const resolverSource: Exclude<ScoreboardSource, 'none'> | 'live' =
        mockMode || scoreboardSource === 'mock'
          ? 'mock'
          : scoreboardSource === 'none' && cacheStatus?.has_last_good
            ? 'last_good'
            : scoreboardSource === 'none'
              ? 'live'
              : scoreboardSource

      // 启动 Resolver
      setResolverPhase('正在启动窗口...')
      const result = await fetchAPI<{
        ok: boolean
        pid: number
        test_mode: boolean
        warnings: string[]
        event_feed_path: string
      }>(`/contests/${contestId}/resolver/start`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          single_step: true,
          test: false,
          skip_feed: mockMode || resolverSource === 'mock',
          source: resolverSource,
        }),
      })
      setResolverRunning(true)
      if (result.warnings?.length) {
        result.warnings.forEach((w) => toast.warning(w))
      }
      toast.success('ICPC Resolver 已启动')
      // 轮询 status 直到 ready
      const pollReady = async () => {
        for (let i = 0; i < 30; i++) {
          await new Promise((r) => setTimeout(r, 1000))
          try {
            const s = await fetchAPI<{ running: boolean; ready: boolean }>(`/contests/${contestId}/resolver/status`)
            if (!s.running) {
              setResolverRunning(false)
              setResolverPhase('')
              return
            }
            if (s.ready) {
              setResolverPhase('')
              return
            }
          } catch {
            break
          }
        }
        setResolverPhase('')
      }
      pollReady()
    } catch (err) {
      setResolverPhase('')
      toast.error(`启动失败：${err instanceof Error ? err.message : '未知错误'}`)
    } finally {
      setResolverStarting(false)
    }
  }

  // 恢复上次成功榜单
  const handleRestoreLastGood = async () => {
    setIsRestoring(true)
    try {
      const restored = await fetchAPI<{
        has_last_good: boolean
        scoreboard: ScoreboardData
      }>(`/contests/${contestId}/scoreboard/restore-last-good`, { method: 'POST' })
      setScoreboard(restored.scoreboard)
      setScoreboardSource('last_good')
      await refreshCacheStatus()
      toast.success(`已恢复上次成功榜单，共 ${restored.scoreboard.rows.length} 支队伍`)
    } catch (err) {
      toast.error(`恢复失败：${err instanceof Error ? err.message : '未知错误'}`)
    } finally {
      setIsRestoring(false)
    }
  }

  // 停止 ICPC Resolver
  const handleStopResolver = async () => {
    try {
      await fetchAPI(`/contests/${contestId}/resolver/stop`, { method: 'POST' })
      setResolverRunning(false)
      setResolverPhase('')
      toast.success('Resolver 已停止')
    } catch (err) {
      toast.error(`停止失败：${err instanceof Error ? err.message : '未知错误'}`)
    }
  }

  // 统计奖牌数
  const medalStats = scoreboard
    ? {
        gold: scoreboard.rows.filter((r) => r.medal === 'gold').length,
        silver: scoreboard.rows.filter((r) => r.medal === 'silver').length,
        bronze: scoreboard.rows.filter((r) => r.medal === 'bronze').length,
      }
    : null

  // 提取比赛分组列表
  const contestGroups = contest.group_mappings?.map(g => g.group_name) || []
  const uniqueGroups = [...new Set(contestGroups)]

  if (!contest.oj_config_id || !contest.oj_contest_id) {
    return (
      <div className="p-4 text-sm text-muted-foreground">
        此比赛未关联 OJ，无法拉取榜单。请先在概览中配置 OJ 信息。
      </div>
    )
  }

  return (
    <div className="space-y-4 pb-4">
      <ScoreboardToolbar
        onFetch={handleFetch}
        onExport={handleExport}
        isFetching={isFetching}
        isExporting={isExporting}
        hasScoreboard={!!scoreboard}
        mockMode={mockMode}
        onToggleMockMode={setMockMode}
        scoreboardSource={scoreboardSource}
        hasLastGood={cacheStatus?.has_last_good ?? false}
        onRestoreLastGood={handleRestoreLastGood}
        isRestoring={isRestoring}
      />
      <LiveControlPanel
        contestId={contestId}
        contest={contest}
        resolverRunning={resolverRunning}
        resolverStarting={resolverStarting}
        resolverPhase={resolverPhase}
        onStartResolver={handleStartResolver}
        onStopResolver={handleStopResolver}
        awardWinRef={awardWinRef}
      />
      <MedalConfigPanel
        medalConfig={medalConfig}
        onConfigChange={setMedalConfig}
        onSave={() => saveMedalConfig.mutate(medalConfig)}
        isSaving={saveMedalConfig.isPending}
        medalStats={medalStats}
        contestGroups={uniqueGroups.length > 0 ? uniqueGroups : undefined}
      />
      {scoreboard ? (
        <ScoreboardTable scoreboard={scoreboard} />
      ) : (
        !isFetching && (
          <div className="flex-1 flex items-center justify-center text-muted-foreground text-sm">
            {mockMode
              ? '点击「生成 Mock 数据」随机生成模拟提交数据'
              : '点击「拉取榜单」从已关联 OJ 获取最新排名数据'}
          </div>
        )
      )}
    </div>
  )
}
