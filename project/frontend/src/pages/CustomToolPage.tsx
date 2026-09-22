import { useEffect, useState } from 'react'
import { Skeleton } from '@/components/ui/skeleton'

interface CustomToolPageProps {
  toolId: string
}

export function CustomToolPage({ toolId }: CustomToolPageProps) {
  const [Component, setComponent] = useState<React.ComponentType | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    setComponent(null)
    setError(null)
    const url = `/api/tools/${toolId}/page`
    import(/* @vite-ignore */ url)
      .then(mod => setComponent(() => mod.default))
      .catch(err => setError(`自定义页面加载失败: ${err.message}`))
  }, [toolId])

  if (error) {
    return (
      <div className="text-center py-12">
        <p className="text-destructive">{error}</p>
      </div>
    )
  }

  if (!Component) {
    return (
      <div className="space-y-4">
        <Skeleton className="h-8 w-48" />
        <Skeleton className="h-64 w-full" />
      </div>
    )
  }

  return <Component />
}
