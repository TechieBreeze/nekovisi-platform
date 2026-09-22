import { useState } from 'react'
import { ArrowLeft, Download, Trash2, Upload, Plus } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Checkbox } from '@/components/ui/checkbox'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import {
  Table,
  TableHeader,
  TableBody,
  TableRow,
  TableHead,
  TableCell,
} from '@/components/ui/table'
import { Skeleton } from '@/components/ui/skeleton'
import { useRecordsBySource, useDeleteBySource, useDeleteRecords, useUpdateRecord, useCreateRecord, useSetSourceGroup } from '@/hooks/useRegistration'
import type { RegistrationForm, RegistrationRecord, FieldDef } from '@/types/registration'

interface SourcesTabProps {
  form: RegistrationForm
  formId: number
}

export function SourcesTab({ form, formId }: SourcesTabProps) {
  const [selectedSource, setSelectedSource] = useState<string | null>(null)

  if (selectedSource) {
    return (
      <SourceDetailView
        form={form}
        formId={formId}
        source={selectedSource}
        onBack={() => setSelectedSource(null)}
      />
    )
  }

  return <SourceListView form={form} formId={formId} onSelect={setSelectedSource} />
}

function SourceListView({
  form,
  formId,
  onSelect,
}: {
  form: RegistrationForm
  formId: number
  onSelect: (source: string) => void
}) {
  const deleteBySource = useDeleteBySource(formId)
  const setSourceGroup = useSetSourceGroup(formId)
  const [editingGroup, setEditingGroup] = useState<string | null>(null)
  const [groupValue, setGroupValue] = useState('')
  const [selectedSources, setSelectedSources] = useState<Set<string>>(new Set())
  const [exporting, setExporting] = useState(false)
  const [deleteConfirmSource, setDeleteConfirmSource] = useState<string | null>(null)

  const handleDelete = (source: string) => {
    setDeleteConfirmSource(source)
  }

  const confirmDelete = () => {
    if (!deleteConfirmSource) return
    if (deleteConfirmSource.startsWith('__batch__')) {
      // 批量删除
      for (const source of selectedSources) {
        deleteBySource.mutate(source)
      }
      toast.success(`已删除 ${selectedSources.size} 个来源`)
      setSelectedSources(new Set())
      setDeleteConfirmSource(null)
    } else {
      deleteBySource.mutate(deleteConfirmSource, {
        onSuccess: () => {
          toast.success(`已删除「${deleteConfirmSource}」`)
          setDeleteConfirmSource(null)
        },
      })
    }
  }

  const handleGroupEdit = (source: string) => {
    setEditingGroup(source)
    setGroupValue(form.source_groups[source] || '')
  }

  const handleGroupSave = (source: string) => {
    setSourceGroup.mutate(
      { source, group: groupValue.trim() },
      { onSuccess: () => setEditingGroup(null) }
    )
  }

  const handleExport = async (source: string) => {
    try {
      const response = await fetch(`/api/registrations/forms/${formId}/export?source=${encodeURIComponent(source)}`)
      if (!response.ok) throw new Error('Export failed')
      const blob = await response.blob()
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `${source}.xlsx`
      a.click()
      URL.revokeObjectURL(url)
    } catch {
      toast.error(`导出「${source}」失败`)
    }
  }

  const handleBatchExport = async () => {
    if (selectedSources.size === 0) return
    setExporting(true)
    let success = 0
    for (const source of selectedSources) {
      await handleExport(source)
      success++
      // Small delay between downloads to avoid browser blocking
      await new Promise(r => setTimeout(r, 300))
    }
    setExporting(false)
    toast.success(`已导出 ${success} 个来源`)
    setSelectedSources(new Set())
  }

  const toggleSource = (source: string) => {
    setSelectedSources(prev => {
      const next = new Set(prev)
      if (next.has(source)) next.delete(source)
      else next.add(source)
      return next
    })
  }

  const toggleAll = (checked: boolean) => {
    if (checked) setSelectedSources(new Set(form.sources))
    else setSelectedSources(new Set())
  }

  if (form.sources.length === 0) {
    return (
      <div className="text-center py-16 text-slate-500">
        <Upload className="h-12 w-12 mx-auto mb-4 opacity-50" />
        <p className="text-lg font-medium">暂无数据来源</p>
        <p className="text-sm mt-1">点击上方「添加选手」按钮，选择「新建来源」并通过 CSV/Excel 批量导入</p>
      </div>
    )
  }

  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between min-h-[32px]">
        <p className="text-sm text-muted-foreground">
          {selectedSources.size > 0
            ? `已选择 ${selectedSources.size} 个来源`
            : '点击来源名称查看和编辑数据。重新导入相同来源会替换旧数据。'}
        </p>
        {selectedSources.size > 0 && (
          <div className="flex items-center gap-2">
            <Button size="sm" variant="outline" className="h-7 text-xs" onClick={handleBatchExport} disabled={exporting}>
              <Download className="h-3.5 w-3.5 mr-1" />
              {exporting ? '导出中...' : '批量导出'}
            </Button>
            <Button size="sm" variant="destructive" className="h-7 text-xs" onClick={() => {
              setDeleteConfirmSource(`__batch__${selectedSources.size}`)
            }}>
              <Trash2 className="h-3.5 w-3.5 mr-1" />
              批量删除
            </Button>
          </div>
        )}
      </div>
    <div className="rounded-md border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead className="w-10">
                  <Checkbox
                    checked={form.sources.length > 0 && selectedSources.size === form.sources.length}
                    onCheckedChange={(checked) => toggleAll(!!checked)}
                  />
                </TableHead>
                <TableHead>来源名称</TableHead>
                <TableHead>组别</TableHead>
                <TableHead className="w-[100px] text-right">操作</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {form.sources.map((source) => (
                <TableRow key={source} className="cursor-pointer hover:bg-muted/50" onClick={() => onSelect(source)}>
                  <TableCell onClick={(e) => e.stopPropagation()}>
                    <Checkbox
                      checked={selectedSources.has(source)}
                      onCheckedChange={() => toggleSource(source)}
                    />
                  </TableCell>
                  <TableCell className="font-medium">{source}</TableCell>
                  <TableCell onClick={(e) => e.stopPropagation()}>
                    {editingGroup === source ? (
                      <div className="flex items-center gap-1">
                        <Input
                          className="h-7 text-sm w-32"
                          value={groupValue}
                          onChange={(e) => setGroupValue(e.target.value)}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter') handleGroupSave(source)
                            if (e.key === 'Escape') setEditingGroup(null)
                          }}
                          placeholder="输入组别"
                          autoFocus
                        />
                        <Button variant="ghost" size="sm" className="h-7 px-2" onClick={() => handleGroupSave(source)}>
                          ✓
                        </Button>
                      </div>
                    ) : (
                      <span
                        className="text-sm cursor-pointer hover:bg-slate-100 px-2 py-0.5 rounded inline-block min-w-[60px]"
                        onClick={() => handleGroupEdit(source)}
                      >
                        {form.source_groups[source] || <span className="text-muted-foreground">未设置</span>}
                      </span>
                    )}
                  </TableCell>
                  <TableCell className="text-right">
                    <div className="flex justify-end gap-1" onClick={(e) => e.stopPropagation()}>
                      <Button variant="ghost" size="sm" className="h-7" onClick={() => handleExport(source)}>
                        <Download className="h-3.5 w-3.5" />
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        className="h-7 text-destructive hover:text-destructive"
                        onClick={() => handleDelete(source)}
                      >
                        <Trash2 className="h-3.5 w-3.5" />
                      </Button>
                    </div>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </div>

      {/* 删除确认弹窗 */}
      <Dialog open={!!deleteConfirmSource} onOpenChange={(open) => { if (!open) setDeleteConfirmSource(null) }}>
        <DialogContent className="max-w-sm">
          <DialogHeader>
            <DialogTitle>确认删除</DialogTitle>
          </DialogHeader>
          <div className="py-2 text-sm">
            {deleteConfirmSource?.startsWith('__batch__') ? (
              <p>确定删除选中的 {selectedSources.size} 个来源的所有数据？</p>
            ) : (
              <p>确定删除来源「{deleteConfirmSource}」的所有数据？</p>
            )}
            <p className="text-muted-foreground mt-2">
              如果有关联比赛，相关选手的座位分配和未推送账号将被一并清理。此操作不可撤销。
            </p>
          </div>
          <DialogFooter>
            <Button variant="outline" onClick={() => setDeleteConfirmSource(null)}>
              取消
            </Button>
            <Button variant="destructive" onClick={confirmDelete} disabled={deleteBySource.isPending}>
              {deleteBySource.isPending ? '删除中...' : '确认删除'}
            </Button>
          </DialogFooter>
        </DialogContent>
      </Dialog>
    </div>
  )
}

