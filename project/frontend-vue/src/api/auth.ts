import type { User } from '@/types/auth'

import { request } from './http'

/**
 * 认证相关 API（契约固定，后端并行实现中，勿改）：
 * - POST /api/auth/login  请求 {username, password}，成功 200 返回 {id, username, role} 并种 httpOnly cookie
 * - POST /api/auth/logout
 * - GET  /api/auth/me     返回 {id, username, role}，未登录 401 {detail: "未登录"}
 */

export interface LoginPayload {
  username: string
  password: string
}

export function apiLogin(payload: LoginPayload): Promise<User> {
  return request<User>('/api/auth/login', {
    method: 'POST',
    body: JSON.stringify(payload),
    skipAuthRedirect: true,
  })
}

export function apiLogout(): Promise<void> {
  return request<void>('/api/auth/logout', {
    method: 'POST',
    skipAuthRedirect: true,
  })
}

export function apiMe(): Promise<User> {
  return request<User>('/api/auth/me', { skipAuthRedirect: true })
}
