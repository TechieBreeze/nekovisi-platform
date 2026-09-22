import { useState, useCallback } from 'react'
import { useDropzone } from 'react-dropzone'
import { Upload, CheckCircle2, XCircle, Loader2 } from 'lucide-react'
import { toast } from 'sonner'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import {
  CustomSelect,
} from '@/components/ui/select'
import { useImportRecords } from '@/hooks/useRegistration'
import { parseFile, buildImportData } from '@/lib/import-parser'
import type { ParseResult, ColumnMatch } from '@/lib/import-parser'
import type { FieldDef } from '@/types/registration'

type Step = 'upload' | 'preview' | 'importing' | 'result'

interface ImportDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  formId: number
  fields: FieldDef[]
  defaultSource?: string
}

export function ImportDialog({ open, onOpenChange, formId, fields, defaultSource }: ImportDialogProps) {
  const [step, setStep] = useState<Step>('upload')
  const [parseResult, setParseResult] = useState<ParseResult | null>(null)
  const [matches, setMatches] = useState<ColumnMatch[]>([])
  const [errors, setErrors] = useState<Array<{ row: number; message: string }>>([])
  const [source, setSource] = useState(defaultSource || '')
  const importMutation = useImportRecords(formId)

  const reset = () => {
    setStep('upload')
    setParseResult(null)
    setMatches([])
    setErrors([])
    setSource('')
  }

  const handleOpenChange = (open: boolean) => {
    if (!open) reset()
    onOpenChange(open)
  }

  const onDrop = useCallback(
    async (acceptedFiles: File[]) => {
      if (acceptedFiles.length === 0) return
      const file = acceptedFiles[0]

      // Auto-fill source from filename (without extension)
      const nameWithoutExt = file.name.replace(/\.(xlsx|xls|csv)$/i, '')
      setSource(nameWithoutExt)

      try {
        const result = await parseFile(file)
        if (result.totalRows === 0) {
          toast.error('文件为空，请检查文件内容')
          return
        }
        setParseResult(result)
        // Auto-match by label, user can override
        const autoMatches = fields.map((field) => {
          const trimmedHeaders = result.headers.map((h) => h.trim())
          const matchIndex = trimmedHeaders.findIndex((h) => h === field.label.trim())
          return {
            field,
            matchedHeader: matchIndex >= 0 ? result.headers[matchIndex] : null,
          }
        })
        setMatches(autoMatches)
        setStep('preview')
      } catch {
        toast.error('文件解析失败，请检查文件格式')
      }
    },
    [fields]
  )

  const { getRootProps, getInputProps, isDragActive } = useDropzone({
    onDrop,
    accept: {
      'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': ['.xlsx'],
      'application/vnd.ms-excel': ['.xls'],
      'text/csv': ['.csv'],
    },
    multiple: false,
  })

  const handleMatchChange = (fieldKey: string, header: string | null) => {
    setMatches((prev) =>
      prev.map((m) =>
        m.field.key === fieldKey ? { ...m, matchedHeader: header } : m
      )
    )
  }

  const handleImport = async () => {
    if (!parseResult || !source.trim()) return
    setStep('importing')

    const data = buildImportData(parseResult.rows, matches)
    importMutation.mutate({ source: source.trim(), records: data }, {
      onSuccess: (result) => {
        const replaceMsg = result.replaced ? `（已替换「${source}」的 ${result.old_count} 条旧数据）` : ''
        if (result.error_count === 0) {
          toast.success(`成功导入 ${result.success_count} 条数据${replaceMsg}`)
          handleOpenChange(false)
        } else if (result.success_count === 0) {
          toast.error(`导入失败：${result.error_count} 行数据格式错误`)
          setErrors(result.errors)
          setStep('result')
        } else {
          toast.info(`导入完成：${result.success_count} 条成功，${result.error_count} 条失败${replaceMsg}`)
          setErrors(result.errors)
          setStep('result')
        }
      },
      onError: (err) => {
        toast.error(`导入失败: ${err.message}`)
        setStep('preview')
      },
    })
  }

  const matchedCount = matches.filter((m) => m.matchedHeader !== null).length

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent className="max-w-2xl max-h-[80vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>导入数据</DialogTitle>
          <DialogDescription>
            上传 Excel 或 CSV 文件，手动指定列与字段的对应关系
          </DialogDescription>
        </DialogHeader>

        {step === 'upload' && <UploadStep getRootProps={getRootProps} getInputProps={getInputProps} isDragActive={isDragActive} />}
        {step === 'preview' && parseResult && (
          <div className="space-y-4">
            {/* Source input */}
            <div className="space-y-2">
              <label className="text-sm font-medium">来源名称</label>
              <p className="text-xs text-muted-foreground">
                标识数据来源（如学校名称）。再次导入相同来源时将替换旧数据。
              </p>
              <input
                className="flex h-9 w-full rounded-md border border-input bg-background px-3 py-1 text-sm shadow-sm transition-colors placeholder:text-muted-foreground focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring"
                value={source}
                onChange={(e) => setSource(e.target.value)}
                placeholder="如：XX大学、YY学院"
              />
            </div>
            <PreviewStep
              parseResult={parseResult}
              matches={matches}
              matchedCount={matchedCount}
              headers={parseResult.headers}
              onMatchChange={handleMatchChange}
              onImport={handleImport}
              onCancel={() => reset()}
              sourceValid={!!source.trim()}
            />
          </div>
        )}
        {step === 'importing' && <ImportingStep />}
        {step === 'result' && <ResultStep errors={errors} onClose={() => handleOpenChange(false)} />}
      </DialogContent>
    </Dialog>
  )
}

