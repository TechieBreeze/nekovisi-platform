# Vue 前端 Phase 1 迁移报告 — 机房 / 模板 / OJ 设置 / OJ 概览

- 日期：2026-09-23
- 分支：`feature/java-rewrite`
- 范围：`project/frontend-vue/`（新 Vue 3 工程）+ 本目录（报告）
- 约束遵守：**未 commit/push**；未改动 `project/frontend/`（旧 React）、`project/backend/`、`docs/审查/`

## 1. 交付概览

按设计文档 06「Phase 1 — 简单页立模式」完成 4 个低风险页迁移，并沉淀组件规范：

| 页面 | 路由 | 关键组件 | 状态 |
|---|---|---|---|
| 机房管理 | `/rooms` | RoomCard / RoomDialog / SeatEditor / ConfirmDialog | ✅ |
| 模板管理 | `/templates` | DataTable / FieldEditor(vuedraggable) / ConfirmDialog | ✅ |
| OJ 配置 | `/settings/oj` | 双栏 实例列表 + 表单 | ✅ |
| OJ 概览 | `/accounts` | OjProxyTable（参数化）/ SegmentedControl | ✅ |

同时落地：02 设计令牌（亮/暗全套）、03 布局（AppShell/SidebarNav/Topbar/PageHeader）、04 组件体系（DataTable/ConfirmDialog/EmptyState 冻结，见《规范冻结》）、**本阶段末开启暗色开关**（Topbar ThemeToggle，localStorage `nekovisi-theme` 持久化）。

## 2. 文件清单

### 新增（业务）

```
src/views/RoomsView.vue            src/views/TemplatesView.vue
src/views/OjSettingsView.vue       src/views/OjOverviewView.vue
src/components/rooms/RoomCard.vue  src/components/rooms/RoomDialog.vue  src/components/rooms/SeatEditor.vue
src/components/templates/FieldEditor.vue
src/components/accounts/OjProxyTable.vue  src/components/accounts/SegmentedControl.vue
src/components/common/DataTable.vue  src/components/common/dataTable.ts  src/components/common/ConfirmDialog.vue
src/components/common/EmptyState.vue  src/components/common/ErrorState.vue
src/components/common/SkeletonTable.vue  src/components/common/SkeletonList.vue  src/components/common/index.ts
src/components/layout/AppShell.vue  src/components/layout/SidebarNav.vue  src/components/layout/Topbar.vue
src/components/layout/PageHeader.vue  src/components/layout/ThemeToggle.vue
src/api/rooms.ts  src/api/templates.ts  src/api/oj.ts
src/types/rooms.ts  src/types/templates.ts  src/types/oj.ts
src/__tests__/phase1-smoke.test.ts   （挂载冒烟测试，vitest + happy-dom）
```

### 新增（ui 基础组件，reka-ui v2 封装）

```
src/components/ui/badge/  src/components/ui/checkbox/  src/components/ui/dialog/  src/components/ui/select/（原生 select 简化）
src/components/ui/skeleton/  src/components/ui/switch/  src/components/ui/tabs/  src/components/ui/textarea/
```

### 修改

```
src/style.css            令牌全量重写（02 §8：亮+暗 oklch、圆角、阴影、动效 keyframes、字体栈）
src/router/index.ts      4 页路由 + 未迁移页占位路由全量注册（06 Phase 0 要求「导航可点」）
src/layouts/DefaultLayout.vue  改为 AppShell 壳
src/App.vue              挂载 vue-sonner <Toaster>
src/views/PlaceholderView.vue  改为「迁移中」占位壳
package.json / package-lock.json  新增依赖
```

### 新增依赖

`reka-ui`（Dialog/Tabs/Switch/Checkbox 原语）、`@tanstack/vue-table@8` + `@tanstack/table-core@8`（DataTable，按 06 建议先用 v8 `useVueTable`）、`vue-sonner`（toast）、`@vueuse/core`（useColorMode）、`vuedraggable@4` + `sortablejs`（FieldEditor 拖拽）；devDeps：`vitest` / `happy-dom` / `@vue/test-utils`（挂载冒烟验证）。

## 3. 验证结果

### A) 构建 ✅

```
cd project/frontend-vue && npm run build
# vue-tsc --build（strict）+ vite build 通过，2333 modules，5.9s
```

### B) dev server 渲染 ✅（组件挂载以 happy-dom 冒烟测试替代，浏览器点测豁免见下）

```
npm run dev → http://localhost:5173
/rooms /templates /settings/oj /accounts 均返回 200（SPA 壳）
/api 代理 → localhost:8800 验证通过（带登录 cookie 返回 200）
```

组件挂载验证：`npm run test`（vitest + happy-dom，6/6 通过）——

1. `/rooms`：渲染机房卡片、座位数 badge、展开座位列表（A01…）
2. `/templates`：DataTable 渲染模板行、预设/自定义徽标、「共 N 条」
3. `/templates`：点「新建模板」→ 对话框 + FieldEditor（vuedraggable 挂载）+ 添加字段生效
4. `/rooms`：删除走 ConfirmDialog（danger 级红字后果），无 window.confirm
5. `/settings/oj`：双栏实例列表 + 激活徽标 + 表单预填 base_url
6. `/accounts`：上下文栏 + 参数化表格渲染团队数据 + 切换到比赛视图

