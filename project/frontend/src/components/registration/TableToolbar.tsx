import { useState, useEffect } from 'react'
import { Search, Copy } from 'lucide-react'
import { Input } from '@/components/ui/input'
import { Button } from '@/components/ui/button'
import {
  Table,
  TableHeader,
  TableBody,
  TableRow,
  TableHead,
  TableCell,
} from '@/components/ui/table'
import type { FieldDef, RegistrationRecord } from '@/types/registration'

interface TableToolbarProps {
  globalFilter: string
  onGlobalFilterChange: (value: string) => void
  fields?: FieldDef[]
  records?: RegistrationRecord[]
  onDeleteRecords?: (ids: number[]) => void
}

export function TableToolbar({ globalFilter, onGlobalFilterChange, fields, records, onDeleteRecords }: TableToolbarProps) {
  const [localFilter, setLocalFilter] = useState(globalFilter)
  const [dedupeOpen, setDedupeOpen] = useState(false)
  const [dedupeFields, setDedupeFields] = useState<string[]>([])
  const [dedupeScope, setDedupeScope] = useState<'within-source' | 'cross-source'>('within-source')
  const [duplicates, setDuplicates] = useState<{ key: string; records: RegistrationRecord[] }[]>([])
  const [searched, setSearched] = useState(false)

  useEffect(() => { setLocalFilter(globalFilter) }, [globalFilter])

  useEffect(() => {
    const timer = setTimeout(() => onGlobalFilterChange(localFilter), 300)
    return () => clearTimeout(timer)
  }, [localFilter, onGlobalFilterChange])

  const toggleField = (key: string) => {
    setDedupeFields(prev =>
      prev.includes(key) ? prev.filter(k => k !== key) : [...prev, key]
    )
    setDuplicates([])
    setSearched(false)
  }

  const handleFindDuplicates = () => {
    if (dedupeFields.length === 0 || !records) return
    const groups: Record<string, RegistrationRecord[]> = {}
    for (const r of records) {
      // within-source: group key includes source, so cross-source same values are separate
      const fieldKey = dedupeFields.map(f => String(r.data[f] ?? '').trim()).join('||')
      if (dedupeFields.every(f => !String(r.data[f] ?? '').trim())) continue
      const groupKey = dedupeScope === 'within-source' ? `${r.source}|||${fieldKey}` : fieldKey
      if (!groups[groupKey]) groups[groupKey] = []
      groups[groupKey].push(r)
    }
    const dupes = Object.entries(groups)
      .filter(([, recs]) => recs.length > 1)
      .map(([key, recs]) => ({ key, records: recs }))
    setDuplicates(dupes)
    setSearched(true)
  }

  const handleDedupeConfirm = () => {
    if (!onDeleteRecords) return
    const idsToDelete: number[] = []
    for (const group of duplicates) {
      const sorted = [...group.records].sort((a, b) => b.id - a.id)
      for (let i = 1; i < sorted.length; i++) idsToDelete.push(sorted[i].id)
    }
    if (idsToDelete.length > 0) onDeleteRecords(idsToDelete)
    setDedupeOpen(false)
    setDuplicates([])
    setDedupeFields([])
    setSearched(false)
  }

  const totalToDelete = duplicates.reduce((sum, g) => sum + g.records.length - 1, 0)
  const fieldLabels = fields?.filter(f => dedupeFields.includes(f.key)).map(f => f.label) ?? []

  return (
    <div className="space-y-3">
      <div className="flex items-center gap-3">
        <div className="relative flex-1 max-w-sm">
          <Search className="absolute left-3 top-1/2 -translate-y-1/2 h-4 w-4 text-slate-400" />
          <Input
            placeholder="搜索选手..."
            value={localFilter}
            onChange={(e) => setLocalFilter(e.target.value)}
            className="pl-9"
          />
        </div>
        {fields && fields.length > 0 && (
          <Button
            variant={dedupeOpen ? 'secondary' : 'outline'}
            size="sm"
            onClick={() => { setDedupeOpen(!dedupeOpen); if (dedupeOpen) { setDuplicates([]); setDedupeFields([]); setSearched(false); setDedupeScope('within-source') } }}
          >
            <Copy className="h-4 w-4 mr-1" />
            去重
          </Button>
        )}
      </div>

      {dedupeOpen && fields && (
        <div className="rounded-lg border bg-white shadow-sm overflow-hidden">
          {/* Header */}
          <div className="px-4 py-3 border-b bg-slate-50/80">
            <p className="text-sm font-medium">数据去重</p>
            <p className="text-xs text-muted-foreground mt-0.5">
              选择字段组合作为唯一标识，系统将查找重复项并保留每组最新一条
            </p>
          </div>

          {/* Field chips */}
          <div className="px-4 py-3 space-y-3">
            <div className="flex flex-wrap gap-2">
              {fields.map(f => {
                const selected = dedupeFields.includes(f.key)
                return (
                  <button
                    key={f.key}
                    onClick={() => toggleField(f.key)}
                    className={`inline-flex items-center px-3 py-1.5 rounded-full text-xs font-medium transition-all ${
                      selected
                        ? 'bg-slate-900 text-white shadow-sm'
                        : 'bg-slate-100 text-slate-600 hover:bg-slate-200'
                    }`}
                  >
                    {selected && <span className="mr-1">✓</span>}
                    {f.label}
                  </button>
                )
              })}
            </div>

            {dedupeFields.length > 0 && (
              <div className="flex items-center gap-3 flex-wrap">
                <div className="flex items-center gap-2">
                  <span className="text-xs text-muted-foreground">范围：</span>
                  <button
                    onClick={() => { setDedupeScope('within-source'); setDuplicates([]); setSearched(false) }}
                    className={`px-2.5 py-1 rounded text-xs transition-colors ${dedupeScope === 'within-source' ? 'bg-slate-900 text-white' : 'bg-slate-100 text-slate-600 hover:bg-slate-200'}`}
                  >
                    同一来源内
                  </button>
                  <button
                    onClick={() => { setDedupeScope('cross-source'); setDuplicates([]); setSearched(false) }}
                    className={`px-2.5 py-1 rounded text-xs transition-colors ${dedupeScope === 'cross-source' ? 'bg-slate-900 text-white' : 'bg-slate-100 text-slate-600 hover:bg-slate-200'}`}
                  >
                    跨来源
                  </button>
                </div>
                <p className="text-xs text-muted-foreground">
                  去重键：{fieldLabels.join(' + ')}{dedupeScope === 'within-source' ? '（仅在同一来源内查找重复）' : '（跨所有来源查找重复）'}
                </p>
                <Button size="sm" className="h-7 text-xs" onClick={handleFindDuplicates}>
                  查找重复
                </Button>
              </div>
            )}
          </div>

          {/* Results */}
          {searched && duplicates.length === 0 && (
            <div className="px-4 py-3 border-t bg-green-50/50">
              <p className="text-sm text-green-700">✓ 未找到重复数据</p>
            </div>
          )}

          {duplicates.length > 0 && (
            <div className="border-t">
              {/* Summary bar */}
              <div className="px-4 py-2 bg-red-50/50 flex items-center justify-between">
                <p className="text-sm">
                  <span className="font-semibold text-destructive">{duplicates.length}</span> 组重复，
                  <span className="font-semibold text-destructive"> {totalToDelete}</span> 条将被删除
                </p>
                <div className="flex gap-2">
                  <Button variant="outline" size="sm" className="h-7 text-xs" onClick={() => { setDuplicates([]); setDedupeFields([]); setSearched(false) }}>
                    取消
                  </Button>
                  <Button variant="destructive" size="sm" className="h-7 text-xs" onClick={handleDedupeConfirm}>
                    确认删除 {totalToDelete} 条
                  </Button>
                </div>
              </div>

              {/* Detail table */}
              <div className="max-h-[240px] overflow-y-auto">
                <Table>
                  <TableHeader>
                    <TableRow className="bg-slate-50/50">
                      {dedupeFields.map(key => {
                        const f = fields.find(x => x.key === key)
                        return <TableHead key={key} className="text-xs">{f?.label ?? key}</TableHead>
                      })}
                      <TableHead className="text-xs">来源</TableHead>
                      <TableHead className="text-xs w-14 text-center">重复</TableHead>
                      <TableHead className="text-xs">保留</TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {duplicates.slice(0, 50).map((g, i) => {
                      const kept = [...g.records].sort((a, b) => b.id - a.id)[0]
                      return (
                        <TableRow key={i} className="hover:bg-red-50/30">
                          {dedupeFields.map(key => (
                            <TableCell key={key} className="text-xs py-1.5">
                              {String(g.records[0].data[key] ?? '')}
                            </TableCell>
                          ))}
                          <TableCell className="text-xs py-1.5 text-muted-foreground">
                            {[...new Set(g.records.map(r => r.source))].filter(Boolean).join(', ') || '—'}
                          </TableCell>
                          <TableCell className="text-xs py-1.5 text-center font-medium text-destructive">
                            ×{g.records.length}
                          </TableCell>
                          <TableCell className="text-xs py-1.5 text-muted-foreground">
                            {kept.source || '—'}
                          </TableCell>
                        </TableRow>
                      )
                    })}
                  </TableBody>
                </Table>
                {duplicates.length > 50 && (
                  <p className="text-xs text-muted-foreground py-2 text-center border-t">还有 {duplicates.length - 50} 组未显示</p>
                )}
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  )
}