// --- Sub-components ---

function UploadStep({
  getRootProps,
  getInputProps,
  isDragActive,
}: {
  getRootProps: () => Record<string, unknown>
  getInputProps: () => Record<string, unknown>
  isDragActive: boolean
}) {
  return (
    <div
      {...getRootProps()}
      className={`border-2 border-dashed rounded-lg p-12 text-center cursor-pointer transition-colors ${
        isDragActive ? 'border-primary bg-primary/5' : 'border-muted-foreground/25 hover:border-primary/50'
      }`}
    >
      <input {...getInputProps()} />
      <Upload className="h-10 w-10 mx-auto mb-4 text-muted-foreground" />
      <p className="text-sm font-medium">
        {isDragActive ? '释放文件以上传' : '拖拽文件到此处，或点击选择文件'}
      </p>
      <p className="text-xs text-muted-foreground mt-2">
        支持 .xlsx, .xls, .csv 格式
      </p>
    </div>
  )
}

function PreviewStep({
  parseResult,
  matches,
  matchedCount,
  headers,
  onMatchChange,
  onImport,
  onCancel,
  sourceValid,
}: {
  parseResult: ParseResult
  matches: ColumnMatch[]
  matchedCount: number
  headers: string[]
  onMatchChange: (fieldKey: string, header: string | null) => void
  onImport: () => void
  onCancel: () => void
  sourceValid: boolean
}) {
  const previewRows = parseResult.rows.slice(0, 5)
  const activeMatches = matches.filter((m) => m.matchedHeader !== null)

  return (
    <div className="space-y-4">
      {/* Column mapping */}
      <div className="space-y-2">
        <h4 className="text-sm font-medium">列映射</h4>
        <p className="text-xs text-muted-foreground">为每个字段选择对应的 Excel 列</p>
        <div className="grid gap-2">
          {matches.map((m) => (
            <div key={m.field.key} className="flex items-center gap-3">
              <span className="text-sm w-28 shrink-0 truncate" title={m.field.label}>
                {m.field.label}
                {m.field.required && <span className="text-red-500 ml-0.5">*</span>}
              </span>
              <span className="text-muted-foreground text-xs">←</span>
              <CustomSelect
                className="h-8 text-sm flex-1"
                value={m.matchedHeader ?? '__none__'}
                onChange={(v) => onMatchChange(m.field.key, v === '__none__' ? null : v)}
                placeholder="— 不导入 —"
                options={[{ value: '__none__', label: '— 不导入 —' }, ...headers.map(h => ({ value: h, label: h }))]}
              />
              {m.matchedHeader ? (
                <CheckCircle2 className="h-4 w-4 text-green-500 shrink-0" />
              ) : (
                <XCircle className="h-4 w-4 text-muted-foreground/30 shrink-0" />
              )}
            </div>
          ))}
        </div>
        <p className="text-xs text-muted-foreground">
          已匹配 {matchedCount}/{matches.length} 个字段
        </p>
      </div>

      {/* Preview table */}
      {activeMatches.length > 0 && (
        <div className="space-y-2">
          <h4 className="text-sm font-medium">数据预览（前 5 行）</h4>
          <div className="border rounded-md overflow-x-auto">
            <table className="w-full text-xs">
              <thead>
                <tr className="border-b bg-muted/50">
                  {activeMatches.map((m) => (
                    <th key={m.field.key} className="px-3 py-2 text-left font-medium">
                      {m.field.label}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {previewRows.map((row, i) => (
                  <tr key={i} className="border-b last:border-0">
                    {activeMatches.map((m) => (
                      <td key={m.field.key} className="px-3 py-1.5 truncate max-w-[200px]">
                        {String(row[m.matchedHeader!] ?? '')}
                      </td>
                    ))}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}

      <p className="text-sm text-muted-foreground">
        共 {parseResult.totalRows} 行数据待导入
      </p>

      {/* Action buttons */}
      <div className="flex justify-end gap-2">
        <Button variant="outline" onClick={onCancel}>
          取消
        </Button>
        <Button onClick={onImport} disabled={matchedCount === 0 || !sourceValid}>
          确认导入 {parseResult.totalRows} 行数据
        </Button>
      </div>
    </div>
  )
}

function ImportingStep() {
  return (
    <div className="flex flex-col items-center py-8">
      <Loader2 className="h-8 w-8 animate-spin text-primary" />
      <p className="mt-4 text-sm text-muted-foreground">正在导入...</p>
    </div>
  )
}

function ResultStep({
  errors,
  onClose,
}: {
  errors: Array<{ row: number; message: string }>
  onClose: () => void
}) {
  return (
    <div className="space-y-4">
      <div className="space-y-2">
        <h4 className="text-sm font-medium text-destructive">
          以下行导入失败
        </h4>
        <div className="max-h-[200px] overflow-y-auto border rounded-md">
          <table className="w-full text-xs">
            <thead>
              <tr className="border-b bg-muted/50">
                <th className="px-3 py-2 text-left font-medium w-16">行号</th>
                <th className="px-3 py-2 text-left font-medium">错误原因</th>
              </tr>
            </thead>
            <tbody>
              {errors.map((err, i) => (
                <tr key={i} className="border-b last:border-0">
                  <td className="px-3 py-1.5">{err.row}</td>
                  <td className="px-3 py-1.5 text-destructive">{err.message}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
      <div className="flex justify-end">
        <Button onClick={onClose}>关闭</Button>
      </div>
    </div>
  )
}
