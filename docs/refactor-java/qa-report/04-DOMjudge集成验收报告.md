# 04 · DOMjudge 集成验收测试报告（第二轮）

**执行日期**: 2026-09-23 01:00 ~ 02:00 (CST)
**测试对象**: ContestHelper Java 重构版（:8801，`feature/java-rewrite`） vs 旧版 Python（:8800）
**新增前置**: DOMjudge 9.0.0 已部署（docker-compose，domserver :12345 + mariadb），admin 凭据取自 `domjudge/data/passwords/`

---

## 1. 测试结论

> ✅ **DOMjudge 集成全流程验收通过（44/44），此前 P0/P1/P2 修复全部回归通过；本轮新发现并修复 4 个 Java 重构缺陷。**

| 类别 | 结果 |
|---|---|
| JUnit 单元测试 | ✅ 46/46 通过（ContestPushService 15 / ScoreboardService 13 / SeatAssignmentService 12 / RoomsController 6） |
| 功能等价回归（equiv_test_v2） | ✅ 59/60（唯一未过为 Python 旧版 fpdf 中文字体基线缺陷，Java 正常） |
| DOMjudge 集成全流程（双端对照） | ✅ **44/44**，Java 与 Python 行为完全一致 |
| DOMjudge 外部状态核验 | ✅ 推送的 contest/team/user/org 全部真实存在；清理后全部真实删除（deleted=9） |

## 2. 本次验收的 DOMjudge 集成链路（此前无真实 OJ 无法测试）

完整链路（Java 与 Python 逐环节对照，共 22 步 × 2 端）：

创建 OJ 配置 → 测试连接（`/api/oj-configs/{id}/test`，返回 DOMjudge 9.0.0 版本号）→ 创建报名表单 → 添加报名记录 → 创建机房 → 生成座位 → 创建比赛（关联 OJ 配置）→ **同步比赛到 DOMjudge**（`create-oj-contests`，DOMjudge 上创建 contest）→ 状态机 preparing→running → 分配座位 → 生成账号 → **推送账号到 DOMjudge**（异步，3 账号全部成功）→ **校验推送一致性**（checked=3 consistent=3 issues=0 orphans=0）→ 本地成绩板 → **拉取 DOMjudge 真实成绩板**（source=draft rows=3）→ 状态机 finished→archived（自动转 archiving）→ **清理**（DOMjudge 上 team/user/category/org/contest 全部删除，deleted=9）。

## 3. 本轮新发现并修复的缺陷（Java 重构回归）

| 级别 | 缺陷 | 根因 | 证据 |
|---|---|---|---|
| 🔴 P0 | **推送任务必然失败**：`Executing an update/delete query` | `ContestPushService.pushContestToDomjudge`/`cleanupContestEntities` 调用 `@Modifying` 方法但无 `@Transactional`（Python 用 SQLAlchemy 显式 commit 无此问题） | Java push-status=failed；修复后 3/3 推送成功 |
| 🔴 P0 | **清理任务必然 NPE**：`List.of()` 传入 null | `List.of(contest.getOjContestId(), contest.getOjWarmupId())` 中 `ojWarmupId` 为 null → `ImmutableCollections$List12.<init>` NPE（Python 普通 list 允许 None） | 清理 failed errors=[NPE]；修复后 deleted=9 |
| 🟠 P1 | **成绩板 fetch 双重 URL**：`http://hosthttp://host/api/v4/...` | `OjScoreboardDomjudge.apiUrl()` 返回完整 URL 后又传入 `DomjudgeClient.getJson`（其内部再拼 `baseUrl + path`） | fetch 502 `unsupported URI`；修复后正常 |
| 🟠 P1 | **成绩板 fetch NPE**：`List.copyOf(null)` | `EventFeedBuildResult` 用 Lombok `@Builder` 但 `warnings` 字段未加 `@Builder.Default`，build() 后为 null（Python dataclass `field(default_factory=list)`） | fetch 502 `Collection.isEmpty() coll is null`；修复后正常 |
| 🟡 P2 | **`/api/accounts/batches` 参数名不匹配** | Java `@RequestParam Long formId` 期望 camelCase，前端/Python 契约是 `form_id` → Java 版账号批次功能 422 | 前端 `useAccounts.ts:94` 用 `form_id`；修复后 200 |
| 🟡 P2 | **oj-proxy 可选参数 `contest_id` 收不到** | 同上，`@RequestParam String contestId` 未声明 value | 修复后生效 |

**注**：`running→preparing` 在两端状态机中均允许（`running: [preparing, finished]`），非缺陷；`GET /api/rooms/{id}` 两版均无路由，Python 由 SPA 兜底返回 200、Java 修复后正确返回 404，属预期差异。

## 4. 遗留项（非 Java 重构引入，基线 Python 缺陷）

- **Python 旧版 PDF 中文导出 500**：fpdf 默认 helvetica 字体不含中文字形（`FPDFUnicodeEncodingException: Character "等" ... outside the range ... "helvetica"`）。Java 版导出正常（%PDF 魔数验证通过）。属于旧版基线缺陷，Java 重构已顺带修复。
- DOMjudge 9.0.0 API 不支持删除比赛（DELETE /api/contests/{cid} → 405），历史测试比赛残留在 DOMjudge 上，不影响功能（清理走 Web 端接口实现）。

## 5. 测试运行方式（可复现）

```bash
# 前置：旧版 Python :8800、DOMjudge :12345 运行中；构建并启动新版
cd project/backend && mvn -q -DskipTests package
DB_HOST=127.0.0.1 DB_PORT=5432 DB_NAME=contesthelper_test DB_USER=contesthelper \
DB_PASSWORD=contesthelper CONTESTHELPER_DATA_DIR=../data CONTESTHELPER_IS_DEV=0 \
SERVER_PORT=8801 java -jar target/contesthelper-backend-0.1.0.jar

# 1) DOMjudge 集成全流程（44 项断言，双端对照）
python3 docs/refactor-java/qa-report/domjudge_integration_test.py

# 2) 功能等价回归（60 项断言）
python3 docs/refactor-java/qa-report/equiv_test_v2.py

# 3) JUnit 单元测试
cd project/backend && mvn test
```

## 6. 建议的后续动作

1. **提交本轮修复**：`ContestPushService`（@Transactional ×2、List.of→ArrayList）、`DomjudgeClient.getJson`（完整 URL 支持）、`EventFeedService`（@Builder.Default）、`AccountsController`（form_id/contest_id 参数名）共 4 个文件
2. **将 `domjudge_integration_test.py` 接入 CI** 作为 DOMjudge 集成守护测试（与 equiv_test_v2.py 并列）
3. Python 旧版 fpdf 中文字体缺陷可在退役前忽略（Java 已正常）
4. 状态枚举化（push_status/contest.status → Java enum）仍为后续优化项
