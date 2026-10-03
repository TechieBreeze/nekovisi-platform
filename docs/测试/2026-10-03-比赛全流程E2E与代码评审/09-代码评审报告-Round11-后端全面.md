# Round 11 全面代码评审报告 — Java Spring Boot 后端

> **范围**：整个 `project/backend/src/main/java/` 121 个 Java 文件 / 17366 行
> **评审方法**：3 子代理并发（Sub-A 控制器 / Sub-B 服务 / Sub-C 基础设施）+ 我汇总
> **评级口径**：S1 阻塞性 / S2 严重 / S3 一般 / S4 建议
> **HEAD**：`ac78100`（feature/java-分支 2026-10-03）
> **日期**：2026-10-03

---

## 一、TL;DR

| 项 | 数 |
|---|---|
| **评审文件数** | 121 个 Java 文件（17366 行） |
| **发现问题总数** | **112 条**（去重合并：Sub-A 42 + Sub-B 40 + Sub-C 30） |
| **S1 阻塞** | **2 条**（**必须修**） |
| **S2 严重** | **31 条**（**应修**） |
| **S3 一般** | **64 条**（backlog） |
| **S4 建议** | **11 条**（风格/优化） |
| **已知 R10/A-11** | `ContestAccountService:118` 守卫漏 archiving+frozen 状态（**未修**，本轮确认 B-06 更精确：漏 archiving+frozen 两个状态） |

### 1.1 两个 S1 阻塞性发现（必修）

| ID | 类别 | 子标题 |
|---|---|---|
| **R11-A-001** | D1 安全 / CWE-862 | **Role 枚举定义 ADMIN/OPERATOR 但全 controller 零命中 `getRole()` 校验**——任意登录用户等同 admin，可删比赛/改 OJ 密码/推账号 |
| **R11-C-001** | D1 安全 / CWE-200 | **`AccountResponse` 把 accounts.password 明文回显 JSON**——任意账号列表接口泄密码（前端日志/CDN 缓存/浏览器历史都能拿到） |

**这两条不是技术债，是真正生产事故级别**——A-001 让任何已登录账号拥有 admin；C-001 让任何能调账号列表的人拿到 OJ 业务账号明文密码。

---

## 二、评审方法

### 2.1 分工与并发

| 子代理 | 范围 | 行数 | 文件数 | 工具调用 | 耗时 |
|---|---|---|---|---|---|
| **Sub-A** | `controller/` 10 个文件 | ~4k 行 | 10 | 29 | 318s |
| **Sub-B** | `service/` 18 个文件 | ~9k 行 | 18 | 51 | 350s |
| **Sub-C** | `config/`+`exception/`+`repository/`+`model/`+`dto/`+`util/` | ~5k 行 | 93 | 28 | 194s |

### 2.2 评审维度

| 维度 | 关注 |
|---|---|
| **D1 安全** | OWASP Top 10 + Java 特定（SQL 注入/XSS/越权/IDOR/CSRF/CORS/反序列化/路径穿越） |
| **D2 并发/事务** | `@Transactional` 边界、跨服务调用传播、异步竞态、Flyway 锁表 |
| **D3 性能/资源** | N+1 查询、慢查询（缺索引）、连接池泄漏、文件句柄、缓存淘汰 |
| **D4 业务逻辑** | 状态机守卫、幂等、边界条件、时区/时钟漂移 |
| **D5 可观测/可维护性** | 日志分级、异常吞咽、`System.out` vs slf4j、魔法值、配置外置 |

### 2.3 子代理产出文件

- `/tmp/sub_a_report.md` + `/tmp/sub_a_issues.json`（Sub-A 控制器层 42 条）
- `/tmp/sr_sub_b.md` + `/tmp/sr_sub_b.json`（Sub-B 服务层 40 条）
- `/tmp/sub-c/summary.md` + `/tmp/sub-c/findings.json`（Sub-C 基础设施 30 条）

---

## 三、问题汇总（按严重度）

### 3.1 S1 阻塞（2 条，必修）

#### R11-A-001（S1 / D1 / CWE-862 / OWASP A01:2021）— 越权

