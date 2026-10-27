# 真实 DOMjudge、PostgreSQL 与浏览器全链路实测

日期：2026-10-27；分支：`codex/contest-lifecycle`；修改未 commit/push。

## 结论

**本机真实链路已跑通**：报名/分组 → 正赛和热身赛创建 → 账号生成与推送 → 排座/重排 → 真实提交与判题 → 封榜/一血/奖牌 → OJ审定 → 赛果归档 → 删除远端比赛和账号 → 离线重建滚榜 → 浏览器播放至终榜。

36项最终现场检查全部通过；额外61项真实 PostgreSQL 测试全部通过。机器最初连接 Docker 需要沙箱授权，提升执行权限后发现服务可用，已据此补齐上一轮验证边界。

## 测试环境与隔离

| 组件 | 本次实际使用 |
|---|---|
| OJ | 用户本机 `domjudge-server`，DOMjudge 9.0.0，localhost:80 |
| OJ数据库/判题 | 既有 `domjudge-db` / `domjudge-judgehost`，真实 MariaDB + judgehost |
| 平台数据库 | 本轮新建 `nekovisi-lifecycle-pg-20261027`，PostgreSQL 16.14，仅映射127.0.0.1:15432 |
| 平台后端 | 当前分支编译类，独立18800端口，Hibernate ddl-auto=validate |
| 前端 | 当前源码Vite，独立15173端口，专用代理指向18800 |
| 测试比赛 | `NVLC1027122143`，独立报名表和2间机房；另有 `-warmup` |
| 数据目录 | backend/target/live-lifecycle，和原项目数据目录隔离 |

现有管理员的初始密码已失效。通过本机容器配置取得测试所需的数据库管理连接，创建临时测试管理员，没有改原管理员密码。临时凭据和账号密码只保存在被忽略的 target 目录，未写入本文、版本化脚本或公开证据。

浏览器播放使用通过HTTP登录取得的测试会话，由专用本地代理携带；未把原业务会话或原管理员密码用于测试，也未把浏览器登录控件操作计入已验证项目。

## 两个实测发现与修复

### 1. 全新 PostgreSQL 无法启动

旧迁移 V1 只建 users，V2 已开始 ALTER TABLE seats，而其他业务表要等 Hibernate 启动才创建。真实空库报 PostgreSQL `42P01: relation "seats" does not exist`。

