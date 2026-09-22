import { useState, useCallback } from 'react'
import { useDropzone } from 'react-dropzone'
import { Upload, Loader2 } from 'lucide-react'
import { toast } from 'sonner'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { CustomSelect } from '@/components/ui/select'
import { useCreateRecord, useImportRecords } from '@/hooks/useRegistration'
import { parseFile, matchColumns, buildImportData } from '@/lib/import-parser'
import type { ParseResult, ColumnMatch } from '@/lib/import-parser'
import type { FieldDef } from '@/types/registration'

interface AddRecordDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  formId: number
  fields: FieldDef[]
  sources: string[]
  defaultSource?: string
}

type Mode = 'single' | 'csv'
type CsvStep = 'upload' | 'mapping' | 'importing'

export function AddRecordDialog({
  open, onOpenChange, formId, fields, sources, defaultSource,
}: AddRecordDialogProps) {
  const [mode, setMode] = useState<Mode>('single')
  const [sourceMode, setSourceMode] = useState<'existing' | 'new'>('existing')
  const [source, setSource] = useState(defaultSource || '')
  const [newSource, setNewSource] = useState('')
  const [formData, setFormData] = useState<Record<string, string>>({})
  const [csvStep, setCsvStep] = useState<CsvStep>('upload')
  const [parseResult, setParseResult] = useState<ParseResult | null>(null)
  const [matches, setMatches] = useState<ColumnMatch[]>([])

  const createRecord = useCreateRecord(formId)
  const importRecords = useImportRecords(formId)
  const effectiveSource = sourceMode === 'new' ? newSource.trim() : source

  const reset = () => {
    setFormData({}); setSource(defaultSource || ''); setNewSource('')
    setSourceMode('existing'); setCsvStep('upload'); setParseResult(null); setMatches([])
  }
  const handleOpenChange = (v: boolean) => { if (!v) reset(); onOpenChange(v) }

  const handleSingleSubmit = () => {
    if (!effectiveSource) { toast.error('请选择或输入来源名称'); return }
    const data: Record<string, unknown> = {}
    for (const f of fields) data[f.key] = formData[f.key] || ''
    createRecord.mutate({ data, source: effectiveSource }, {
      onSuccess: () => { toast.success('添加成功'); reset() },
      onError: (err) => toast.error(`添加失败: ${err.message}`),
    })
  }

  const onDrop = useCallback(async (files: File[]) => {
    if (files.length === 0) return
    const file = files[0]
    if (!effectiveSource) {
      const name = file.name.replace(/\.(xlsx|xls|csv)$/i, '')
      if (sourceMode === 'new') setNewSource(name); else setSource(name)
    }
    try {
      const result = await parseFile(file)
      if (result.totalRows === 0) { toast.error('文件为空'); return }
      setParseResult(result)
      setMatches(matchColumns(result.headers, fields))
      setCsvStep('mapping')
    } catch { toast.error('文件解析失败') }
  }, [effectiveSource, sourceMode, fields])

  const { getRootProps, getInputProps, isDragActive } = useDropzone({
    onDrop, multiple: false,
    accept: { 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': ['.xlsx'], 'application/vnd.ms-excel': ['.xls'], 'text/csv': ['.csv'] },
  })

  const handleMatchChange = (key: string, header: string | null) => {
    setMatches(prev => prev.map(m => m.field.key === key ? { ...m, matchedHeader: header } : m))
  }

  const handleCsvImport = () => {
    if (!parseResult || !effectiveSource) return
    setCsvStep('importing')
    const data = buildImportData(parseResult.rows, matches)
    importRecords.mutate({ source: effectiveSource, records: data }, {
      onSuccess: (res) => {
        const msg = res.replaced ? `（已替换 ${res.old_count} 条旧数据）` : ''
        toast.success(`成功导入 ${res.success_count} 条数据${msg}`)
        handleOpenChange(false)
      },
      onError: (err) => { toast.error(`导入失败: ${err.message}`); setCsvStep('mapping') },
    })
  }

  const matchedCount = matches.filter(m => m.matchedHeader !== null).length

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent className="max-w-lg max-h-[80vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>添加选手</DialogTitle>
          <DialogDescription>单条添加或通过 CSV/Excel 批量导入</DialogDescription>
        </DialogHeader>

        {/* Source */}
        <div className="space-y-2">
          <label className="text-sm font-medium">来源名称 *</label>
          <div className="flex gap-2 text-sm">
            <button className={`px-3 py-1 rounded-md transition-colors ${sourceMode === 'existing' ? 'bg-slate-200 text-slate-900' : 'text-slate-500 hover:text-slate-700'}`} onClick={() => setSourceMode('existing')}>选择已有</button>
            <button className={`px-3 py-1 rounded-md transition-colors ${sourceMode === 'new' ? 'bg-slate-200 text-slate-900' : 'text-slate-500 hover:text-slate-700'}`} onClick={() => setSourceMode('new')}>新建来源</button>
          </div>
          {sourceMode === 'existing' ? (
            <CustomSelect
              className="h-9 text-sm"
              value={source}
              onChange={setSource}
              placeholder="— 选择来源 —"
              options={sources.map(s => ({ value: s, label: s }))}
            />
          ) : (
            <Input value={newSource} onChange={e => setNewSource(e.target.value)} placeholder="输入新来源名称，如：XX大学" className="h-9" />
          )}
        </div>

        {/* Mode toggle */}
        <div className="flex gap-2 border-b pb-2">
          <Button variant={mode === 'single' ? 'default' : 'ghost'} size="sm" onClick={() => { setMode('single'); setCsvStep('upload'); setParseResult(null) }}>单条添加</Button>
          <Button variant={mode === 'csv' ? 'default' : 'ghost'} size="sm" onClick={() => setMode('csv')}>CSV/Excel 导入</Button>
        </div>

        {mode === 'single' ? (
          <div className="space-y-3">
            {fields.map(field => (
              <div key={field.key} className="space-y-1">
                <label className="text-sm font-medium">{field.label}{field.required && <span className="text-red-500 ml-0.5">*</span>}</label>
                <Input value={formData[field.key] || ''} onChange={e => setFormData(prev => ({ ...prev, [field.key]: e.target.value }))} placeholder={field.label} />
              </div>
            ))}
            <div className="flex justify-end">
              <Button onClick={handleSingleSubmit} disabled={createRecord.isPending}>{createRecord.isPending ? '添加中...' : '添加'}</Button>
            </div>
          </div>
        ) : (
          <div className="space-y-3">
            {csvStep === 'upload' && (
              <div {...getRootProps()} className={`border-2 border-dashed rounded-lg p-8 text-center cursor-pointer transition-colors ${isDragActive ? 'border-primary bg-primary/5' : 'border-muted-foreground/25 hover:border-primary/50'}`}>
                <input {...getInputProps()} />
                <Upload className="h-8 w-8 mx-auto mb-3 text-muted-foreground" />
                <p className="text-sm font-medium">{isDragActive ? '释放文件以上传' : '拖拽文件到此处，或点击选择'}</p>
                <p className="text-xs text-muted-foreground mt-1">支持 .xlsx, .xls, .csv</p>
              </div>
            )}
            {csvStep === 'mapping' && parseResult && (
              <div className="space-y-3">
                <h4 className="text-sm font-medium">列映射（{parseResult.totalRows} 行待导入）</h4>
                <div className="grid gap-2">
                  {matches.map(m => (
                    <div key={m.field.key} className="flex items-center gap-2">
                      <span className="text-sm w-24 shrink-0 truncate">{m.field.label}</span>
                      <span className="text-muted-foreground text-xs">←</span>
                      <CustomSelect
                        className="h-8 text-sm flex-1"
                        value={m.matchedHeader ?? '__none__'}
                        onChange={v => handleMatchChange(m.field.key, v === '__none__' ? null : v)}
                        placeholder="— 不导入 —"
                        options={[{ value: '__none__', label: '— 不导入 —' }, ...parseResult.headers.map(h => ({ value: h, label: h }))]}
                      />
                    </div>
                  ))}
                </div>
                <p className="text-xs text-muted-foreground">已匹配 {matchedCount}/{matches.length} 个字段</p>
                <div className="flex justify-between">
                  <Button variant="ghost" size="sm" onClick={() => { setCsvStep('upload'); setParseResult(null) }}>重新选择</Button>
                  <Button onClick={handleCsvImport} disabled={matchedCount === 0 || !effectiveSource}>确认导入 {parseResult.totalRows} 行</Button>
                </div>
              </div>
            )}
            {csvStep === 'importing' && (
              <div className="flex flex-col items-center py-8">
                <Loader2 className="h-8 w-8 animate-spin text-primary" />
                <p className="mt-4 text-sm text-muted-foreground">正在导入...</p>
              </div>
            )}
          </div>
        )}
      </DialogContent>
    </Dialog>
  )
}
