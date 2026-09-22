import { useState } from 'react'
import { RefreshCw, Users, Shield, Building2, Layers, Trophy } from 'lucide-react'
import { useQuery } from '@tanstack/react-query'
import { Button } from '@/components/ui/button'
import { CustomSelect } from '@/components/ui/select'
import {
  Table,
  TableHeader,
  TableBody,
  TableRow,
  TableHead,
  TableCell,
} from '@/components/ui/table'
import { Skeleton } from '@/components/ui/skeleton'
import { useOjConfigs, useActiveOjConfig } from '@/hooks/useAccounts'
import { fetchAPI } from '@/lib/api'

type ViewType = 'users' | 'teams' | 'categories' | 'organizations' | 'contests'

export function OjPreviewTab() {
  const { data: configs } = useOjConfigs()
  const { data: activeConfig } = useActiveOjConfig()
  const [selectedConfigId, setSelectedConfigId] = useState('')
  const [selectedContest, setSelectedContest] = useState('')
  const [activeView, setActiveView] = useState<ViewType>('teams')

  const effectiveConfigId = selectedConfigId || (activeConfig ? String(activeConfig.id) : '')
  const configId = effectiveConfigId ? Number(effectiveConfigId) : null

  const { data: contests } = useQuery({
    queryKey: ['oj-proxy-contests', configId],
    queryFn: () => fetchAPI<any[]>(`/oj-proxy/${configId}/contests`),
    enabled: !!configId,
    retry: false,
  })

  // Auto-select first contest
  const effectiveContest = selectedContest || (contests && contests.length > 0 ? contests[0].id : '')

  const views: { key: ViewType; label: string; icon: typeof Users }[] = [
    { key: 'contests', label: '比赛', icon: Trophy },
    { key: 'teams', label: '团队', icon: Shield },
    { key: 'users', label: '用户', icon: Users },
    { key: 'categories', label: '分组', icon: Layers },
    { key: 'organizations', label: '机构', icon: Building2 },
  ]

  return (
    <div className="h-full flex flex-col gap-4">
      <div className="flex items-center gap-3 shrink-0 flex-wrap">
        {!activeConfig ? (
          <CustomSelect
            className="w-48"
            value={effectiveConfigId}
            onChange={setSelectedConfigId}
            placeholder="选择 OJ 实例..."
            options={(configs || []).map(c => ({ value: String(c.id), label: c.name }))}
          />
        ) : (
          <span className="text-sm font-medium">{activeConfig.name}</span>
        )}

        {configId && contests && contests.length > 0 && (
          <>
            <span className="text-muted-foreground text-sm">/</span>
            <CustomSelect
              className="w-52"
              value={effectiveContest}
              onChange={setSelectedContest}
              placeholder="选择比赛..."
              options={contests.map((c: any) => ({ value: c.id, label: c.name || c.formal_name }))}
            />
          </>
        )}

        {configId && (
          <div className="flex gap-1 ml-auto">
            {views.map(v => (
              <button
                key={v.key}
                className={`px-3 py-1.5 rounded-md text-xs font-medium transition-colors ${activeView === v.key ? 'bg-slate-900 text-white' : 'bg-slate-100 text-slate-600 hover:bg-slate-200'}`}
                onClick={() => setActiveView(v.key)}
              >
                <v.icon className="h-3.5 w-3.5 inline mr-1" />
                {v.label}
              </button>
            ))}
          </div>
        )}
      </div>

      <div className="flex-1 min-h-0">
        {!configId ? (
          <div className="text-center py-12 text-slate-500">
            <p className="text-sm">请先在 OJ 设置中激活一个实例</p>
          </div>
        ) : activeView === 'contests' ? (
          <ContestsView configId={configId} />
        ) : activeView === 'users' ? (
          <UsersView configId={configId} />
        ) : activeView === 'teams' ? (
          <TeamsView configId={configId} />
        ) : activeView === 'categories' ? (
          <CategoriesView configId={configId} contestId={effectiveContest} />
        ) : (
          <OrganizationsView configId={configId} contestId={effectiveContest} />
        )}
      </div>
    </div>
  )
}