新增 `B1__initial_business_schema.sql`，补齐V2以前的15张表（含users），之后继续执行V2–V10。使用 Flyway 原生baseline migration，保留历史V1–V9及其校验和；既有环境忽略新的B基线。行为参考 [Flyway官方基线迁移说明](https://documentation.red-gate.com/flyway/flyway-concepts/migrations/baseline-migrations)。

实际证明：

- 完全空数据库应用B1、V2–V10，然后Hibernate严格校验通过。
- 模拟历史Hibernate先建表、Flyway执行原V1–V9的环境，加入B1后正常验证并升级V10，V1仍是原SQL迁移。
- 同一选手同类账号重复时，V10失败并事务回滚，2条原账号均保留；只修正测试重复记录后升级成功，原账号名/密码保留。

### 2. DOMjudge 9 再次同步返回422

比赛初次创建成功，再次同步却被拒绝。检查真实编辑表单发现，它没有 `contest[penaltyTime]`，该版本使用全局罚时；原代码把不存在的字段加入表单，Symfony返回 `This form should not contain extra fields`。

修复为：表单有该字段才直接提交；没有该字段时，通过带Basic认证的API读取**外部比赛ID**对应的当前罚时，仅当配置一致才继续。不同值会拒绝本次编辑，避免修改全局设置影响其他比赛。新增本地HTTP表单回归，验证不会提交不存在的字段，以及不一致时不提交其他更改。

本次正赛/热身赛均再次同步成功、errors为空。

## 真实业务检查

1. 导入6名选手，按Senior/Junior分组，各关联一间机房；编号为7/11/42和3/13/37。
2. 创建正赛和热身赛，生成12个账号，12个均推送成功；回读正赛仅包含6个正赛队伍。
3. 已推送账号强制重排后账号/密码保持，座位回连正确；直接SQL联查确认悬空或错配引用为0。
4. 向正赛导入3道独立测试题，发送13次真实C语言提交，judgehost实际编译并得到9个AC、3个WA、1个CE。
5. 为快速覆盖封榜窗口，使用管理员API指定比赛内提交时间；没有直接写判题结果，也没有通过SQL伪造终榜。
6. 快照包含6队、3题、9条待揭晓提交；零提交队伍仍在榜。封榜后B/C题一血不会提前展示。
7. Bob的B题先CE再AC，AC时间105分钟，最终该题罚时仍为105，CE不加罚；终榜每队解题数、总罚时与滚榜重算完全一致。
8. 分组各独立1金/1银/0铜，Alice和Carol为金，Eve和Dave为银，Bob及零解题的Zero不获奖；验证同罚时下按最后AC时间决定Eve先于Bob。
9. 未在OJ审定时发起归档，平台拒绝并回退finished；远端比赛及6支正赛队伍保留，没有开始删除。
10. 在DOMjudge真实审定页面提交finalize，API回读finalized时间非空；随后归档成功，清理结果deleted=26、failed=0、errors=[]。
11. 正赛和热身赛均返回404，12个测试队伍/账号实际不存在；报名表冻结，本地档案仍保留12个账号、事件流和终榜。
12. 删除OJ比赛后，从永久档案重新生成槽位2和槽位3，source=archive，数据与档案逐字段一致。
13. 浏览器使用槽位2实际自动滚榜至终榜，待揭晓格为0；最终6队排名、解题数、罚时与OJ一致。

| 最终名次 | 队伍 | 解题 | 罚时 | 分组奖项 |
|---|---|---|---|---|
| 1 | Alice | 2 | 125 | Senior 金 |
| 2 | Carol | 2 | 130 | Junior 金 |
| 3 | Eve | 2 | 155 | Senior 银 |
| 4 | Bob | 2 | 155 | 无 |
| 5 | Dave | 1 | 110 | Junior 银 |
| 6 | Zero | 0 | 0 | 无 |

![真实归档比赛的浏览器终榜](images/rollcall-final.png)

## PostgreSQL回归范围

10个类，共61项，全部通过：基线/升级迁移2项、占用唯一索引4项、报名冻结10项，以及既有7类45项删除/解冻/同步/分配兼容回归。数据库与档案目录均为独立测试资源，关闭旧TestFixtureCleaner，未连接默认5432或已有业务库。

常规后端隔离验证脚本在本次代码调整后再次通过。新增PostgresBaselineMigrationTest为显式opt-in；默认未提供真实数据库URL时它的2项测试跳过。前端沿用本轮已通过的187项测试和构建，本次补充真实浏览器播放验证。

## 证据与复跑

- [机器可读实测记录](07-live-evidence.json)：36项最终检查、61项测试统计、浏览器终榜读回和清理结果；没有凭据。
- [分阶段实测脚本](live-domjudge-lifecycle.py)：需要requests、beautifulsoup4和可丢弃后端；work-dir必须放在被git忽略的目录。
- 初始榜单截图：images/rollcall-before.png；最终榜单截图：images/rollcall-final.png。

脚本阶段按 `setup → push → problems → submit → judgements → snapshot → reject_unfinalized → finalize → archive` 执行；各阶段记录本轮新建ID，失败后按阶段恢复。`offline`可单独复测已归档比赛。setup只创建NVLC前缀的新比赛，不复用已有报名表或比赛ID。

脚本从work-dir中的connection-private.json或LIVE_BACKEND_PASSWORD/LIVE_OJ_USER/LIVE_OJ_PASSWORD环境变量读取凭据。不要把密码写进命令行或提交到仓库。工作目录还需要本机DOMjudge示例hello.zip和其accepted.c，用于导入独立题目和真实判题。

示例（已有隔离实例和私有配置时）：

```powershell
python '.\docs\审查\2026-10-27-比赛全生命周期业务审查\live-domjudge-lifecycle.py' offline --work-dir project/backend/target/live-lifecycle
```

真实迁移测试的opt-in入口：`-Dtest=PostgresBaselineMigrationTest -Dlifecycle.pg.url=jdbc:postgresql://127.0.0.1:15432/lifecycle_tests`。该角色需要在专用测试实例创建/删除临时数据库的权限；测试只删除自身生成的nvlc_migration_随机数据库。

## 清理与剩余边界

本轮测试比赛/热身赛、12队/12账号由平台归档清理；另外创建的3道测试题、4个测试类别、1个测试组织和临时管理员也已移除。核对测试前后既有比赛、队伍、账号ID集合完全一致；测试元数据余量为0。

独立后端、前端和PostgreSQL测试容器在实测结束后停止；数据库容器保留为停止状态供复查。没有停止用户原来的DOMjudge、MariaDB或judgehost，也没有部署或提交本次分支。

本次是6队小规模、本机DOMjudge9.0.0的验证；不等于生产压力测试、全部重判/网络故障组合验证或多实例任务安全证明。用户原业务数据库尚未升级，部署前仍应备份并在副本检查重复身份。