function SourceDetailView({
  form,
  formId,
  source,
  onBack,
}: {
  form: RegistrationForm
  formId: number
  source: string
  onBack: () => void
}) {
  const { data: records, isLoading } = useRecordsBySource(formId, source)
  const updateRecord = useUpdateRecord(formId)
  const createRecord = useCreateRecord(formId)
  const deleteRecords = useDeleteRecords(formId)
  const [selectedIds, setSelectedIds] = useState<Set<number>>(new Set())
  const [addingRow, setAddingRow] = useState(false)
  const [newRowData, setNewRowData] = useState<Record<string, string>>({})

  const handleExport = async () => {
    try {
      const response = await fetch(`/api/registrations/forms/${formId}/export?source=${encodeURIComponent(source)}`)
      if (!response.ok) throw new Error('Export failed')
      const blob = await response.blob()
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = `${source}.xlsx`
      a.click()
      URL.revokeObjectURL(url)
      toast.success('导出完成')
    } catch {
      toast.error('导出失败')
    }
  }

  const handleToggleSelect = (id: number) => {
    setSelectedIds((prev) => {
      const next = new Set(prev)
      if (next.has(id)) next.delete(id)
      else next.add(id)
      return next
    })
  }

  const handleSelectAll = (checked: boolean) => {
    if (checked && records) {
      setSelectedIds(new Set(records.map((r) => r.id)))
    } else {
      setSelectedIds(new Set())
    }
  }

  const handleBulkDelete = () => {
    if (selectedIds.size === 0) return
    if (!window.confirm(`确定删除选中的 ${selectedIds.size} 条记录？`)) return
    deleteRecords.mutate(Array.from(selectedIds), {
      onSuccess: () => {
        toast.success(`已删除 ${selectedIds.size} 条记录`)
        setSelectedIds(new Set())
      },
    })
  }

  const handleAddRow = () => {
    const data: Record<string, unknown> = {}
    for (const field of form.fields) {
      data[field.key] = newRowData[field.key] || ''
    }
    createRecord.mutate(
      { data, source },
      {
        onSuccess: () => {
          toast.success('添加成功')
          setNewRowData({})
          setAddingRow(false)
        },
        onError: (err) => toast.error(`添加失败: ${err.message}`),
      }
    )
  }

  if (isLoading) {
    return (
      <div className="space-y-3">
        {Array.from({ length: 5 }).map((_, i) => (
          <Skeleton key={i} className="h-8 w-full" />
        ))}
      </div>
    )
  }

  return (
    <div className="h-full flex flex-col gap-4">
      <div className="flex items-center justify-between shrink-0">
        <div className="flex items-center gap-2">
          <Button variant="ghost" size="sm" onClick={onBack}>
            <ArrowLeft className="h-4 w-4 mr-1" />
            返回
          </Button>
          <h4 className="font-semibold">{source}</h4>
          <span className="text-sm text-muted-foreground">({records?.length || 0} 条记录)</span>
        </div>
        <div className="flex items-center gap-2">
          {selectedIds.size > 0 && (
            <Button variant="destructive" size="sm" onClick={handleBulkDelete}>
              <Trash2 className="h-4 w-4 mr-1" />
              删除 ({selectedIds.size})
            </Button>
          )}
          <Button variant="outline" size="sm" onClick={() => setAddingRow(true)}>
            <Plus className="h-4 w-4 mr-1" />
            添加
          </Button>
          <Button variant="outline" size="sm" onClick={handleExport}>
            <Download className="h-4 w-4 mr-1" />
            导出
          </Button>
        </div>
      </div>

      {!records || records.length === 0 ? (
        <p className="text-sm text-muted-foreground py-4">该来源暂无数据</p>
      ) : (
        <div className="flex-1 min-h-0 overflow-auto rounded-md border">
          <Table>
            <TableHeader className="sticky top-0 bg-white z-10">
              <TableRow>
                <TableHead className="w-10">
                  <Checkbox
                    checked={records.length > 0 && selectedIds.size === records.length}
                    onCheckedChange={(checked) => handleSelectAll(!!checked)}
                  />
                </TableHead>
                {form.fields.map((field) => (
                  <TableHead key={field.key}>{field.label}</TableHead>
                ))}
              </TableRow>
            </TableHeader>
            <TableBody>
              {addingRow && (
                <TableRow className="bg-blue-50/50">
                  <TableCell />
                  {form.fields.map((field) => (
                    <TableCell key={field.key} className="p-1">
                      <Input
                        className="h-7 text-sm"
                        value={newRowData[field.key] || ''}
                        onChange={(e) => setNewRowData((prev) => ({ ...prev, [field.key]: e.target.value }))}
                        placeholder={field.label}
                        onKeyDown={(e) => { if (e.key === 'Enter') handleAddRow() }}
                      />
                    </TableCell>
                  ))}
                </TableRow>
              )}
              {addingRow && (
                <TableRow className="bg-blue-50/50">
                  <TableCell colSpan={form.fields.length + 1} className="py-1">
                    <div className="flex gap-2 justify-end">
                      <Button size="sm" variant="ghost" onClick={() => { setAddingRow(false); setNewRowData({}) }}>取消</Button>
                      <Button size="sm" onClick={handleAddRow}>确认添加</Button>
                    </div>
                  </TableCell>
                </TableRow>
              )}
              {records.map((record) => (
                <SourceRecordRow
                  key={record.id}
                  record={record}
                  fields={form.fields}
                  selected={selectedIds.has(record.id)}
                  onToggleSelect={() => handleToggleSelect(record.id)}
                  onUpdate={(data) => updateRecord.mutate({ id: record.id, data })}
                />
              ))}
            </TableBody>
          </Table>
        </div>
      )}
    </div>
  )
}

