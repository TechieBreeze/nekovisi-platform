import { useState } from 'react'
import { toast } from 'sonner'
import { Dialog, DialogContent, DialogHeader, DialogTitle, DialogFooter } from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { FieldEditor } from './FieldEditor'
import { TemplateSelector } from './TemplateSelector'
import { useCreateForm } from '@/hooks/useRegistration'
import type { FieldDef } from '@/types/registration'

interface CreateFormDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
}

export function CreateFormDialog({ open, onOpenChange }: CreateFormDialogProps) {
  const [name, setName] = useState('')
  const [fields, setFields] = useState<FieldDef[]>([])
  const createForm = useCreateForm()

  const handleSubmit = () => {
    if (!name.trim()) {
      toast.error('请输入报名表名称')
      return
    }
    if (fields.length === 0) {
      toast.error('请至少添加一个字段')
      return
    }
    // 检查字段名是否都填写
    const emptyLabel = fields.find((f) => !f.label.trim())
    if (emptyLabel) {
      toast.error('所有字段名称不能为空')
      return
    }
    createForm.mutate(
      { name: name.trim(), fields },
      {
        onSuccess: () => {
          toast.success('报名表已创建')
          onOpenChange(false)
          setName('')
          setFields([])
        },
        onError: (err) => {
          toast.error(`创建失败: ${err.message}`)
        },
      }
    )
  }

  const handleTemplateSelect = (templateFields: FieldDef[]) => {
    setFields(templateFields)
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-2xl max-h-[80vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>新建报名表</DialogTitle>
        </DialogHeader>
        <div className="space-y-4">
          <div className="space-y-1">
            <label className="text-sm font-medium">报名表名称</label>
            <Input
              placeholder="例如：2024 校赛报名"
              value={name}
              onChange={(e) => setName(e.target.value)}
            />
          </div>
          <TemplateSelector onSelect={handleTemplateSelect} />
          <FieldEditor fields={fields} onChange={setFields} />
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>取消</Button>
          <Button onClick={handleSubmit} disabled={createForm.isPending}>
            {createForm.isPending ? '创建中...' : '创建'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
