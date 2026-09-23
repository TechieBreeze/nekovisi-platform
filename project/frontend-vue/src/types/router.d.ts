declare module 'vue-router' {
  interface RouteMeta {
    /** 公开路由（无需登录），如 /login */
    public?: boolean
    /** 页面标题（顶栏展示） */
    title?: string
  }
}

export {}
