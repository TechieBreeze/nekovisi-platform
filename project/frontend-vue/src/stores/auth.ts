import { defineStore } from 'pinia'
import { computed, ref } from 'vue'

import { apiLogin, apiLogout, apiMe, type LoginPayload } from '@/api/auth'
// 只引冻结缓存这个零依赖小模块，而不是整个 api/registration（那会把
// vue-sonner / http 拖进 store 依赖图，且极易与 api 层成环）
import { clearFrozenForms } from '@/api/formFreezeStore'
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
    // 冻结状态缓存是模块级的，登出后不整页刷新 → 换账号登入会带着上一个会话的
    // 冻结状态走（表 id 在不同账号下可能指向别人的表），误判成不可写。
    clearFrozenForms()
  }

  return { user, isAuthenticated, fetchMe, login, logout, clearSession }
})
