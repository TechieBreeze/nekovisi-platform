import { useState } from 'react'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { z } from 'zod'
import { Loader2, Plus, Plug, Pencil, Trash2, Server } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
  DialogFooter,
} from '@/components/ui/dialog'
import {
  AlertDialog,
  AlertDialogTrigger,
  AlertDialogContent,
  AlertDialogHeader,
  AlertDialogTitle,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogAction,
  AlertDialogCancel,
} from '@/components/ui/alert-dialog'
import {
  useOjConfigs,
  useCreateOjConfig,
  useUpdateOjConfig,
  useDeleteOjConfig,
  useTestOjConnection,
  useActivateOjConfig,
} from '@/hooks/useAccounts'
import type { OjConfig } from '@/types/account'

const ojConfigSchema = z.object({
  name: z.string().min(1, '名称不能为空'),
  base_url: z.string().min(1, 'URL 不能为空').regex(/^https?:\/\//, '必须以 http:// 或 https:// 开头'),
  username: z.string().min(1, '用户名不能为空'),
  password: z.string(),
})

type OjConfigFormData = z.infer<typeof ojConfigSchema>

export function OjSettings() {
  const { data: configs, isLoading } = useOjConfigs()
  const createConfig = useCreateOjConfig()
  const updateConfig = useUpdateOjConfig()
  const deleteConfig = useDeleteOjConfig()
  const testConnection = useTestOjConnection()
  const activateConfig = useActivateOjConfig()

  const [dialogOpen, setDialogOpen] = useState(false)
  const [editingConfig, setEditingConfig] = useState<OjConfig | null>(null)
  const [testingId, setTestingId] = useState<number | null>(null)
  const [testResult, setTestResult] = useState<Record<number, { success: boolean; message: string }>>({})

  const form = useForm<OjConfigFormData>({
    resolver: zodResolver(ojConfigSchema),
    defaultValues: { name: '', base_url: '', username: '', password: '' },
  })

  function openCreate() {
    setEditingConfig(null)
    form.reset({ name: '', base_url: '', username: '', password: '' })
    setDialogOpen(true)
  }

  function openEdit(config: OjConfig) {
    setEditingConfig(config)
    form.reset({
      name: config.name,
      base_url: config.base_url,
      username: config.username,
      password: '',
    })
    setDialogOpen(true)
  }

  async function onSubmit(data: OjConfigFormData) {
    if (editingConfig) {
      const updateData = data.password
        ? data
        : { name: data.name, base_url: data.base_url, username: data.username }
      await updateConfig.mutateAsync({ id: editingConfig.id, data: updateData })
      toast.success('OJ 配置已更新')
    } else {
      if (!data.password) {
        form.setError('password', { message: '密码不能为空' })
        return
      }
      await createConfig.mutateAsync({ ...data, oj_type: 'domjudge' })
      toast.success('OJ 配置已添加')
    }
    setDialogOpen(false)
  }

  async function handleTest(id: number) {
    setTestingId(id)
    setTestResult((prev) => ({ ...prev, [id]: undefined! }))
    try {
      const raw: any = await testConnection.mutateAsync(id)
      // Backend returns {ok: true, data: {...}} or {ok: false, error: "..."}
      if (raw.ok) {
        const version = raw.data?.domjudge?.version || raw.data?.name || 'OK'
        setTestResult((prev) => ({ ...prev, [id]: { success: true, message: `连接成功 — ${version}` } }))
      } else {
        setTestResult((prev) => ({ ...prev, [id]: { success: false, message: raw.error || '连接失败' } }))
      }
    } catch (err) {
      setTestResult((prev) => ({
        ...prev,
        [id]: { success: false, message: err instanceof Error ? err.message : '未知错误' },
      }))
    } finally {
      setTestingId(null)
    }
  }

  async function handleDelete(id: number) {
    await deleteConfig.mutateAsync(id)
    toast.success('OJ 配置已删除')
  }

  if (isLoading) {
    return (
      <div className="flex items-center justify-center h-64">
        <Loader2 className="h-6 w-6 animate-spin text-slate-400" />
      </div>
    )
  }

  return (
    <div className="h-full overflow-auto space-y-6">
      <div className="flex items-center justify-between">
        <h1 className="text-2xl font-semibold">OJ 配置</h1>
      </div>

      {configs && configs.length === 0 ? (
        <div className="rounded-lg border border-dashed p-8 text-center text-slate-500">
          <Server className="mx-auto h-10 w-10 text-slate-300 mb-3" />
          <p>暂无 OJ 配置，点击下方按钮添加</p>
        </div>
      ) : (
        <div className="grid gap-4 md:grid-cols-2">
          {configs?.map((config) => (
            <OjConfigCard
              key={config.id}
              config={config}
              testing={testingId === config.id}
              testResult={testResult[config.id]}
              onTest={() => handleTest(config.id)}
              onEdit={() => openEdit(config)}
              onDelete={() => handleDelete(config.id)}
              onActivate={() => activateConfig.mutate(config.id, { onSuccess: () => toast.success(`已激活「${config.name}」`) })}
            />
          ))}
        </div>
      )}

      <Button variant="outline" onClick={openCreate} className="w-full">
        <Plus className="h-4 w-4 mr-2" />
        添加 OJ 实例
      </Button>

      {/* Create/Edit Dialog */}
      <Dialog open={dialogOpen} onOpenChange={setDialogOpen}>
        <DialogContent>
          <DialogHeader>
            <DialogTitle>{editingConfig ? '编辑 OJ 配置' : '添加 OJ 实例'}</DialogTitle>
          </DialogHeader>
          <form onSubmit={form.handleSubmit(onSubmit)} className="space-y-4">
            <div className="space-y-2">
              <Label htmlFor="name">名称</Label>
              <Input id="name" placeholder="例如：校赛 DOMjudge" {...form.register('name')} />
              {form.formState.errors.name && (
                <p className="text-sm text-red-500">{form.formState.errors.name.message}</p>
              )}
            </div>
            <div className="space-y-2">
              <Label htmlFor="base_url">Base URL</Label>
              <Input id="base_url" placeholder="https://domjudge.example.com" {...form.register('base_url')} />
              {form.formState.errors.base_url && (
                <p className="text-sm text-red-500">{form.formState.errors.base_url.message}</p>
              )}
            </div>
            <div className="space-y-2">
              <Label htmlFor="username">用户名</Label>
              <Input id="username" placeholder="admin" {...form.register('username')} />
              {form.formState.errors.username && (
                <p className="text-sm text-red-500">{form.formState.errors.username.message}</p>
              )}
            </div>
            <div className="space-y-2">
              <Label htmlFor="password">密码</Label>
              <Input id="password" type="password" placeholder="••••••••" {...form.register('password')} />
              {form.formState.errors.password && (
                <p className="text-sm text-red-500">{form.formState.errors.password.message}</p>
              )}
              {editingConfig && (
                <p className="text-xs text-slate-400">留空则不修改密码</p>
              )}
            </div>
            <DialogFooter>
              <Button type="submit" disabled={createConfig.isPending || updateConfig.isPending}>
                {(createConfig.isPending || updateConfig.isPending) && (
                  <Loader2 className="h-4 w-4 mr-2 animate-spin" />
                )}
                {editingConfig ? '保存' : '添加'}
              </Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </div>
  )
}

// ─── OJ Config Card ────────────────────────────────────────────────

interface OjConfigCardProps {
  config: OjConfig
  testing: boolean
  testResult?: { success: boolean; message: string }
  onTest: () => void
  onEdit: () => void
  onDelete: () => void
  onActivate: () => void
}

function OjConfigCard({ config, testing, testResult, onTest, onEdit, onDelete, onActivate }: OjConfigCardProps) {
  return (
    <div className={`rounded-lg border bg-white shadow-sm overflow-hidden ${config.is_active ? 'border-slate-300' : ''}`}>
      {/* Header */}
      <div className="px-5 py-4 border-b bg-slate-50/50 flex items-center justify-between">
        <div className="flex items-center gap-3">
          <div className={`h-9 w-9 rounded-lg flex items-center justify-center ${config.is_active ? 'bg-green-600' : 'bg-slate-900'}`}>
            <Server className="h-4 w-4 text-white" />
          </div>
          <div>
            <h3 className="font-semibold text-sm">{config.name}</h3>
            <span className="text-xs text-muted-foreground uppercase tracking-wide">{config.oj_type}</span>
          </div>
        </div>
        <div className="flex items-center gap-2">
          {config.is_active ? (
            <span className="text-xs px-2 py-1 rounded-full font-medium bg-green-100 text-green-700">● 已激活</span>
          ) : (
            <Button variant="outline" size="sm" className="h-7 text-xs" onClick={onActivate}>激活</Button>
          )}
          {testResult && (
            <span className={`text-xs px-2 py-1 rounded-full font-medium ${testResult.success ? 'bg-green-100 text-green-700' : 'bg-red-100 text-red-700'}`}>
              {testResult.success ? '● 已连接' : '● 连接失败'}
            </span>
          )}
        </div>
      </div>

      {/* Body */}
      <div className="px-5 py-4 space-y-3">
        <div className="grid grid-cols-2 gap-3 text-sm">
          <div>
            <p className="text-xs text-muted-foreground mb-0.5">Base URL</p>
            <p className="font-mono text-xs bg-slate-50 px-2 py-1 rounded truncate">{config.base_url}</p>
          </div>
          <div>
            <p className="text-xs text-muted-foreground mb-0.5">认证信息</p>
            <p className="text-xs"><span className="text-slate-600">{config.username}</span> <span className="text-slate-400">/ ••••••••</span></p>
          </div>
        </div>

        {testResult && !testResult.success && (
          <div className="text-xs text-red-600 bg-red-50 px-3 py-2 rounded">
            {testResult.message}
          </div>
        )}
        {testResult && testResult.success && (
          <div className="text-xs text-green-700 bg-green-50 px-3 py-2 rounded">
            {testResult.message}
          </div>
        )}
      </div>

      {/* Footer */}
      <div className="px-5 py-3 border-t bg-slate-50/30 flex items-center gap-2">
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={onTest} disabled={testing}>
          {testing ? <Loader2 className="h-3 w-3 mr-1 animate-spin" /> : <Plug className="h-3 w-3 mr-1" />}
          测试连接
        </Button>
        <Button variant="outline" size="sm" className="h-7 text-xs" onClick={onEdit}>
          <Pencil className="h-3 w-3 mr-1" />
          编辑
        </Button>
        <div className="flex-1" />
        <AlertDialog>
          <AlertDialogTrigger asChild>
            <Button variant="ghost" size="sm" className="h-7 text-xs text-destructive hover:text-destructive">
              <Trash2 className="h-3 w-3 mr-1" />
              删除
            </Button>
          </AlertDialogTrigger>
          <AlertDialogContent>
            <AlertDialogHeader>
              <AlertDialogTitle>确定删除此 OJ 配置？</AlertDialogTitle>
              <AlertDialogDescription>
                删除后将无法恢复，已推送的账号不受影响。
              </AlertDialogDescription>
            </AlertDialogHeader>
            <AlertDialogFooter>
              <AlertDialogCancel>取消</AlertDialogCancel>
              <AlertDialogAction onClick={onDelete}>确定删除</AlertDialogAction>
            </AlertDialogFooter>
          </AlertDialogContent>
        </AlertDialog>
      </div>
    </div>
  )
}
