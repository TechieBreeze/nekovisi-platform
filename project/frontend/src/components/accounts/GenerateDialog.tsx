import { useState } from 'react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { CustomSelect } from '@/components/ui/select'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import { useRegistrationForms } from '@/hooks/useRegistration'
import { useGenerateAccounts } from '@/hooks/useAccounts'

interface GenerateDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
}

export function GenerateDialog({ open, onOpenChange }: GenerateDialogProps) {
  const [formId, setFormId] = useState<number | ''>('')
  const [prefix, setPrefix] = useState('')
  const [passwordLength, setPasswordLength] = useState(10)
  const [prefixError, setPrefixError] = useState('')

  const { data: forms } = useRegistrationForms()
  const generateAccounts = useGenerateAccounts()

  const validatePrefix = (value: string) => {
    if (value && !/^[a-zA-Z0-9_-]+$/.test(value)) {
      setPrefixError('只能包含字母、数字、下划线和连字符')
      return false
    }
    setPrefixError('')
    return true
  }

  const handleSubmit = () => {
    if (!formId) {
      toast.error('请选择报名表')
      return
    }
    if (!prefix) {
      toast.error('请输入账号前缀')
      return
    }
    if (!validatePrefix(prefix)) return

    generateAccounts.mutate(
      { form_id: formId as number, prefix, password_length: passwordLength },
      {
        onSuccess: (batch) => {
          toast.success(`成功生成 ${batch.account_count} 个账号`)
          onOpenChange(false)
          setFormId('')
          setPrefix('')
          setPasswordLength(10)
        },
        onError: (err) => toast.error(`生成失败: ${err.message}`),
      }
    )
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>生成账号</DialogTitle>
        </DialogHeader>

        <div className="space-y-4 py-2">
          <div className="space-y-2">
            <Label htmlFor="form-select">报名表</Label>
            <CustomSelect
              value={formId ? String(formId) : ''}
              onChange={(v) => setFormId(v ? Number(v) : '')}
              placeholder="选择报名表..."
              options={(forms || []).map(form => ({ value: String(form.id), label: `${form.name} (${form.record_count} 人)` }))}
            />
          </div>

          <div className="space-y-2">
            <Label htmlFor="prefix-input">账号前缀</Label>
            <Input
              id="prefix-input"
              placeholder="如 team"
              value={prefix}
              onChange={(e) => {
                setPrefix(e.target.value)
                validatePrefix(e.target.value)
              }}
            />
            {prefixError && <p className="text-xs text-red-500">{prefixError}</p>}
          </div>

          <div className="space-y-2">
            <Label htmlFor="password-length">密码长度</Label>
            <Input
              id="password-length"
              type="number"
              min={8}
              max={12}
              value={passwordLength}
              onChange={(e) => setPasswordLength(Number(e.target.value))}
            />
          </div>
        </div>

        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>
            取消
          </Button>
          <Button onClick={handleSubmit} disabled={generateAccounts.isPending}>
            {generateAccounts.isPending ? '生成中...' : '生成账号'}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
