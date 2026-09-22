import { useEffect, useState } from 'react'
import { fetchAPI } from '../lib/api'

interface HealthResponse {
  status: string
  version: string
}

export function Home() {
  const [health, setHealth] = useState<HealthResponse | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    // Calls /api/health via the API client
    fetchAPI<HealthResponse>('/health')
      .then(setHealth)
      .catch(() => setError('后端未连接'))
  }, [])

  return (
    <div>
      <h1 className="text-3xl font-bold mb-2">ContestHelper</h1>
      <p className="text-slate-500 mb-6">ACM 校赛办赛助手</p>

      <div className="rounded-lg border bg-white p-6 shadow-sm">
        <h2 className="text-lg font-semibold mb-2">系统状态</h2>
        {health ? (
          <p className="text-green-600">
            后端已连接 — {health.status} (v{health.version})
          </p>
        ) : error ? (
          <p className="text-amber-600">{error}</p>
        ) : (
          <p className="text-slate-400">检查中...</p>
        )}
      </div>
    </div>
  )
}
