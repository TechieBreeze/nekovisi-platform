# 滚榜验证脚本

> 2026-10-25：按行推进、焦点交接和公告时机的当前验收入口是前端目录中的
> `npm run test:rollcall`，无需服务器、登录或导出槽位。
> 真实浏览器入口见 [浏览器回归](../../2026-10-25-滚榜流程校准与改造/04-浏览器回归.mjs)。
> 下文保留旧环境脚本说明；其中按焦点队名次锚定镜头、按固定点击次数遍历计划的断言
> 不能再作为新流程的通过标准。当前规则见 [正确滚榜逻辑](../../2026-10-25-滚榜流程校准与改造/01-正确滚榜逻辑.md)。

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

多数脚本依赖**槽位 1 已有演示数据**（校赛级：120 队 / 13 题 / 300 条待揭晓 /
1700 提交，其中 K/L/M 三题是封榜后一血）。**686 步的完整回归要跑 15 分钟以上**
（每步都要等动画到位），
迭代时优先用 `verify-step-semantics.mjs`（jsdom 直跑内核，1~2 秒）。
造数据：

```bash
python3 make-big-feed.py --out /tmp/feed.ndjson          # 120 队校赛规模
python3 make-big-feed.py --teams 200 --pending 400       # 更大
python3 make-big-feed.py --problems 11                  # 11 题（A~K）
python3 make-big-feed.py --late-problems 3              # 最后 3 题封榜前零 AC（造封榜后一血）

# 灌进槽位（走正式端点，不新增写槽接口）
sudo docker exec -i nekovisi-backend sh -c \
  'mkdir -p /app/data/<contestId>/resolver && cat > /app/data/<contestId>/resolver/last-good-event-feed.ndjson' \
  < /tmp/feed.ndjson
curl -b cookies -X POST \
  'http://127.0.0.1:8800/api/rollcall/snapshot-from-cache/<contestId>?slot=1&source=last_good&overwrite=true'
```

固定 `--seed`（默认 20261004）→ 数据可复现。

## 脚本

| 脚本 | 守什么 |
|---|---|
| `verify-elevator.mjs` | 电梯式移动：速度在目标切换时连续、越滚越快、到位前减速停稳 |
| `verify-reveal-complete.mjs` | 每条待揭晓都有 reveal step（无蓝格子残留）、名次无错序、无瞬移 |
| `verify-autoplay.mjs` | 自动播放节奏：不是 60 步/秒瞬放，speed 档位等比缩放停顿 |
| `verify-step-semantics.mjs` | 步进语义（见下）—— jsdom 直跑，1~2 秒 |
| `verify-camera-anchor.mjs` | 镜头锚在行号上：上爬不带着镜头跑、被挤下来的队接手 |
| `capture-trace.mjs` | **真实浏览器逐次点击日志**（开 `__resolver.setTrace(true)` 后导 JSON） |
| `trace-rollcall.mjs` | 离线轨迹查询：`--from/--to/--teamname/--back/--dups` |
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
| `make-big-feed.py` | 生成校赛级 event feed（默认 120 队 / ~1700 提交 / 260 条待揭晓）。参数：`--teams/--problems/--pending/--ac-ratio/--late-problems/--seed/--out` |

`--late-problems N` 让**最后 N 道题在冻结期前零 AC**。这些题的一血必然发生在
封榜后，滚榜揭晓时才有「一血停顿」可弹 —— 否则生成器给每题都摊到 0~5 分的早期 AC，
一血全在封榜前（已是 SOLVED+★），滚榜全程 0 次一血停顿（120 队实测）。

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

## 内核步进语义（改 plan 用这个）

`verify-step-semantics.mjs` 在 Node（jsdom）里**直接 mount 生产内核**跑滚榜计划，
不经过浏览器。改一次 `plan()` 迭代周期 1~2 秒，而不是 build + docker cp 一轮
（~3 分钟），出错时还能看到「哪一行、哪支队」的明细而不只是一个结果数字。

```bash
./prepare-kernel-test.sh        # 编译内核 + 导出 body 骨架 + 拉槽位数据
node verify-step-semantics.mjs
```

输入产物（`resolverKernel.cjs` / `resolverBody.html` / `slot1.json`）是生成的，
已 gitignore。跑之前先 `npm install`（需要 `jsdom`）。

它守的四条现场反馈：

| 断言 | 对应反馈 |
|---|---|
| 每支队的每一格揭晓前都有 row 停留（不跳队） | ① 继续揭晓的是被挤下来的队 |
| 队内按题号逐步揭晓（不一步跨队） | ② 揭晓完最后一条不立刻跳下一队 |
| 一血与奖牌分两次停顿（★ 无样本时 skip） | ③ 既有一血也有奖牌时 |
| 有待揭晓的队都被揭晓 | ④ 名次变动后不跳过 |
| plan 无漏揭晓 | 封榜后没 AC 的提交也必须揭晓 |
| 有颁奖停顿 | 颁奖环节存在 |
| 弹卡时镜头不动 | 弹一血视线跟着记录往上跑 |

### 判据为什么不用「镜头焦点」

镜头焦点 `S.cur` 是「教练正在念的那支队」，与「这一步揭晓了谁」在名次已经
升到顶端的队上会分离（008 升到名次 3 时揭晓它，镜头却停在名次 10 那行）。
早期版本从焦点反推语义，误报了 4 处。①②④ 改成**直接查 plan 的结构**，
用与内核相同的排序规则模拟一遍 plan 逐步走，这才是官方的
`run.team === teams[currentRow]` 不变量。
