# 03 · SOLID 合规报告（原 Python 后端 → Java 重构对照）

**原则依据**: Robert C. Martin (Uncle Bob) Clean Code / SOLID

---

## S — 单一职责原则（SRP）

### 违反点
| 位置 | 问题 | 严重度 |
|---|---|---|
| `routers/contests.py` (1821 行) | HTTP 层 + 业务编排 + DB 访问 + 领域计算五合一 | 🔴 严重 |
| `services/contest_push.py` `push_contest_to_domjudge` | 推送编排、强制重推、期望态计算、并发删除、实体跟踪 5 职责 | 🔴 严重 |
| `routers/contests.py` `mock_generate` | 路由内完成拉取 OJ、生成 mock、计算榜单、写 event feed 全流程 | 🔴 严重 |
| `services/push_verify.py` `verify_push_status` | HTTP 拉取 + 数据转换 + 5 项校验 + 错误聚合 | 🔴 严重 |

### Java 重构修正 ✅
- **分层强制**：Controller（HTTP 契约）→ Service（业务编排）→ Repository（数据访问）→ Model（实体）
- 每个 God Function 拆为多个单一职责方法/类（如 `ContestPushService` 拆出 `pushContestToDomjudge`/`cleanupContestEntities`/`computeExpectedOrgs`/`computeExpectedGroups`/`computeExpectedTeams` 等）

## O — 开闭原则（OCP）

### 违反点
- `oj_scoreboard_factory.py` 用字典注册适配器，但新增 OJ 类型需改 `_ADAPTERS`
- `domjudge_web.py` 的 `update_contest_settings` 用巨型 if/elif 处理各设置项

### Java 重构修正 ✅
- **`OjScoreboardBase.OjScoreboardAdapter` 接口 + 工厂注册表**：新增 OJ 只需实现接口 + `registerAdapter`，无需改现有代码（OCP 符合）
- 工具插件通过 `ToolRegistry` + SPI 加载，可热插拔

## L — 里氏替换原则（LSP）

### 违反点
- Python 无接口约束，`contest_account.py` / `seat_assignment.py` 各自实现 `get_unassigned_registrations`（80% 重复），替换实现时行为不一致风险

### Java 重构修正 ✅
- 统一 `AccountGenerator.getUnassignedRegistrations` 单一实现，消除重复分支

## I — 接口隔离原则（ISP）

### 违反点
- 路由直接注入 `Session`（SQLAlchemy 全局对象），所有 handler 隐式依赖整个 Session API（查询/提交/回滚/刷新）

### Java 重构修正 ✅
- 每个 Controller 只注入其需要的 **Repository 接口**（`RoomRepository`、`SeatRepository`...），不依赖全局 Session

## D — 依赖倒置原则（DIP）

### 违反点
- 高层路由直接依赖 SQLAlchemy `Session`（低层数据访问），`import` 直连具体模块
- `httpx` 具体客户端散落各处

### Java 重构修正 ✅
- 依赖注入（Spring）：
  - 数据访问通过 `JpaRepository` 抽象接口
  - HTTP 统一封装为 `DomjudgeClient` / `DomjudgeWebClient` 服务
  - 榜单适配通过 `OjScoreboardAdapter` 接口

---

## Clean Code 审查（命名/函数/注释/错误处理）

| 维度 | 原 Python | Java 重构 |
|---|---|---|
| **命名** | 良好（`push_contest_to_domjudge` 等表意清晰）| 保留语义，转 camelCase（`pushContestToDomjudge`）|
| **函数长度** | ❌ 621/412/356 行巨函数 | ✅ 拆分为 5~80 行方法 |
| **嵌套深度** | ❌ 最深 11 层 | ✅ 用 guard clause / early return，≤3 层 |
| **魔法值** | ❌ `VALID_TRANSITIONS`/状态字符串 | ⚠️ 仍保留 String 状态（兼容 API），但集中在常量；可后续转 Enum |
| **注释** | 中文注释质量良好 | ✅ 保留并补充 Javadoc |
| **错误处理** | `try/except: pass`（如同步失败吞异常）| ✅ 统一 `ApiException` + 全局 `@RestControllerAdvice`，错误体 `{"detail": ...}` 兼容 FastAPI |
| **HTTP 客户端** | 每函数新建 `httpx.Client` | ✅ 共享 `DomjudgeClient`（30s 超时、Basic Auth、统一 JSON 解析）|

## 整洁架构（Clean Architecture）评估

**原实现**：所有层直接依赖框架对象（SQLAlchemy Session 贯穿 router/service），数据库细节（JSON 列、会话管理）泄漏到 HTTP 层。

**Java 目标分层**（依赖方向向内）：

```
[Controller]  →  [Service]  →  [Repository]  →  [JPA Entity]  →  PostgreSQL
  (HTTP)          (用例)        (持久化抽象)        (领域模型)        (细节)
      ↑              ↑              ↑
      └──────────────┴──────────────┘  依赖全部指向内层，框架/DB 是可替换细节
```

- **Entities**：JPA `@Entity`（纯数据 + 少量方法），不含框架逻辑
- **Use Cases**：Service 类编排（`SeatAssignmentService`、`ContestPushService`...）
- **Interface Adapters**：Controller + DTO（snake_case 契约 ↔ camelCase 内部）
- **Frameworks**：Spring/PostgreSQL/DOMjudge HTTP 客户端（最外层，可替换）
