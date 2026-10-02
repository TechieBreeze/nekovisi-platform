# 比赛全生命周期 E2E 测试

## 文件清单

| 文件 | 用途 | 结果 |
|---|---|---|
| `e2e-seat-editor.mjs` | 机房座位编辑器（RoomsView）框选/拖拽/编号/删除 | ✅ 9/9 |
| `e2e-seat-handle.mjs` | 座位编号把手填充 | ✅ 16/16 |
| `e2e-contest-lifecycle.mjs` | 比赛全生命周期：建比赛 → 同步 DJ → 生成账号 → 推送 → 验证 → 归档 → 清理 | ✅ 10/10 |
| `mock/mock-domjudge.mjs` | Mock DOMjudge HTTP server（绕开真实 DJ 401） | standalone |

**总 E2E：35/35 通过**

## e2e-contest-lifecycle.mjs 设计

### 为什么需要 mock DJ

真实 DOMjudge 容器 (`dj-domserver`) 在跑，但 **admin 密码未知**（生成时 `data/passwords/initial_admin_password.secret` 里是初始密码，admin 登录后必然已改过）。从 `localhost:12345/api/v4/` 任何账号都返回 401。

### 解决思路

- 在 host 启 `mock/mock-domjudge.mjs`（HTTP server，监听 18080）
- 创建专用 OJ config `mock-dj-for-e2e`，base_url 指向 `http://172.18.0.1:18080`（容器内 gateway）
- 容器内 `nekovisi-backend` 通过 `172.18.0.1:18080` → host 18080 → mock DJ
- Mock DJ 接受任意 username/password，内存存 contests/users/teams

### 跑法

```bash
# 终端 1
cd docs/测试/2026-09-28-端测-比赛全生命周期E2E/mock
node mock-domjudge.mjs

# 终端 2
cd ~/projects/nekovisi-platform
node "docs/测试/2026-09-28-端测-比赛全生命周期E2E/e2e-contest-lifecycle.mjs"
```

### 端到端覆盖

| 端点 | 真实调用 | Mock DJ 调用 |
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

- Mock DJ 不会真正校验 OAuth / 角色权限 — 只测 push 链路完整性
- 不验证 generate-accounts 的账号是否真的能在 DJ 端登录（那需要 DJ auth）
- 不测 PushTaskService 后台异步（异步任务用轮询 push-status 覆盖）

### 历史

- 2026-10-03 Round 8 创建（基于用户提醒"oj的配置都没通你怎么做的e2e测试"）
- 修复：先误用 `accounts/generate` 路径，应为 `generate-accounts`；先误以为有 `push-to-oj` 端点，实际只有 `create-oj-contests`
