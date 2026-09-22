import { useState } from 'react'
import { Plus, Pencil, Trash2, FileText } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import {
  Table,
  TableHeader,
  TableBody,
  TableRow,
  TableHead,
  TableCell,
} from '@/components/ui/table'
import { FieldEditor } from '@/components/registration/FieldEditor'
import {
  useTemplates,
  useCreateTemplate,
  useUpdateTemplate,
  useDeleteTemplate,
} from '@/hooks/useRegistration'
import type { FieldDef, FieldTemplate } from '@/types/registration'

export function Templates() {
  const { data: templates, isLoading } = useTemplates()
  const createTemplate = useCreateTemplate()
  const updateTemplate = useUpdateTemplate()
  const deleteTemplate = useDeleteTemplate()
  const [editingTemplate, setEditingTemplate] = useState<FieldTemplate | null>(null)
  const [creating, setCreating] = useState(false)
  const [editName, setEditName] = useState('')
  const [editFields, setEditFields] = useState<FieldDef[]>([])

  const handleStartCreate = () => {
    setCreating(true)
    setEditingTemplate(null)
    setEditName('')
    setEditFields([{ key: `field_${Date.now()}`, label: '', type: 'text', required: false }])
  }

  const handleStartEdit = (tpl: FieldTemplate) => {
    setEditingTemplate(tpl)
    setCreating(false)
    setEditName(tpl.name)
    setEditFields([...tpl.fields])
  }

  const handleClose = () => {
    setEditingTemplate(null)
    setCreating(false)
  }

  const handleSave = () => {
    if (!editName.trim()) {
      toast.error('模板名称不能为空')
      return
    }
    if (editFields.length === 0 || editFields.some((f) => !f.label.trim())) {
      toast.error('字段不能为空')
      return
    }

    if (creating) {
      createTemplate.mutate(
        { name: editName.trim(), fields: editFields },
        {
          onSuccess: () => { toast.success('模板已创建'); handleClose() },
          onError: (err) => toast.error(`创建失败: ${err.message}`),
        }
      )
    } else if (editingTemplate) {
      updateTemplate.mutate(
        { id: editingTemplate.id, name: editName.trim(), fields: editFields },
        {
          onSuccess: () => { toast.success('模板已更新'); handleClose() },
          onError: (err) => toast.error(`更新失败: ${err.message}`),
        }
      )
    }
  }

  const handleDelete = (tpl: FieldTemplate) => {
    if (!window.confirm(`确定删除模板「${tpl.name}」？`)) return
    deleteTemplate.mutate(tpl.id, {
      onSuccess: () => toast.success('模板已删除'),
      onError: (err) => toast.error(`删除失败: ${err.message}`),
    })
  }

  if (isLoading) {
    return <div className="p-4 text-sm text-slate-500">加载中...</div>
  }

  return (
    <div className="h-full overflow-auto space-y-6">
      <div className="flex items-center justify-between">
        <h2 className="text-2xl font-bold">模板管理</h2>
        <Button onClick={handleStartCreate}>
          <Plus className="h-4 w-4 mr-1" />
          新建模板
        </Button>
      </div>

      {!templates || templates.length === 0 ? (
        <div className="text-center py-16 text-slate-500">
          <FileText className="h-12 w-12 mx-auto mb-4 opacity-50" />
          <p className="text-lg font-medium">暂无模板</p>
          <p className="text-sm mt-1">创建模板以便快速新建报名表</p>
        </div>
      ) : (
        <div className="rounded-md border">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>模板名称</TableHead>
                <TableHead>字段数</TableHead>
                <TableHead>类型</TableHead>
                <TableHead className="w-[120px] text-right">操作</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {templates.map((tpl) => (
                <TableRow key={tpl.id}>
                  <TableCell className="font-medium">{tpl.name}</TableCell>
                  <TableCell>{tpl.fields.length} 个字段</TableCell>
                  <TableCell>
                    <span className={`text-xs px-2 py-0.5 rounded ${tpl.is_builtin ? 'bg-blue-100 text-blue-700' : 'bg-slate-100 text-slate-600'}`}>
                      {tpl.is_builtin ? '预设' : '自定义'}
                    </span>
                  </TableCell>
                  <TableCell className="text-right">
                    <div className="flex justify-end gap-1">
                      <Button variant="ghost" size="sm" className="h-7" onClick={() => handleStartEdit(tpl)}>
                        <Pencil className="h-3.5 w-3.5" />
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        className="h-7 text-destructive hover:text-destructive"
                        onClick={() => handleDelete(tpl)}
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
      )}

      {/* Edit/Create Dialog */}
      <Dialog open={creating || !!editingTemplate} onOpenChange={(open) => { if (!open) handleClose() }}>
        <DialogContent className="max-w-2xl max-h-[80vh] overflow-y-auto">
          <DialogHeader>
            <DialogTitle>{creating ? '新建模板' : `编辑模板 — ${editingTemplate?.name}`}</DialogTitle>
          </DialogHeader>

          <div className="space-y-4">
            <div className="space-y-1.5">
              <label className="text-sm font-medium">模板名称</label>
              <Input
                value={editName}
                onChange={(e) => setEditName(e.target.value)}
                placeholder="如：ICPC 三人队伍"
              />
            </div>

            <div className="space-y-1.5">
              <label className="text-sm font-medium">字段定义</label>
              <FieldEditor fields={editFields} onChange={setEditFields} />
            </div>

            <div className="flex justify-end gap-2">
              <Button variant="outline" onClick={handleClose}>取消</Button>
              <Button onClick={handleSave}>
                {creating ? '创建' : '保存'}
              </Button>
            </div>
          </div>
        </DialogContent>
      </Dialog>
    </div>
  )
}
