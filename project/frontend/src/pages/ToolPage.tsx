import { useParams } from 'react-router-dom'
import { useForm } from 'react-hook-form'
import { zodResolver } from '@hookform/resolvers/zod'
import { Loader2 } from 'lucide-react'
import { toast } from 'sonner'
import { useTool, useToolExecute } from '@/hooks/useTools'
import { buildZodSchema, buildDefaultValues } from '@/lib/schema-builder'
import { InputRenderer } from '@/components/tools/InputRenderer'
import { OutputRenderer } from '@/components/tools/OutputRenderer'
import { CustomToolPage } from '@/pages/CustomToolPage'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'

export function ToolPage() {
  const { toolId } = useParams<{ toolId: string }>()
  const { data: tool, isLoading, error } = useTool(toolId ?? '')
  const mutation = useToolExecute(toolId ?? '')

  if (isLoading) {
    return <ToolPageSkeleton />
  }

  if (error || !tool) {
    return (
      <div className="flex items-center justify-center h-full">
        <p className="text-muted-foreground">工具未找到</p>
      </div>
    )
  }

  if (tool.type === 'custom-page') {
    return <CustomToolPage toolId={toolId!} />
  }

  return <DeclarativeToolForm tool={tool} mutation={mutation} />
}

// Separate component to use hooks after tool loads
import type { ToolManifest, ExecutionResult } from '@/types/tool'
import type { UseMutationResult } from '@tanstack/react-query'

interface DeclarativeToolFormProps {
  tool: ToolManifest
  mutation: UseMutationResult<ExecutionResult, Error, Record<string, unknown>>
}

function DeclarativeToolForm({ tool, mutation }: DeclarativeToolFormProps) {
  const schema = buildZodSchema(tool.inputs)
  const { control, handleSubmit } = useForm<Record<string, unknown>>({
    resolver: zodResolver(schema),
    defaultValues: buildDefaultValues(tool.inputs),
  })

  const onSubmit = (data: Record<string, unknown>) => {
    mutation.mutate(data, {
      onSuccess: () => {
        toast.success('工具执行完成')
      },
      onError: () => {
        toast.error('执行失败，请查看详情')
      },
    })
  }

  return (
    <div className="space-y-6">
      {/* Header */}
      <div>
        <h1 className="text-2xl font-semibold">{tool.name}</h1>
        <p className="text-muted-foreground mt-1">{tool.description}</p>
      </div>

      {/* Form */}
      <div className="rounded-lg border bg-card p-6">
        <form onSubmit={handleSubmit(onSubmit)} className="space-y-4">
          {tool.inputs.map((input) => (
            <InputRenderer key={input.name} input={input} control={control} />
          ))}
          <div className="flex justify-end pt-2">
            <Button type="submit" disabled={mutation.isPending}>
              {mutation.isPending && (
                <Loader2 className="mr-2 h-4 w-4 animate-spin" />
              )}
              {mutation.isPending ? '执行中...' : '运行工具'}
            </Button>
          </div>
        </form>
      </div>

      {/* Results */}
      {mutation.data && (
        <div>
          {mutation.data.success ? (
            <OutputRenderer outputs={mutation.data.outputs} />
          ) : (
            <div className="rounded-lg border border-destructive p-6">
              <p className="text-destructive">
                执行失败：{mutation.data.error ?? '未知错误'}。请检查参数后重试
              </p>
            </div>
          )}
        </div>
      )}

      {/* Error from mutation itself (network error etc.) */}
      {mutation.error && !mutation.data && (
        <div className="rounded-lg border border-destructive p-6">
          <p className="text-destructive">
            执行失败：{mutation.error.message}。请检查参数后重试
          </p>
        </div>
      )}
    </div>
  )
}

function ToolPageSkeleton() {
  return (
    <div className="space-y-6">
      <div>
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-4 w-96 mt-2" />
      </div>
      <div className="rounded-lg border p-6 space-y-4">
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-10 w-full" />
        <Skeleton className="h-10 w-32 ml-auto" />
      </div>
    </div>
  )
}