**文件**：`controller/*.java`（全控制器层）+ `config/AuthSessionFilter.java:44-55`

**问题**：`Role` 枚举定义 ADMIN/OPERATOR 两种，但所有 controller 都没有 `user.getRole() == ADMIN` 校验。`AuthSessionFilter` 仅做「已登录」判断（`session.getAttribute(SESSION_USER_ID) != null`）。grep `getRole()` / `hasRole` / `isAdmin` 在 controller 下**零命中**（`AuthController:77` 仅向响应里回显 role 字段，无授权语义）。

**影响**：任意登录用户（含默认 OPERATOR）可：
- `DELETE /api/contests/{id}` 删比赛
- `PUT /api/oj-configs/{id}` 改 OJ 配置（含 OJ 密码字段）
- `POST /api/contests/{id}/cleanup` 触发归档清理
- `POST /api/contests/{id}/push-to-oj` 推账号
- 等所有 admin-only 操作

**修法**（推荐 Spring Security）：
```java
// 1. pom.xml 加 spring-boot-starter-security
// 2. 启用 @EnableGlobalMethodSecurity(prePostEnabled = true)
// 3. controller 方法加 @PreAuthorize("hasRole('ADMIN')")
//    或自定义 AdminOnlyFilter 把除登录态白名单外的 /api/* 全部强制 role==ADMIN
```

**阻塞上线？**：是。生产环境暴露前必修。

---

#### R11-C-001（S1 / D1 / CWE-200 / OWASP A02:2021）— 密码明文回显

**文件**：`dto/AccountResponse.java:15` + `AccountsController:237` 全字段复制

**问题**：`AccountResponse` 把 `accounts.password` 直接序列化进 JSON（无 `@JsonIgnore` / 无 `@JsonProperty(access=WRITE_ONLY)`）。`/api/accounts/batch/{batchId}` 与 `listBatches` 等接口都会一次性把所有账号（含密码）吐回客户端。

**影响**：OJ 业务账号明文密码泄露——前端日志、CDN 缓存、浏览器历史、控制台截图、Any user with list 权限。任何只需要账号列表的页面都不该拿到密码。

**修法**：
1. `AccountResponse` 删除 password 字段（最简）
2. 真要回显时单独用 `AccountResponseWithPassword` 子类带 `@JsonProperty(access=WRITE_ONLY)`
3. `/api/accounts/generate` 返回值从 `AccountBatchResponse` 拆出一次性凭证接口（推荐）

**阻塞上线？**：是。密码泄露本身是阻塞事件。

---

### 3.2 S2 严重（31 条摘要）

按维度归类，详细 JSON 见原始交付物：

