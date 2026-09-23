/**
 * fetch 封装：
 * - 同源请求默认携带 cookie（credentials: 'same-origin'），httpOnly 会话 cookie 浏览器自动携带
 * - 非 2xx 抛出 ApiError（携带 HTTP 状态码与后端 detail 字段）
 * - 401 统一触发 onUnauthorized（由路由层注册：清空会话并跳转 /login），
 *   可通过 skipAuthRedirect 跳过（登录失败、登出、路由守卫恢复会话等场景）
 */

const BASE_URL = import.meta.env.VITE_API_BASE ?? ''

export interface ApiErrorBody {
  detail?: string
}

export class ApiError extends Error {
  status: number
  detail?: string

  constructor(status: number, detail?: string) {
    super(detail || `请求失败（HTTP ${status}）`)
    this.name = 'ApiError'
    this.status = status
    this.detail = detail
  }
}

export interface RequestOptions extends RequestInit {
  /** 401 时不触发全局跳转登录（默认 false） */
  skipAuthRedirect?: boolean
}

type UnauthorizedHandler = () => void

let unauthorizedHandler: UnauthorizedHandler | null = null

/** 注册 401 全局处理器（路由层调用：清空会话并跳转 /login） */
export function setUnauthorizedHandler(handler: UnauthorizedHandler): void {
  unauthorizedHandler = handler
}

async function parseBody<T>(res: Response): Promise<T> {
  const text = await res.text()
  if (!text) return undefined as T
  try {
    return JSON.parse(text) as T
  } catch {
    return text as unknown as T
  }
}

export async function request<T = unknown>(path: string, options: RequestOptions = {}): Promise<T> {
  const { skipAuthRedirect = false, headers, ...rest } = options

  let res: Response
  try {
    res = await fetch(`${BASE_URL}${path}`, {
      credentials: 'same-origin',
      headers: {
        'Content-Type': 'application/json',
        ...headers,
      },
      ...rest,
    })
  } catch {
    throw new ApiError(0, '网络错误，请检查网络后重试')
  }

  const body = await parseBody<T>(res)

  if (!res.ok) {
    const detail = (body as ApiErrorBody | null)?.detail
    if (res.status === 401 && !skipAuthRedirect) {
      try {
        unauthorizedHandler?.()
      } catch {
        // 忽略处理器自身异常，不阻断请求流程
      }
    }
    throw new ApiError(res.status, detail)
  }

  return body
}
