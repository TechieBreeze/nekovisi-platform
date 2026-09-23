# Nekovisi 平台 · 新前端（Vue 3）

基于 Vue 3 + TypeScript + Vite + Pinia + Vue Router + Tailwind CSS 4 的新前端骨架，替换即将废弃的 `project/frontend/`（React 19 旧版，保留不动）。

## 技术选型

- **Vue 3.5** + `<script setup>` + TypeScript（strict）
- **Vite 7** + `@vitejs/plugin-vue` + `vue-tsc`（构建时类型检查）
- **Pinia**（认证 Store）
- **Vue Router 4**（路由守卫）
- **Tailwind CSS 4**（`@tailwindcss/vite`，CSS-first 主题变量）
- **shadcn-vue 风格组件**：组件即源码，位于 `src/components/ui/`，按需创建（button / input / label / card），无全家桶 UI 库
- **lucide-vue-next**：图标
- **npm 镜像**：`registry.npmmirror.com`（见 `.npmrc`）

## 快速开始

```bash
npm install
npm run dev        # http://localhost:5173，/api 代理到 http://localhost:8800
npm run build      # vue-tsc --build && vite build，产出 dist/
npm run preview    # 预览构建产物
```

## 目录结构

```
src/
├── api/            # fetch 封装（http.ts）与业务 API（auth.ts）
├── components/ui/  # shadcn-vue 风格组件（组件即源码）
├── layouts/        # 布局壳（DefaultLayout：侧边栏+顶栏+内容区）
├── lib/            # 工具（cn）
├── router/         # 路由与守卫
├── stores/         # Pinia（认证）
├── types/          # 类型定义与 vue-router meta 增强
└── views/          # 页面（Login / Home / Placeholder）
```

## 鉴权约定（与后端契约一致，勿改）

- `POST /api/auth/login` → `{id, username, role}`，并种 httpOnly cookie（同源自动携带）
- `POST /api/auth/logout`
- `GET /api/auth/me` → 未登录 401 `{detail: "未登录"}`
- 除 `/api/health`、`/api/auth/login` 外，所有 `/api/*` 均需登录，未登录 401
- 前端行为：API 401 统一清空会话并跳转 `/login`（保留 redirect 回跳）；刷新页面经路由守卫调用 `/api/auth/me` 恢复登录态
