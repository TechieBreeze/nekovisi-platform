/** 登录用户信息（与后端 /api/auth/login、/api/auth/me 契约一致） */
export interface User {
  id: number | string
  username: string
  role: string
}
