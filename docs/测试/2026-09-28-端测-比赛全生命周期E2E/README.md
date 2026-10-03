# 比赛全生命周期 E2E 测试

## 文件清单

| 文件 | 用途 | 结果 |
|---|---|---|
| `e2e-seat-editor.mjs` | 机房座位编辑器（RoomsView）框选/拖拽/编号/删除 | ✅ 9/9 |
| `e2e-seat-handle.mjs` | 座位编号把手填充 | ✅ 16/16 |
| `e2e-contest-lifecycle.mjs` | 比赛全生命周期：建比赛 → 同步 DJ → 生成账号 → 推送 → 验证 → 归档 → 清理（真 DJ 9.0） | ✅ 10/10 |
| `mock/mock-domjudge.mjs` | Mock DOMjudge HTTP server（备用，已不需） | standalone |

**总 E2E：35/35 通过**

## e2e-contest-lifecycle.mjs 设计

### OJ 配置

- **OJ config id=4** "本地DOMjudge"，`base_url=http://172.18.0.1:12345`，`username=admin`，`password=TestAdmin2026`
- 容器内 gateway `172.18.0.1:18080` → host → `dj-domserver:12345`
- **真 DJ 9.0 API**（不是 mock）

### Round 9 修复

**Bug**：后端 `DomjudgeContestService.formatTimeForDj` 输入无时区字符串（如 `"2026-12-01 09:00:00"`）时输出 `2026-12-01T09:00:00` 无 tz 后缀，DJ API 9.0 报 400 `Can not parse start_time`。

**Fix**：无时区时按系统时区（Asia/Shanghai）解析 + 追加 offset 后缀（`+08:00`）。

**Test**：`DomjudgeContestServiceFormatTimeTest` 10 用例覆盖：
- naive local time → 加 +08:00
- ISO T 但无 tz → 加 +08:00
- ISO Z → +00:00
- 已有 +08:00 → 保留
- 紧凑 +0800 → 加冒号 +08:00
- null/blank → null
- invalid → 原值 fallback
- web 格式带 zone name

### 跑法

```bash
# 不需要 mock DJ 了，直接跑
cd ~/projects/nekovisi-platform
node "docs/测试/2026-09-28-端测-比赛全生命周期E2E/e2e-contest-lifecycle.mjs"
```

### 端到端覆盖

| 端点 | 真实调用 | DJ 调用 |
|---|---|---|
| `POST /api/contests/` | ✅ | — |
| `POST /api/contests/{id}/create-oj-contests` | ✅ | ✅ `POST /api/v4/contests` |
| `POST /api/contests/{id}/generate-accounts` | ✅ | —（纯本地账号生成） |
| `GET /api/contests/{id}/push-status` | ✅ | — |
| `GET /api/contests/{id}/verify-push` | ✅ | ✅ `GET /api/v4/teams?contest_id=...` |
| `PUT /api/contests/{id}/status` × 3 | ✅（状态机） | — |
| `POST /api/contests/{id}/cleanup` | ✅ | ✅ `DELETE /api/v4/{users,teams,contests}/*` |
| `GET /api/contests/{id}/cleanup-status` | ✅ | — |

### 状态机验证

测试真实走状态机：`preparing → running → finished → archived`（不是跳跃）

### m4 修复验证

`cleanup` 返回字段必须是 `status/deleted/failed/started_at/finished_at/errors`（**不是** `ok/message`）。
测试断言：包含 m4 字段 + 不包含旧字段。

### 已知限制

- Mock DJ 不需要了（已用真 DJ）
- DJ admin 凭据需要手动设置（详见 docs/操作/2026-10-03-domjudge-admin-reset.md）

### 历史

- 2026-10-03 Round 9：换成真 DJ 9.0，修复 start_time tz 格式 bug
- 2026-10-03 Round 8 P2-4 创建（基于用户提醒"oj的配置都没通你怎么做的e2e测试"）
- 修复：先误用 `accounts/generate` 路径，应为 `generate-accounts`；先误以为有 `push-to-oj` 端点，实际只有 `create-oj-contests`
- 2026-10-03 Round 9 升级：mock → 真 DJ 9.0