function SourceRecordRow({
  record,
  fields,
  selected,
  onToggleSelect,
  onUpdate,
}: {
  record: RegistrationRecord
  fields: FieldDef[]
  selected: boolean
  onToggleSelect: () => void
  onUpdate: (data: Record<string, unknown>) => void
}) {
  const [editingKey, setEditingKey] = useState<string | null>(null)
  const [editValue, setEditValue] = useState('')

  const handleStartEdit = (key: string, value: unknown) => {
    setEditingKey(key)
    setEditValue(String(value ?? ''))
  }

  const handleFinishEdit = (key: string) => {
    const newData = { ...record.data, [key]: editValue }
    onUpdate(newData)
    setEditingKey(null)
  }

  return (
    <TableRow>
      <TableCell className="w-10">
        <Checkbox checked={selected} onCheckedChange={onToggleSelect} />
      </TableCell>
      {fields.map((field) => (
        <TableCell key={field.key} className="p-0">
          {editingKey === field.key ? (
            <input
              className="w-full h-full px-3 py-2 text-sm bg-white outline-none ring-2 ring-blue-500 rounded"
              value={editValue}
              onChange={(e) => setEditValue(e.target.value)}
              onBlur={() => handleFinishEdit(field.key)}
              onKeyDown={(e) => {
                if (e.key === 'Enter') handleFinishEdit(field.key)
                if (e.key === 'Escape') setEditingKey(null)
              }}
              autoFocus
            />
          ) : (
            <div
              className="px-3 py-2 text-sm cursor-text hover:bg-slate-50 min-h-[36px]"
              onClick={() => handleStartEdit(field.key, record.data[field.key])}
            >
              {String(record.data[field.key] ?? '')}
            </div>
          )}
        </TableCell>
      ))}
    </TableRow>
  )
}
