import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

import { apiLogin, apiLogout, apiMe, type LoginPayload } from '@/api/auth'
import { ApiError } from '@/api/http'
import type { User } from '@/types/auth'

/**
 * 认证 Store：
 * - 登录态以后端 httpOnly cookie 为准，前端不持久化任何凭据
 * - 刷新页面后由路由守卫调用 fetchMe() 通过 GET /api/auth/me 恢复登录态
 * - 任意业务请求 401 时，http.ts 的全局处理器会调用 clearSession() 并跳转 /login
 */
export const useAuthStore = defineStore('auth', () => {
  const user = ref<User | null>(null)

  const isAuthenticated = computed(() => user.value !== null)

  let inflight: Promise<User | null> | null = null

  /** 通过 /api/auth/me 恢复登录态；未登录返回 null（并发调用复用同一请求） */
  async function fetchMe(): Promise<User | null> {
    if (user.value) return user.value
    if (inflight) return inflight

    inflight = apiMe()
      .then((u) => {
        user.value = u
        return u
      })
      .catch((err: unknown) => {
        // 仅 401 视为「未登录」；网络错误/5xx 不代表会话失效，抛给守卫放行，避免后端不可达时误踢登录页（审查 B1）
        if ((err as ApiError)?.status === 401) {
          user.value = null
          return null
        }
        throw err
      })
      .finally(() => {
        inflight = null
      })

    return inflight
  }

  async function login(payload: LoginPayload): Promise<User> {
    const u = await apiLogin(payload)
    user.value = u
    return u
  }

  async function logout(): Promise<void> {
    try {
      await apiLogout()
    } catch {
      // 登出接口异常不阻塞本地清理
    }
    clearSession()
  }

  /** 清空本地会话状态（登录态以服务端 cookie 为准，无需通知后端） */
  function clearSession(): void {
    user.value = null
  }

  return { user, isAuthenticated, fetchMe, login, logout, clearSession }
})
