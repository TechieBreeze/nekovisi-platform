# 滚榜验证脚本

这些脚本跑真实环境（`http://127.0.0.1:8800`，后端托管的前端产物），不是 mock。

## 前置

```bash
cd docs/设计/2026-10-04-本地化滚榜与颁奖缓存区/scripts
npm install          # 只装 playwright-core，复用系统 /usr/bin/google-chrome
```

## 凭据（不要写进脚本）

```bash
export ROLLCALL_USER=admin
export ROLLCALL_PASSWORD='<你的平台密码>'

# DOMjudge 相关脚本（dj-*.mjs）另需：
export DJ_ADMIN=admin
export DJ_PASSWORD='<你的 DJ admin 密码>'
```

`ROLLCALL_PASSWORD` 不设时脚本直接退出（码 2），不会静默用默认值。

## 槽位

多数脚本依赖**槽位 1 已有演示数据**（40 队 / 13 题 / 43 条待揭晓）。
造数据：

```bash
python3 make-big-feed.py > /tmp/big-feed.ndjson
# 把 feed 放到容器的比赛缓存目录，再走官方端点入槽：
#   sudo docker exec -i nekovisi-backend sh -c \
#     'mkdir -p /app/data/<contestId>/resolver && cat > /app/data/<contestId>/resolver/last-good-event-feed.ndjson'
#   POST /api/rollcall/snapshot-from-cache/<contestId>?slot=1&source=last_good&overwrite=true
```

## 脚本

| 脚本 | 守什么 |
|---|---|
| `verify-elevator.mjs` | 电梯式移动：速度在目标切换时连续、越滚越快、到位前减速停稳 |
| `verify-reveal-complete.mjs` | 每条待揭晓都有 reveal step（无蓝格子残留）、名次无错序、无瞬移 |
| `verify-autoplay.mjs` | 自动播放节奏：不是 60 步/秒瞬放，speed 档位等比缩放停顿 |
| `verify-fastclick.mjs` | 快速连点后镜头能收敛、行精确排开 |
| `verify-40teams.mjs` | 40 队数据能从槽位加载并播放、跨标签页同步 |
| `verify-menu-entry.mjs` | 侧边栏「功能 → 滚榜」入口、设置页可点 |
| `verify-contest-filter.mjs` | 比赛下拉按状态分组、排除 archived/preparing、无封榜期标记 |
| `verify-select-regression.mjs` | 扩展 Select 组件的 group 字段后，现有的 8 处调用不受影响 |
| `verify-e2e-player.mjs` | 播放台从真实槽位加载 + 快捷键同步 |
| `verify-file-protocol.mjs` | 槽位文件协议（slot-N/{data,meta}.json） |
| `verify-plan-order.mjs` | 步进顺序：榜尾→榜首，队内按题号 |
| `verify-rollcall-semantics.mjs` | 完整榜单、失败 pending、罚时、首杀语义 |
| `verify-standalone.mjs` | 单文件 demo（`file://` 双击可跑） |
| `build-standalone-demo.py` | 用 esbuild 重新生成单文件 demo |
| `make-big-feed.py` | 生成 40 队 / 709 提交的 ICPC event feed（固定随机种子） |

`dj-*.mjs` 是 DOMjudge 建题流程探查脚本，完整操作说明见
`docs/操作/2026-10-04-domjudge建题流程实测.md` 与 `domjudge-ops` skill。

## 调内核的调试出口

播放台挂 `window.__resolver`（生产构建下 Vue 的 `exposed` 摸不到 DOM）：

```js
window.__resolver.state      // { step, total, speed, auto, scroll, scrollVel, scrollGap, ... }
window.__resolver.anims()    // 每支队伍 { id, rank, value, xTarget, gap }
window.__resolver.order()     // 当前名次顺序
```

测速度曲线直接读 `scrollVel`（行/秒），别用帧差分 —— 40ms 采样在 30fps 下会
混入锯齿，测不出真实曲线。
