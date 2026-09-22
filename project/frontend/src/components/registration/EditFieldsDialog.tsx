import { useState } from 'react'
import { toast } from 'sonner'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogDescription,
} from '@/components/ui/dialog'
import { Button } from '@/components/ui/button'
import { FieldEditor } from '@/components/registration/FieldEditor'
import { useUpdateForm } from '@/hooks/useRegistration'
import type { FieldDef } from '@/types/registration'

interface EditFieldsDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  formId: number
  formName: string
  fields: FieldDef[]
}

export function EditFieldsDialog({ open, onOpenChange, formId, formName, fields: initialFields }: EditFieldsDialogProps) {
  const [fields, setFields] = useState<FieldDef[]>(initialFields)
  const updateForm = useUpdateForm(formId)

  const handleOpenChange = (open: boolean) => {
    if (!open) setFields(initialFields)
    onOpenChange(open)
  }

  const handleSave = () => {
    if (fields.length === 0) {
      toast.error('至少需要一个字段')
      return
    }
    if (fields.some((f) => !f.label.trim())) {
      toast.error('字段名称不能为空')
      return
    }
    updateForm.mutate(
      { fields },
      {
        onSuccess: () => {
          toast.success('字段已更新')
          onOpenChange(false)
        },
        onError: (err) => toast.error(`更新失败: ${err.message}`),
      }
    )
  }

  return (
    <Dialog open={open} onOpenChange={handleOpenChange}>
      <DialogContent className="max-w-2xl max-h-[80vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>编辑字段 — {formName}</DialogTitle>
          <DialogDescription>
            增删改报名表的列定义。修改后已有数据不会丢失。
          </DialogDescription>
        </DialogHeader>

        <FieldEditor fields={fields} onChange={setFields} />

        <div className="flex justify-end gap-2 pt-2">
          <Button variant="outline" onClick={() => handleOpenChange(false)}>
            取消
          </Button>
          <Button onClick={handleSave} disabled={updateForm.isPending}>
            {updateForm.isPending ? '保存中...' : '保存'}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  )
}