function UsersView({ configId }: { configId: number }) {
  const { data: users, isLoading, refetch } = useQuery({
    queryKey: ['oj-proxy-users', configId],
    queryFn: () => fetchAPI<any[]>(`/oj-proxy/${configId}/users`),
  })
  if (isLoading) return <LoadingSkeleton />
  return (
    <div className="h-full flex flex-col gap-3">
      <div className="flex items-center justify-between shrink-0">
        <p className="text-sm text-muted-foreground">共 {users?.length || 0} 个用户</p>
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={() => refetch()}><RefreshCw className="h-3.5 w-3.5 mr-1" />刷新</Button>
      </div>
      <div className="flex-1 min-h-0 overflow-auto rounded-md border">
        <Table>
          <TableHeader className="sticky top-0 bg-white z-10"><TableRow>
            <TableHead className="w-12">ID</TableHead><TableHead>用户名</TableHead><TableHead>名称</TableHead><TableHead>角色</TableHead><TableHead>团队</TableHead><TableHead>启用</TableHead>
          </TableRow></TableHeader>
          <TableBody>
            {users?.map((u: any) => (
              <TableRow key={u.id}>
                <TableCell className="text-xs text-muted-foreground">{u.id}</TableCell>
                <TableCell className="text-sm font-mono">{u.username}</TableCell>
                <TableCell className="text-sm">{u.name || '—'}</TableCell>
                <TableCell className="text-xs">{(u.roles || []).map((r: any) => r.roleid || r).join(', ') || '—'}</TableCell>
                <TableCell className="text-xs">{u.team_id || u.team || '—'}</TableCell>
                <TableCell className="text-xs">{u.enabled !== false ? '✓' : '✗'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}

function TeamsView({ configId }: { configId: number }) {
  const { data: teams, isLoading, refetch } = useQuery({
    queryKey: ['oj-proxy-teams', configId],
    queryFn: () => fetchAPI<any[]>(`/oj-proxy/${configId}/teams`),
  })
  if (isLoading) return <LoadingSkeleton />
  return (
    <div className="h-full flex flex-col gap-3">
      <div className="flex items-center justify-between shrink-0">
        <p className="text-sm text-muted-foreground">共 {teams?.length || 0} 个团队</p>
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={() => refetch()}><RefreshCw className="h-3.5 w-3.5 mr-1" />刷新</Button>
      </div>
      <div className="flex-1 min-h-0 overflow-auto rounded-md border">
        <Table>
          <TableHeader className="sticky top-0 bg-white z-10"><TableRow>
            <TableHead className="w-12">ID</TableHead><TableHead>名称</TableHead><TableHead>显示名</TableHead><TableHead>分组</TableHead><TableHead>机构</TableHead>
          </TableRow></TableHeader>
          <TableBody>
            {teams?.map((t: any) => (
              <TableRow key={t.id}>
                <TableCell className="text-xs text-muted-foreground">{t.id}</TableCell>
                <TableCell className="text-sm font-mono">{t.name || '—'}</TableCell>
                <TableCell className="text-sm">{t.display_name || '—'}</TableCell>
                <TableCell className="text-xs">{t.group_ids?.join(', ') || '—'}</TableCell>
                <TableCell className="text-xs">{t.organization_id || '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}

function CategoriesView({ configId, contestId }: { configId: number; contestId: string }) {
  const { data: categories, isLoading, error, refetch } = useQuery({
    queryKey: ['oj-proxy-categories', configId, contestId],
    queryFn: () => fetchAPI<any[]>(`/oj-proxy/${configId}/categories?contest_id=${contestId}`),
    enabled: !!contestId,
    retry: false,
  })
  if (!contestId) return <div className="text-center py-8 text-sm text-muted-foreground">请先选择比赛</div>
  if (isLoading) return <LoadingSkeleton />
  if (error) return <div className="text-center py-8 text-sm text-muted-foreground">该比赛暂无分组数据</div>
  return (
    <div className="h-full flex flex-col gap-3">
      <div className="flex items-center justify-between shrink-0">
        <p className="text-sm text-muted-foreground">共 {categories?.length || 0} 个分组 — 决定排行榜分组和排序</p>
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={() => refetch()}><RefreshCw className="h-3.5 w-3.5 mr-1" />刷新</Button>
      </div>
      <div className="flex-1 min-h-0 overflow-auto rounded-md border">
        <Table>
          <TableHeader className="sticky top-0 bg-white z-10"><TableRow>
            <TableHead className="w-12">ID</TableHead><TableHead>名称</TableHead><TableHead>排序权重</TableHead><TableHead>颜色</TableHead><TableHead>可见</TableHead><TableHead>计分</TableHead>
          </TableRow></TableHeader>
          <TableBody>
            {categories?.map((cat: any) => (
              <TableRow key={cat.id}>
                <TableCell className="text-xs text-muted-foreground">{cat.id}</TableCell>
                <TableCell className="text-sm font-medium">{cat.name || '—'}</TableCell>
                <TableCell className="text-xs">{cat.sortorder ?? '—'}</TableCell>
                <TableCell>{cat.color ? <div className="flex items-center gap-1.5"><div className="h-3 w-3 rounded-sm border" style={{ backgroundColor: cat.color }} /><span className="text-xs font-mono">{cat.color}</span></div> : '—'}</TableCell>
                <TableCell className="text-xs">{cat.hidden === false ? '✓' : '✗ 隐藏'}</TableCell>
                <TableCell className="text-xs">{cat.sortorder != null ? '✓' : '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}

function OrganizationsView({ configId, contestId }: { configId: number; contestId: string }) {
  const { data: orgs, isLoading, error, refetch } = useQuery({
    queryKey: ['oj-proxy-organizations', configId, contestId],
    queryFn: () => fetchAPI<any[]>(`/oj-proxy/${configId}/organizations?contest_id=${contestId}`),
    enabled: !!contestId,
    retry: false,
  })
  if (!contestId) return <div className="text-center py-8 text-sm text-muted-foreground">请先选择比赛</div>
  if (isLoading) return <LoadingSkeleton />
  if (error) return <div className="text-center py-8 text-sm text-muted-foreground">该比赛暂无机构数据</div>
  return (
    <div className="h-full flex flex-col gap-3">
      <div className="flex items-center justify-between shrink-0">
        <p className="text-sm text-muted-foreground">共 {orgs?.length || 0} 个机构</p>
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={() => refetch()}><RefreshCw className="h-3.5 w-3.5 mr-1" />刷新</Button>
      </div>
      <div className="flex-1 min-h-0 overflow-auto rounded-md border">
        <Table>
          <TableHeader className="sticky top-0 bg-white z-10"><TableRow>
            <TableHead className="w-24">ID</TableHead><TableHead>名称</TableHead><TableHead>简称</TableHead><TableHead>国家</TableHead>
          </TableRow></TableHeader>
          <TableBody>
            {orgs?.map((org: any) => (
              <TableRow key={org.id}>
                <TableCell className="text-xs text-muted-foreground whitespace-nowrap">{org.id}</TableCell>
                <TableCell className="text-sm">{org.name || org.formal_name || '—'}</TableCell>
                <TableCell className="text-xs font-mono">{org.shortname || '—'}</TableCell>
                <TableCell className="text-xs">{org.country || '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}

function ContestsView({ configId }: { configId: number }) {
  const { data: contests, isLoading, refetch } = useQuery({
    queryKey: ['oj-proxy-contests', configId],
    queryFn: () => fetchAPI<any[]>(`/oj-proxy/${configId}/contests`),
  })
  if (isLoading) return <LoadingSkeleton />
  return (
    <div className="h-full flex flex-col gap-3">
      <div className="flex items-center justify-between shrink-0">
        <p className="text-sm text-muted-foreground">共 {contests?.length || 0} 个比赛</p>
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={() => refetch()}><RefreshCw className="h-3.5 w-3.5 mr-1" />刷新</Button>
      </div>
      <div className="flex-1 min-h-0 overflow-auto rounded-md border">
        <Table>
          <TableHeader className="sticky top-0 bg-white z-10"><TableRow>
            <TableHead className="w-24">ID</TableHead><TableHead>名称</TableHead><TableHead>开始时间</TableHead><TableHead>时长</TableHead><TableHead>封榜</TableHead><TableHead>罚时</TableHead>
          </TableRow></TableHeader>
          <TableBody>
            {contests?.map((c: any) => (
              <TableRow key={c.id}>
                <TableCell className="text-xs text-muted-foreground font-mono">{c.id}</TableCell>
                <TableCell className="text-sm">{c.name || c.formal_name || '—'}</TableCell>
                <TableCell className="text-xs font-mono">{c.start_time || '—'}</TableCell>
                <TableCell className="text-xs font-mono">{c.duration || '—'}</TableCell>
                <TableCell className="text-xs font-mono">{c.scoreboard_freeze_duration || '—'}</TableCell>
                <TableCell className="text-xs">{c.penalty_time ?? '—'}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </div>
    </div>
  )
}

function LoadingSkeleton() {
  return <div className="space-y-2 py-4">{Array.from({ length: 8 }).map((_, i) => <Skeleton key={i} className="h-8 w-full" />)}</div>
}
