import { useState } from 'react'
import { useParams, useNavigate } from 'react-router-dom'
import { Plus, FileText, Save, ArrowLeft, Table as TableIcon, Database, Settings } from 'lucide-react'
import { toast } from 'sonner'
import { Button } from '@/components/ui/button'
import {
  useRegistrationForms,
  useRegistrationForm,
  useCreateTemplate,
  useDeleteRecords,
} from '@/hooks/useRegistration'
import { CreateFormDialog } from '@/components/registration/CreateFormDialog'
import { RegistrationTable } from '@/components/registration/RegistrationTable'
import { ExportButton } from '@/components/registration/ExportButton'
import { SourcesTab } from '@/components/registration/SourcesTab'
import { AddRecordDialog } from '@/components/registration/AddRecordDialog'
import { EditFieldsDialog } from '@/components/registration/EditFieldsDialog'
import type { RegistrationForm as RegForm } from '@/types/registration'

export function Registration() {
  const { formId } = useParams<{ formId: string }>()
  const parsedFormId = formId ? Number(formId) : undefined

  if (parsedFormId) {
    return <FormDetailView formId={parsedFormId} />
  }

  return <FormListView />
}

function FormListView() {
  const [dialogOpen, setDialogOpen] = useState(false)
  const { data: forms, isLoading } = useRegistrationForms()
  const createTemplate = useCreateTemplate()
  const navigate = useNavigate()

  const handleSaveAsTemplate = (form: RegForm) => {
    const name = prompt('模板名称:', `${form.name} 模板`)
    if (!name) return
    createTemplate.mutate(
      { name, fields: form.fields },
      {
        onSuccess: () => toast.success('已保存为模板'),
        onError: (err) => toast.error(`保存失败: ${err.message}`),
      }
    )
  }

  if (isLoading) {
    return <div className="p-4 text-sm text-slate-500">加载中...</div>
  }

  return (
    <div className="space-y-6">
      <div className="flex items-center justify-between">
        <h2 className="text-2xl font-bold">报名管理</h2>
        <Button onClick={() => setDialogOpen(true)}>
          <Plus className="h-4 w-4 mr-1" />
          新建报名表
        </Button>
      </div>

      {!forms || forms.length === 0 ? (
        <div className="text-center py-16 text-slate-500">
          <FileText className="h-12 w-12 mx-auto mb-4 opacity-50" />
          <p className="text-lg font-medium">暂无报名表</p>
          <p className="text-sm mt-1">创建一个报名表开始管理选手信息</p>
        </div>
      ) : (
        <div className="grid gap-4 md:grid-cols-2 lg:grid-cols-3">
          {forms.map((form) => (
            <div key={form.id} className="rounded-lg border p-4 hover:shadow-sm transition-shadow">
              <h3 className="font-semibold text-lg">{form.name}</h3>
              <div className="mt-2 text-sm text-slate-500 space-y-1">
                <p>{form.fields.length} 个字段</p>
                <p>{form.record_count} 条记录</p>
                <p>创建于 {new Date(form.created_at).toLocaleDateString()}</p>
              </div>
              <div className="mt-3 flex gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  onClick={() => navigate(`/registration/${form.id}`)}
                >
                  <TableIcon className="h-3 w-3 mr-1" />
                  管理数据
                </Button>
                <Button variant="ghost" size="sm" onClick={() => handleSaveAsTemplate(form)}>
                  <Save className="h-3 w-3 mr-1" />
                  保存为模板
                </Button>
              </div>
            </div>
          ))}
        </div>
      )}

      <CreateFormDialog open={dialogOpen} onOpenChange={setDialogOpen} />
    </div>
  )
}

function FormDetailView({ formId }: { formId: number }) {
  const { data: form, isLoading } = useRegistrationForm(formId)
  const deleteRecords = useDeleteRecords(formId)
  const navigate = useNavigate()
  const [globalFilter, setGlobalFilter] = useState('')
  const [addOpen, setAddOpen] = useState(false)
  const [editFieldsOpen, setEditFieldsOpen] = useState(false)
  const [activeTab, setActiveTab] = useState<'summary' | 'sources'>('summary')

  if (isLoading || !form) {
    return <div className="p-4 text-sm text-slate-500">加载中...</div>
  }

  const handleDeleteRecords = (ids: number[]) => {
    deleteRecords.mutate(ids, {
      onSuccess: () => toast.success(`已删除 ${ids.length} 条记录`),
      onError: (err) => toast.error(`删除失败: ${err.message}`),
    })
  }

  return (
    <div className="h-full flex flex-col gap-4">
      <div className="flex items-center justify-between shrink-0">
        <div className="flex items-center gap-3">
          <Button variant="ghost" size="sm" onClick={() => navigate('/registration')}>
            <ArrowLeft className="h-4 w-4 mr-1" />
            返回
          </Button>
          <h2 className="text-2xl font-bold">{form.name}</h2>
        </div>
        <div className="flex items-center gap-2">
          <Button variant="outline" size="sm" onClick={() => setEditFieldsOpen(true)}>
            <Settings className="h-4 w-4 mr-1" />
            编辑字段
          </Button>
          <Button size="sm" onClick={() => setAddOpen(true)}>
            <Plus className="h-4 w-4 mr-1" />
            添加选手
          </Button>
          <ExportButton formId={formId} formName={form.name} />
        </div>
      </div>

      {/* Tab navigation */}
      <div className="flex gap-1 border-b shrink-0">
        <button
          className={`px-4 py-2 text-sm font-medium border-b-2 transition-colors cursor-pointer ${
            activeTab === 'summary'
              ? 'border-primary text-primary'
              : 'border-transparent text-muted-foreground hover:text-foreground'
          }`}
          onClick={() => setActiveTab('summary')}
        >
          <TableIcon className="h-4 w-4 inline mr-1.5" />
          汇总表
        </button>
        <button
          className={`px-4 py-2 text-sm font-medium border-b-2 transition-colors cursor-pointer ${
            activeTab === 'sources'
              ? 'border-primary text-primary'
              : 'border-transparent text-muted-foreground hover:text-foreground'
          }`}
          onClick={() => setActiveTab('sources')}
        >
          <Database className="h-4 w-4 inline mr-1.5" />
          数据来源{form.sources.length > 0 ? ` (${form.sources.length})` : ''}
        </button>
      </div>

      {/* Tab content */}
      <div className="flex-1 overflow-auto min-h-0">
        {activeTab === 'summary' && (
          <RegistrationTable
            form={form}
            globalFilter={globalFilter}
            onGlobalFilterChange={setGlobalFilter}
            onDeleteRecords={handleDeleteRecords}
          />
        )}

        {activeTab === 'sources' && (
          <SourcesTab form={form} formId={formId} />
        )}
      </div>

      <AddRecordDialog
        open={addOpen}
        onOpenChange={setAddOpen}
        formId={formId}
        fields={form.fields}
        sources={form.sources}
      />

      <EditFieldsDialog
        open={editFieldsOpen}
        onOpenChange={setEditFieldsOpen}
        formId={formId}
        formName={form.name}
        fields={form.fields}
      />
    </div>
  )
}