#### D1 安全（11 条 S2）
- **R11-A-002**：PUT `/api/oj-configs/{configId}` 缺 `@Valid` 校验（`AccountsController:164-184`）
- **R11-A-003**：pushBatch 把账号错误信息直接回显客户端，含 OJ 内部主机名（`AccountsController:298-342`）
- **R11-A-006**：updateMedalConfig 缺 `@Valid`，gold/silver/bronze 可负或极大（`ContestsController:1168-1176`）
- **R11-A-033**：CorsConfig OPTIONS 永远放行（`CorsConfig.java:20-28` + `AuthSessionFilter`）
- **R11-A-038**：getScoreboard 把 medalConfig 原样回写，可被 setMedalConfig 注入任意 JSON（`ContestsController:1063-1066`）
- **R11-B-?**：PushTaskService 推送无幂等键，同一 contestId+accountType 多并发任务会重复全量推送 + 互相 resetPushState（**B-19**，可能误删 OJ 实体）
- **R11-C-002**：ApiKey 校验白名单漏 `/api/auth/login`，密钥一旦启用即形成登录死锁（`ApiKeyFilter`）
- **R11-C-003**：SPA fallback 路径遍历守卫对 SymLink 无防护（`StaticFileConfig`，`Path#startsWith` 字符串比对）
- **R11-C-004**：`addResourceHandler("/**")` 与 ApiFallbackController 优先级未明确，/api/** 可能被静态处理器吃掉
- **R11-C-005**：生产模式 CORS 完全关闭（dev 任意 origin+credentials，生产反向代理一旦跨域即失败）
- **R11-C-008**：`handleIllegalArgument` 原样回显 `e.getMessage()`，泄露 userId/resourceId/schema 名
- **R11-C-009**：`OjConfig` 密码明文落库（无 Converter/Encryptor）
- **R11-C-010**：`Account` + `ContestAccount` 比赛账号密码明文落库（泄露面比 OJ 管理账号更大）

#### D2 事务/并发（6 条 S2）
- **R11-A-008**：fixPushInternal `@Transactional` 内嵌多次远程 HTTP，违反 B5（长事务持连接）（`ContestsController:1527-1697`）
- **R11-A-009**：mockGenerate `@Transactional` 内嵌 fetchScoreboard + writeEventFeed，违反 B5（`ContestsController:1186-1443`）
- **R11-A-012**：clearSeats 检查与删除间存在 TOCTOU 窗口，可能产生孤儿 SeatAssignment（`RoomsController:229-245`）
- **R11-A-013**：replaceSeats 先删后插，插入失败导致旧座位永久丢失（`RoomsController:203-227`）
- **R11-A-014**：activateOjConfig 不持锁：并发激活会出现多个 active 配置（`AccountsController:194-208`）
- **R11-B-01**：ContestPushService 大方法事务跨 N 次外部 HTTP，连接池长时间占用

#### D3 性能/资源（5 条 S2）
- **R11-B-04**：`computeExpectedOrgs/Teams` 循环单行 SELECT/INSERT，500-2000+ 人时数千次 IO
- **R11-B-08**：`generateContestAccounts` 循环单行 IO
- **R11-B-14**：`DomjudgeWebClient` 无 read timeout，OJ 故障时 worker 永久卡死
- **R11-B-17**：`DomjudgeClient` 无 read timeout（与 R11-B-14 同根）
- **R11-B-24 / R11-B-30**：`getAssignmentsGroupedByRoom` + `AccountGenerator.generateAccountsForBatch` 循环单行

#### D4 业务逻辑（4 条 S2）
- **R11-B-06**：`ContestAccountService:118` 状态机守卫漏 `frozen` 状态——比赛封榜后仍允许 generateContestAccounts（**与已知 R10/A-11 同根**；本轮确认是漏 `archiving+frozen` 两个状态，不仅是 archiving）
- **R11-A-024**：文件 `safeResolve` 不防 `path=files` 恰等于 baseDir，可一键清空整个文件根目录
- **R11-A-037**：`Account` 表存明文密码 + `getContestAccounts` 任何登录用户可读 = 高敏数据裸出（与 R11-C-001 同根）
- **R11-B-07/37**：推送/账号生成跨表写入无 outbox，本地/远端状态长期漂移

#### D5 可观测（5 条 S2）
- **R11-A-018 / R11-A-039**：多个 controller 异常路径仅 `log.error` 不返 5xx
- **R11-B-?+**：catch (Exception e) 吞咽的 119 处、Exception 137 行（量化指标）
- **R11-C-016**：RollbackException 非乐观锁场景日志仅记 `cause.getClass()` 缺 message

---

### 3.3 S3 一般（64 条摘要）

按维度归类（详细 JSON 见原始交付物）：

- **D1 安全**：12 条（session 未旋转、错误处理回显用户输入、错误响应含 stack trace 等）
- **D2 事务**：5 条（`clearAutomatically=true` 清空整 EM、缺 `flushAutomatically` 等）
- **D3 性能**：8 条（SeatRepository 复合索引缺失、MediaTypeFactory 回退 octet-stream 破坏 SPA 等）
- **D4 业务**：18 条（字段缺校验、`@Deprecated` 字段仍在序列化、String 类型无校验等）
- **D5 可观测**：21 条（魔法值、命名漂移、配置混乱等）

### 3.4 S4 建议（11 条摘要）

- 风格统一、命名规范、单元测试覆盖、配置外置等

---

## 四、按文件归类（高频问题文件 Top-10）

| 文件 | 行数 | S1 | S2 | S3 | S4 | 总数 | 备注 |
|---|---|---|---|---|---|---|---|
| `controller/ContestsController.java` | 1705 | 0 | 4 | 5 | 0 | 9 | 业务最复杂，必修优先级高 |
| `service/ContestPushService.java` | 1386 | 0 | 3 | 2 | 0 | 5 | 推送主路径，性能+事务 |
| `service/ScoreboardService.java` | 1121 | 0 | 2 | 4 | 1 | 7 | 实时性+读热点 |
| `service/ResolverService.java` | 998 | 0 | 1 | 2 | 0 | 3 | 编排逻辑 |
| `service/EventFeedService.java` | 766 | 0 | 1 | 3 | 0 | 4 | 事件流 |
| `controller/AccountsController.java` | 606 | 0 | 3 | 4 | 0 | 7 | 账号+推送主路径 |
| `controller/RegistrationController.java` | 553 | 0 | 0 | 3 | 0 | 3 | 注册 CRUD |
| `service/PushTaskService.java` | 487 | 0 | 2 | 2 | 1 | 5 | 推送状态机 |
| `service/ContestExportService.java` | 446 | 0 | 0 | 2 | 0 | 2 | 导出 |
| `service/DomjudgeWebClient.java` | 411 | 0 | 2 | 1 | 0 | 3 | DJ HTTP 集成 |
| `dto/AccountResponse.java` | ~20 | **1** | 0 | 0 | 0 | 1 | **R11-C-001 S1 密码明文回显** |
| `config/AuthSessionFilter.java` | 56 | 0 | 1 | 2 | 0 | 3 | **R11-A-001 S1 全局影响** |

---

## 五、修复优先级建议

### 5.1 P0 — 必须修（阻塞上线）

| ID | 标题 | 工作量 |
|---|---|---|
| **R11-A-001** | 越权：OPERATOR 等同 ADMIN | 半天（加 Spring Security + `@PreAuthorize`） |
| **R11-C-001** | 密码明文回显 JSON | 1 小时（删字段 + 新建带密码子类） |

### 5.2 P1 — 应修（重要但不阻塞）

| 类别 | 数量 | 工作量 |
|---|---|---|
| `@Transactional` 内嵌远程 HTTP（B5 复发） | 3 处 | 半天 |
| `@Valid` 缺失 | 3 处 | 2 小时 |
| N+1 + 无批量 INSERT | 4 处 | 1-2 天 |
| OJ HTTP read timeout | 2 处 | 2 小时 |
| 异常回显泄露内部信息 | 3 处 | 半天 |
| 推送无幂等键 | 1 处 | 1 天（含 pushIdempotencyKey 设计） |

### 5.3 P2 — Backlog

- S3 全部 64 条 + S4 11 条，按风险/工作量比排序
- 推荐**先修状态机/索引/配置一致性**

### 5.4 R10/A-11 守卫漏状态修正

之前 R10/A-11 我已知是漏 `archiving`；Sub-B B-06 进一步确认实际**漏 archiving + frozen 两个状态**。修法（最小）：

```java
// ContestAccountService:118
if (List.of("archiving", "frozen", "finished", "archived").contains(contest.getStatus())) {
    throw ApiException.badRequest("归档中/已封榜/已结束/已归档的比赛不能生成账号");
}
```

**为什么之前没暴露**：阶段 3 测试时把比赛推到了 `finished→archived`（无 frozen 中间态）；归档流程有 OJ 实体时进入 `archiving` 异步 cleanup——`generateContestAccounts` 在 archiving 状态能返回 200（仅因 `generated_count=0` 不报错，没改写数据，但**绕过守卫逻辑本身就是 bug**）。

**本轮是否修**：取决于用户决策——之前 A-3/A-4 已修 archived 守卫；archiving+frozen 同模式。

---

## 六、设计良好的地方（正向反馈）

> 提取自 Sub-C 的「设计良好」清单 + 我交叉验证

### 安全
- **`ApiKeyFilter.constantTimeEquals`**：用 `MessageDigest.isEqual` 做常量时间比对，避免时序侧信道（CWE-208）
- **`ApiException.badGateway`**：刻意 `log.warn(e.toString(), e)` 而不把 `e.getMessage()` 放进 detail（防止内网地址/主机名泄露）
- **`AdminUserInitializer`**：prod 缺失 ADMIN_PASSWORD 启动失败 + 日志明确指引（dev 模式才宽松）

### 事务/数据
- **`RegistrationFormRepository.freezeIfNotFrozen`**：`clearAutomatically=true, flushAutomatically=true` + 实体 `updatable=false`，双重保险防 merge 全列覆盖
- **`GlobalExceptionHandler.OptimisticLock`**：单独 handler 把 JPA 包装的 RollbackException root cause 探测出来映射 409 而非 500

### 架构
- **`StaticFileConfig.SpaFallbackController`**：在 bundle 外路径自动 fallback 到 index.html + 前置检查 `startsWith(bundle)` 防越界（仅 symlink 是盲点）
- **`AppProperties.bundleDir`**：用 `dataDirPath().getParent().resolve("frontend").resolve("dist")` 派生，不依赖环境变量配置
- **`SeatAvailabilityCalculator`**：三处算法抽工具类，避免漂移
- **Flyway V8/V9**：注释详细，索引谓词与代码 `OCCUPYING_STATUSES` 严格对齐

---

## 七、对比 Round 10 评审

| 维度 | Round 10（26 commit） | Round 11（121 文件全） |
|---|---|---|
| 评审范围 | 26 commit diff | 全文件 + 全部维度 |
| S1 阻塞 | 0 | **2** |
| S2 严重 | 4 | **31** |
| S3/S4 | 26 | 75 |
| 新发现缺陷类型 | 9 类（事务/异常/索引/守卫等） | +10 类（越权/密码/推送幂等/N+1 等） |
| 修复建议 | 全部已修或纳入 R10 backlog | 2 S1 未修，本轮要不要修由用户决策 |

**Round 11 的本质**：Round 10 评审的是「最近修改是否引入了问题」，但**没看过的历史代码**里藏着更严重的越权+密码泄露。**这两个 S1 在生产环境下是事故级**——任意登录用户等同 admin + 明文密码回显。

---

## 八、附录

### 8.1 完整问题清单（按 ID）

| ID | 严重级 | 子层 | 类别 | 文件 | 标题 |
|---|---|---|---|---|---|
| R11-A-001 | S1 | 控制器 | D1 | 全部 controller | 无角色校验：OPERATOR 等同 ADMIN |
| R11-C-001 | S1 | 基础设施 | D1 | dto/AccountResponse.java | 密码明文回显 JSON |
| R11-A-002 | S2 | 控制器 | D1 | controller/AccountsController.java | PUT /api/oj-configs/{configId} 缺 @Valid |
| R11-A-003 | S2 | 控制器 | D1 | controller/AccountsController.java | pushBatch 把错误信息直接回显客户端 |
| R11-A-006 | S2 | 控制器 | D1 | controller/ContestsController.java | updateMedalConfig 缺 @Valid |
| R11-A-008 | S2 | 控制器 | D2 | controller/ContestsController.java | fixPushInternal @Transactional 内嵌多次远程 HTTP |
| R11-A-009 | S2 | 控制器 | D2 | controller/ContestsController.java | mockGenerate @Transactional 内嵌远程 HTTP |
| R11-A-012 | S2 | 控制器 | D2 | controller/RoomsController.java | clearSeats TOCTOU 窗口 |
| R11-A-013 | S2 | 控制器 | D2 | controller/RoomsController.java | replaceSeats 先删后插 |
| R11-A-014 | S2 | 控制器 | D2 | controller/AccountsController.java | activateOjConfig 不持锁 |
| R11-A-018 | S2 | 控制器 | D5 | controller/ContestsController.java | 异常路径仅 log.error 不返 5xx |
| R11-A-024 | S2 | 控制器 | D4 | controller/FilesController.java | 文件 safeResolve 不防 path=baseDir |
| R11-A-033 | S2 | 控制器 | D1 | config/CorsConfig.java | OPTIONS 永远放行 |
| R11-A-037 | S2 | 控制器 | D1 | controller/AccountsController.java | getContestAccounts 任何登录用户可读 |
| R11-A-038 | S2 | 控制器 | D1 | controller/ContestsController.java | medalConfig 原样回写可被注入 |
| R11-A-039 | S2 | 控制器 | D5 | controller/ContestsController.java | 异常吞咽 |
| R11-B-01 | S2 | 服务 | D2 | service/ContestPushService.java | 推送编排事务跨 N 次外部 HTTP |
| R11-B-04 | S2 | 服务 | D3 | service/ContestPushService.java | computeExpectedOrgs/Teams 循环 N+1 |
| R11-B-06 | S2 | 服务 | D4 | service/ContestAccountService.java:118 | 状态机守卫漏 archiving+frozen |
| R11-B-07 | S2 | 服务 | D2 | service/ContestAccountService.java | 推送跨表写入无 outbox |
| R11-B-08 | S2 | 服务 | D3 | service/ContestAccountService.java | generateContestAccounts 循环单行 IO |
| R11-B-14 | S2 | 服务 | D3 | service/DomjudgeWebClient.java | 无 read timeout |
| R11-B-17 | S2 | 服务 | D3 | service/DomjudgeClient.java | 无 read timeout |
| R11-B-19 | S2 | 服务 | D2 | service/PushTaskService.java | 推送无幂等键 |
| R11-B-24 | S2 | 服务 | D3 | service/SeatAssignmentService.java | getAssignmentsGroupedByRoom N+1 |
| R11-B-30 | S2 | 服务 | D3 | service/AccountGenerator.java | generateAccountsForBatch 循环单行 |
| R11-B-37 | S2 | 服务 | D2 | service/ContestAccountService.java | 双事务嵌套写 |
| R11-C-002 | S2 | 基础设施 | D1 | config/ApiKeyFilter.java | ApiKey 白名单缺 /api/auth/login |
| R11-C-003 | S2 | 基础设施 | D1 | config/StaticFileConfig.java | 路径遍历对 symlink 无防护 |
| R11-C-004 | S2 | 基础设施 | D1 | config/StaticFileConfig.java | addResourceHandler 优先级与 /api/** |
| R11-C-005 | S2 | 基础设施 | D1 | config/CorsConfig.java | 生产模式 CORS 完全关闭 |
| R11-C-008 | S2 | 基础设施 | D5 | exception/GlobalExceptionHandler.java | handleIllegalArgument 原样回显 e.getMessage |
| R11-C-009 | S2 | 基础设施 | D1 | model/OjConfig.java | OJ 配置账号密码明文落库 |
| R11-C-010 | S2 | 基础设施 | D1 | model/Account.java + ContestAccount | 比赛账号密码明文落库 |
| R11-C-016 | S2 | 基础设施 | D5 | exception/GlobalExceptionHandler.java | RollbackException 日志仅记 cause.getClass |
| ... (S3×64 + S4×11 略，见原始 JSON) | | | | | |

### 8.2 原始交付物

- `/tmp/sub_a_report.md`（Sub-A 42 条 Markdown 摘要）
- `/tmp/sub_a_issues.json`（Sub-A 42 条 JSON 数组）
- `/tmp/sr_sub_b.md`（Sub-B 40 条 Markdown 摘要）
- `/tmp/sr_sub_b.json`（Sub-B 40 条 JSON 数组）
- `/tmp/sub-c/summary.md`（Sub-C 30 条 Markdown 摘要）
- `/tmp/sub-c/findings.json`（Sub-C 30 条 JSON 数组）

---

## 九、下一步决策（待用户确认）

1. **要不要修 R11-A-001（越权）**？推荐修——阻塞上线
2. **要不要修 R11-C-001（密码明文回显）**？推荐修——阻塞上线
3. **要不要修 R10/A-11 守卫漏 archiving+frozen**？之前未修，本轮 Sub-B B-06 重新标记
4. **要不要把 S2 的 31 条纳入下一个修复 sprint**？推荐按风险/工作量比分批
5. **要不要把 S3/S4 全部进 backlog**？推荐只挑高 ROI 的（索引/状态机/配置一致性）

报告完。