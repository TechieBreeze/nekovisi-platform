# ContestHelper（nekovisi-platform）

面向高校 ICPC / CCPC 程序设计竞赛的一站式全生命周期办赛平台，覆盖从 **报名管理 → 机房画布与排座 → 账号生成与 DOMjudge 推送 → 赛中增量补录 → 实时榜单与分组奖牌 → RollBoard 滚榜大屏 → 审定归档与离线回放** 的完整流程。

---

## 核心特性

### 1. 比赛全生命周期管理
- **报名表与多来源分组**：自定义报名字段与模板，支持按来源导入、按来源局部覆盖、来源到组别映射，以及归档比赛自动冻结/删除后自动解冻机制。
- **机房画布与智能排座**：可视化机房座位编辑器（区分有效编号座与占位座），支持按组别-机房映射顺序/随机排座、赛中增量补录排座与导出前完整性检查。
- **账号生成与 DOMjudge 深度同步**：独立管理正赛与热身赛两套账号；支持比赛/组织/分组/队伍/用户批量推送、一致性核验、赛中无损增量同步（不改既有密码，禁止赛中 `force` 重建）及打印表 Excel 导出。
- **榜单、分组奖牌与离线归档**：
  - 实时拉取 DOMjudge 榜单与提交，过滤失效重判（`valid=false`），保留题目气球色。
  - 完整支持全局/按组别独立配额的 `MedalPolicy`（人数/百分比、`0 = 无奖`、独立上限）与带奖牌 Excel 导出。
  - 比赛审定终榜后支持一键归档：先落盘带 SHA-256 校验的不可变本地档案 `final.json`（含完整榜单、分组奖牌、Event Feed 与 `rollboard/1` 滚榜快照），校验与 OJ 终榜 100% 一致后再安全清理 DOMjudge 远端资源；归档后仍支持离线查看只读终榜、导出 Excel、打开颁奖页与离线滚榜回放。

### 2. RollBoard 滚榜大屏（`rollboard/1`）
- **标准 ICPC 原子步进滚榜内核**：`select → reveal → ceremony(firstBlood / award) → empty → move`；焦点始终锚定在名次槽位，名次上升时队伍以 WAAPI `composite: 'add'` 前景解耦滑过、焦点交接给补位队伍；结构共享 O(1) 帧跳转与回退。
- **完整语义对齐**：支持非罚时失败（如 CE 计 `nonPenalty` 不加罚时）、封榜前/封榜后全场一血（绝不提前剧透）、全局与分组 `MedalPolicy` 奖项播报、打星队开关、`一队一题` / `逐条提交` 粒度切换，并自动兼容历史旧版快照。
- **赛场大屏仪式体验**：
  - 全幅开场序幕（真实赛题气球色带 + 赛事核心指标 + 参赛高校校徽巡礼带）与可跳过平滑开场巡礼。
  - 内置 42 所中国高校离线校徽（匹配失败无缝降级为彩色首字圆形徽章）。
  - rAF 平滑焦点视角滑行 + GPU 焦点金边滑轨、广电级一血与获奖播报舞台、纯净大屏模式（`P`）与深浅主题切换（`T`）。
  - **控制台 ↔ 大屏跨标签页遥控**：`/rollcall` 通过 `BroadcastChannel` 实时遥控 `/rc-play`，支持 4 个离线快照槽位。

---

## 界面与实测效果图

### RollBoard 开场仪式页（真实气球色带 + 高校校徽巡礼）
![RollBoard 开场序幕](assets/screenshots/rollboard-splash.png)

### RollBoard 滚榜大屏（校徽、分组标签、气球色与一血/奖牌高亮）
![RollBoard 终榜大屏](assets/screenshots/rollboard-board.png)

### 广电级分组金奖播报舞台
![RollBoard 分组金奖播报](assets/screenshots/rollboard-gold-ceremony.png)

### RollBoard 滚榜控制台（4 槽位离线快照 + 跨标签页实时遥控）
![RollBoard 滚榜控制台](assets/screenshots/rollboard-console.png)

### 已归档比赛离线只读终榜与分组奖牌配置
![归档比赛离线终榜](assets/screenshots/archived-scoreboard.png)

---

## 目录结构

```text
nekovisi-platform/
├── assets/screenshots/       # README 展示截图
├── docs/                     # 设计文档、审查记录与测试报告
└── project/
    ├── backend/              # Spring Boot 3 (Java 21) + PostgreSQL + Flyway
    ├── frontend-vue/         # Vue 3 + TypeScript + Vite + Tailwind CSS + shadcn-vue
    │   └── public/rollboard-logos/  # 内置 42 所高校离线校徽
    ├── docker-compose.yml    # 容器编排
    └── Dockerfile
```

---

## 快速开始

### 环境要求
- JDK 21 + Maven 3.9+
- Node.js 20+
- PostgreSQL 16+
- （可选）DOMjudge 8/9 实例用于联调与实时判题

### 启动后端
```bash
cd project/backend
# 配置数据库连接（默认 localhost:5432/contesthelper）与初始管理员密码
ADMIN_PASSWORD=your_password mvn spring-boot:run
```

### 启动前端（开发模式）
```bash
cd project/frontend-vue
npm install
npm run dev
# 访问 http://localhost:5173（/api 自动代理到 http://localhost:8800）
```

### 运行测试
```bash
# 后端全量测试（需指向测试库）
cd project/backend
mvn test

# 前端类型检查、单测与生产构建
cd project/frontend-vue
npm test -- --run
npm run build
```