> 浏览器点测说明：Browser 工具策略阻止访问 localhost/内网地址（"Blocked: URL targets a private or internal address"），无法在本会话内打开 5173 手动点测，按验收标准 B 的豁免条款，以上述「SSR/组件挂载检查」替代，特此说明。

### C) API 数据结构与页面字段对齐 ✅（curl 登录 + 同源 cookie）

登录：`POST /api/auth/login` → httpOnly cookie（`admin / contesthelper-admin-2026`）。

| 接口 | 实测字段 | 页面消费 |
|---|---|---|
| `GET /api/rooms/` | `id, name, seat_count, seats[{id, room_id, label, sort_order}], created_at, updated_at` | RoomCard 名称/座位数/座位 chips；SeatEditor 提交 `{mode, prefix, start, end}` 或 `{mode, labels}` 到 `POST/PUT /api/rooms/{id}/seats` |
| `GET /api/registrations/templates` | `id, name, fields[{key,label,type,required,...}], is_builtin, created_at` | DataTable 5 列；FieldEditor 编辑 `fields[]`；`POST/PUT/DELETE /api/registrations/templates(/id)` |
| `GET /api/oj-configs/` | `id, name, base_url, username, oj_type, is_active, created_at, updated_at` | 实例列表 + 表单；`/activate`、`/{id}/test`（返回 `{ok, error?}` 或 `{ok, data}`）、`PUT/DELETE` |
| `GET /api/oj-configs/active` | 激活实例对象；无激活时 JSON 字面量 `null`（后端 W6 行为） | OjSettings 默认选中激活实例；OjOverview 取激活实例名 |
| `GET /api/oj-proxy/{id}/contests|teams|users|categories|organizations` | 当前环境无可用 OJ 实例，实测 500 / 连接失败（`{ok:false,error:"Connection error: null"}`）——属预期 | OjProxyTable 以 ErrorState（含重试）兜底；categories/organizations 无比赛时显示「请先选择比赛」空态 |

### D) 功能对照清单

见《功能对照-4页.md》。

## 4. 令牌 / 布局 / 暗色落地

- **02 设计令牌**：`style.css` 全量写入亮/暗 oklch 语义令牌（含 primary-hover/active、success/warning/info + muted、sidebar 系、状态机 running/archiving/archived、chart-1..5、radius、亮暗 shadow、字号语义用法、间距/密度约定由组件落地）。`@custom-variant dark (&:where(.dark, .dark *))` 就位。
- **令牌合规**：grep 验证 `src/` 无 `bg-blue-/text-red-/text-slate-/#hex/rgb(/oklch(` 散落值、无 `window.confirm`（06 §6 验收清单）。
- **03 布局**：AppShell（侧边栏 264px ⇄ 折叠 64px，localStorage `nekovisi-sidebar-collapsed`，<1280px 默认折叠）+ Topbar（52px：折叠钮/面包屑/主题/版本/用户/登出）+ SidebarNav（03 §1.2 四组 IA，未迁移页指向占位壳）+ PageHeader（`text-xl font-semibold` + 13px muted 描述 + 操作区）。
- **暗色开关**：Phase 1 末已开启（ThemeToggle，`useColorMode`，`.dark` 类 + localStorage）。

## 5. 与旧 React 实现的差异（有意为之）

| 项 | React 现状 | Vue 实现 | 依据 |
|---|---|---|---|
| 模板删除确认 | `window.confirm` | ConfirmDialog **default** 级（04 §4.2 明确「普通删除（模板）」为 default 示例；05 §4 写 danger，两文档冲突，以组件体系 04 为准） | 04 §4.2 / 05 §4 |
| 预设模板（is_builtin） | 可编辑/可删除 | 只读保护：不显示编辑/删除，类型列显示「预设」 | 05 §4 增强 |
| OJ 设置布局 | 卡片网格 + 对话框 | 双栏：左实例列表 / 右表单（05 §10） | 05 §10 |
| OJ 概览 5 视图 | 5 个重复原生表格组件 | 参数化 `OjProxyTable`（列配置数组 + 数据 + 计数 + 刷新） | 04 §3.4 / 05 §5 |
| 模板表格 | 原生 table | DataTable（排序/分页/三态） | 04 §4.1 |
| 机房加载/错误态 | Skeleton 卡片 / 纯文本错误 | SkeletonList / ErrorState+重试 | 03 §1.4 |
| OJ 概览错误态 | 部分视图无错误处理（tanstack error 直接空白） | ErrorState + 重试 | 03 §1.4 |
| Select | shadcn（radix） | 原生 `<select>` 令牌化封装（Phase 1 简化，Phase 2 视需要换 reka Select） | 记录项 |
| 顶栏 running 比赛快捷状态 | —（无顶栏） | 留空，Phase 2 随比赛列表接入 | 03 §1.1 |

## 6. 遗留与 Phase 2 衔接

- `SegmentedControl`、`OjProxyTable` 已就绪，可直接复用于比赛列表状态筛选与账号核验视图。
- DataTable 行选择/批量操作条（BulkActionBar）为 Phase 2 扩展点，接口（`rowKey`/toolbar 插槽/三态插槽）已预留。
- FieldEditor 拖拽排序（vuedraggable）已验证挂载；真实拖拽手势待浏览器环境走查。
- 未迁移页（比赛/报名/资料/工具/抽奖/颁奖）保留「迁移中」占位壳，导航可点。
- 复现：`npm run build` / `npm run dev` / `npm run test`（vitest，happy-dom 环境，mock fetch）。
