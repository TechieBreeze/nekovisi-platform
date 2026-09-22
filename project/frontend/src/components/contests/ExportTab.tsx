import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { toast } from 'sonner'
import { AlertTriangle } from 'lucide-react'
import { Skeleton } from '@/components/ui/skeleton'
import { ExportConfigPanel } from './ExportConfigPanel'
import { useRegistrationForm } from '@/hooks/useRegistration'
import { useSeatAssignments } from '@/hooks/useContests'
import { fetchAPI } from '@/lib/api'
import type { Contest } from '@/types/contest'

interface ExportCheckResult {
  total_registrations: number
  assigned_count: number
  unassigned_count: number
  warnings: string[]
  room_stats: Array<{ room_id: number; room_name: string; total_seats: number; assigned: number }>
}

interface ExportTabProps {
  contestId: number
  contest: Contest
}

export function ExportTab({ contestId, contest }: ExportTabProps) {
  const { data: form, isLoading: formLoading } = useRegistrationForm(contest.form_id)
  const { data: seatData } = useSeatAssignments(contestId)
  const { data: exportCheck } = useQuery({
    queryKey: ['contests', contestId, 'export-check'],
    queryFn: () => fetchAPI<ExportCheckResult>(`/contests/${contestId}/export-check`),
  })
  const [isExporting, setIsExporting] = useState(false)

  const formFields = (form?.fields || []).map((f) => ({
    key: f.key,
    label: f.label,
  }))

  // 从座位分配数据中提取机房列表及是否有人
  const rooms = (seatData?.rooms || []).map((r) => ({
    id: r.room_id,
    name: r.room_name,
    hasAssignments: r.assigned_count > 0,
  }))

  const handleExport = async (format: 'excel' | 'pdf', fields: string[], roomIds: number[] | null) => {
    setIsExporting(true)
    try {
      const response = await fetch(`/api/contests/${contestId}/export`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ format, fields, room_ids: roomIds }),
      })

      if (!response.ok) {
        let detail = `${response.status} ${response.statusText}`
        try {
          const body = await response.json()
          if (body.detail) detail = body.detail
        } catch { /* ignore */ }
        throw new Error(detail)
      }

      const blob = await response.blob()
      const ext = format === 'excel' ? 'xlsx' : 'pdf'
      const suffix = roomIds ? `_${rooms.find(r => r.id === roomIds[0])?.name || ''}` : ''
      const filename = `${contest.name}${suffix}_打印表.${ext}`

      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = filename
      document.body.appendChild(a)
      a.click()
      document.body.removeChild(a)
      URL.revokeObjectURL(url)

      toast.success('导出成功')
    } catch (err) {
      toast.error(`导出失败：${err instanceof Error ? err.message : '未知错误'}`)
    } finally {
      setIsExporting(false)
    }
  }

  if (formLoading) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-32 w-full" />
      </div>
    )
  }

  return (
    <div className="h-full flex flex-col gap-4">
      <div className="shrink-0">
        <h3 className="text-base font-semibold">导出打印表</h3>
        <p className="text-sm text-muted-foreground">
          按机房分组导出座位号、账号、密码及选手信息，用于现场打印分发。
        </p>
      </div>
      {contest.account_count === 0 ? (
        <p className="text-sm text-muted-foreground">
          暂无账号数据。请先在"账号"标签页生成账号后再导出。
        </p>
      ) : (
        <>
          {exportCheck && exportCheck.warnings.length > 0 && (
            <div className="bg-amber-50 border border-amber-200 rounded-lg p-3 space-y-1">
              <div className="flex items-center gap-2 text-amber-800 text-sm font-medium">
                <AlertTriangle className="h-4 w-4" />
                <span>导出前注意</span>
              </div>
              {exportCheck.warnings.map((w, i) => (
                <p key={i} className="text-xs text-amber-700 ml-6">{w}</p>
              ))}
              {exportCheck.room_stats.length > 0 && (
                <div className="text-xs text-amber-700 ml-6 mt-2">
                  机房分配情况：{exportCheck.room_stats.map(r =>
                    `${r.room_name} ${r.assigned}/${r.total_seats}`
                  ).join('、')}
                </div>
              )}
            </div>
          )}
          <ExportConfigPanel
            formFields={formFields}
            savedFields={contest.export_fields}
            contestId={contestId}
            rooms={rooms}
            onExport={handleExport}
            isExporting={isExporting}
          />
        </>
      )}
    </div>
  )
}
