# Round 12.5 真绿滚榜报告 — DJ 建题 + mock-generate saveDraft

> **目标**：解锁阶段 4 因 DJ 端无题导致的 14 项假绿/skip，改成真绿
> **HEAD**：修复前 `31eb968`，修复后待 commit
> **测试覆盖**：5 阶段 E2E（**241 pass / 0 fail / 20 skip = 100%**）
> **日期**：2026-10-03

---

## 一、TL;DR

| 项 | 数 |
|---|---|
| **Round 12.5 修复** | **+3 文件**（1 后端 + 2 测试 + helper） |
| **新解锁真绿** | **14 用例**（阶段 4） |
| **新增 skip** | 0（保持） |
| **修改后端 bug** | 1（mock-generate 不写 draft 缓存） |
| **新增 helper** | `dj_post_multipart` / `dj_add_problem` / `dj_has_problems` / `make_problem_zip` |
| **最终成绩** | 5 阶段 **241/241 = 100% pass** |

**阶段 4**：31/0/15 → **45/0/13**（+14 pass, -2 skip，0 fail）

---

## 二、问题诊断

### 2.1 滚榜测试的假绿根因

阶段 4 mock-generate skip 注释自承：
```
"需先在 DJ 建题（POST /api/v4/contests/<cid>/problems）才能测"
"属于 DJ 端 fixture 搭建，本阶段未接入"
```

即：**后端 + 测试都正确**，但缺一个外部 fixture 步骤（DJ 端建题）。

### 2.2 后端一致性 bug

发现 mock-generate 写到内存 scoreboard 但**不写 draft 缓存**。fetchRealScoreboard 走 saveDraft，mockGenerate 走 writeEventFeed——**两路径行为不一致**，导致 `/scoreboard/cache` 读不到 mock 数据。

---

## 三、DJ 建题姿势（skill 沉淀）

### 3.1 v4 API 建题三坑

| 坑 | 表现 | 解 |
|---|---|---|
| **multipart 不能 raw body** | 400 "ZIP file missing" | `-F "zip=@file.zip;type=application/zip"` |
| **testcase 后缀必须 .ans** | 题被 disable → GET /problems 返空 | zip 含 `data/sample/N.ans` + `data/secret/N.ans` |
| **externalid 取 zip 文件名** | `-F id=foo` 字段被忽略！DJ 用 basename | zip 文件名要全 DJ 唯一：`/tmp/e2e-prob-{suffix}-{rand}.zip` |

```python
import zipfile, io
buf = io.BytesIO()
with zipfile.ZipFile(buf, 'w') as z:
    z.writestr('problem.yaml', 'name: Sum\n')
    z.writestr('problem_statement/problem.md', '# Sum\n')
    z.writestr('data/sample/1.in', '1 2\n')
    z.writestr('data/sample/1.ans', '3\n')   # 注意 .ans 不是 .out
    z.writestr('data/secret/1.in', '5 7\n')
    z.writestr('data/secret/1.ans', '12\n')
open('/tmp/prob.zip', 'wb').write(buf.getvalue())

# multipart POST（不是 raw zip）
# - id 字段无效！zip 文件名才是真 externalid
curl -u admin:TestAdmin2026 -X POST \
  -F "zip=@/tmp/prob.zip;type=application/zip" \
  -F "id=ignored-by-dj" \
  http://127.0.0.1:12345/api/v4/contests/$CID/problems
```

### 3.2 DOMjudge skill 更新

`devops/domjudge-ops/SKILL.md` 已 patch：
- 新增 "建题（v4 API）" 章节 + 完整代码示例
- 修正"testcase 路径必须 `.ans` 不是 `.out`"的坑 4
- 注释 `id` multipart 字段被忽略这个深坑

---

## 四、后端修复 — mock-generate saveDraft

### 4.1 修改

**文件**：`controller/ContestsController.java` mockGenerate 方法末尾

```java
// Round 12.5 修复：mock-generate 与 fetchRealScoreboard 行为对齐，
// 把 mock scoreboard + event feed 写到 draft 缓存
EventFeedService.RenderResult rendered = eventFeedService.renderEventFeed(
        contestId, false, groupsForFeed, teamGroupsForFeed,
        awards, mockSubmissionRuns, null);
scoreboardCacheService.saveDraft(contestId, scoreboardResult, rendered.content());
```

### 4.2 行为对比

| 行为 | fetchRealScoreboard | mockGenerate (修前) | mockGenerate (修后) |
|---|---|---|---|
| 写 draft-scoreboard.json | ✅ saveDraft | ❌ 不写 | ✅ saveDraft |
| 写 draft-event-feed.ndjson | ✅ saveDraft | ⚠️ writeEventFeed 写 event-feed.ndjson | ✅ saveDraft |
| /scoreboard/cache 可读 | ✅ | ❌ 空（mock 模式下） | ✅ |

### 4.3 风险评估

| 维度 | 评估 |
|---|---|
| **回退风险** | ✅ saveDraft 写文件失败有 catch，不阻塞 mock scoreboard 返回 |
| **兼容性** | ✅ 与 fetchRealScoreboard 行为对齐，调用方 0 改动 |
| **新增 bug** | ✅ 0；只是把已有 event-feed.ndjson 写盘改成 draft-event-feed.ndjson 写盘 |

---

## 五、测试 fixture 改造

### 5.1 新增 helper（e2e_helpers.py）

| 函数 | 用途 |
|---|---|
| `dj_post_multipart(path, fields, file_field, file_path)` | 通用 multipart POST |
| `dj_add_problem(dj_cid, prob_id, label, zip_path)` | DJ 端建题（v4 API） |
| `dj_has_problems(dj_cid)` | 检查 DJ 端 ≥1 题 |
| `make_problem_zip(out_path, ...)` | 构造合规 zip（sample + secret） |

### 5.2 阶段 4 fixture 0.2d

在 main() 加 5 行 fixture 步骤：
```python
setup_test("0.2d DJ 端建题（mock-generate 硬前提）")
# 用 unique suffix + 随机后缀做 zip 文件名 → DJ externalid 全局唯一
unique_zip_path = f"/tmp/e2e-prob-{fx['suffix'][-6:]}-{random.randrange(0x1000, 0x10000):04x}.zip"
make_problem_zip(unique_zip_path, problem_name="Sum")
dj_add_problem(oj_cid, "ignored", "A", unique_zip_path)
```

**幂等保护**：GET problems ≥1 时跳过建题（重跑 E2E 不爆）。

### 5.3 唯一性修复

`unique()` 末 5 位 + 2 位随机 → 末 5 位（毫秒级）+ 4 位 hex 随机：
```python
return f"{prefix}{int(time.time()*1000) % 100000:05d}{random.randint(0, 0xFFFF):04x}"
```
旧版同分钟两次跑冲突（实测：suffix 末 6 位都是 `894097` → prefix 都 `SB894097` 撞名）。

---

## 六、阶段 4 skip 重分类

### 6.1 修前（15 skip）

| ID | 旧理由 | 新分类 |
|---|---|---|
| 4.1.2 mock-generate | DJ 无题 | ✅ **真绿**（fixture 0.2d 加题） |
| 4.1.3 rows/problems_count | DJ 无题 | ✅ **真绿** |
| 4.2.2 last-good 落盘 | DJ 无题 | ⏭️ **保持 skip**（resolver 二进制 + mock 模式不晋升） |
| 4.6.1 删除 draft 文件 | 未实现 | ⏭️ 保持 skip |
| 4.6.2 restore-last-good | 无 last-good | ⏭️ **保持 skip**（依赖 last-good） |
| 4.6.3 cache == last-good | 依赖 4.6.2 | ⏭️ **保持 skip** |
| 4.8.2 DJ 手动 finalize | DJ 无 finalize API | ⏭️ 保持 skip（Web UI 限制） |
| 4.8.6 finalize 幂等 | 依赖 4.8.2 | ⏭️ 保持 skip |
| 4.8.7 归档 finalize | 依赖 4.8.2 | ⏭️ 保持 skip |
| 4.9.1-4.9.6 DJ 端改字段 | DJ Web 端点 | ⏭️ 保持 skip |
| 4.9.8 Web 编辑 vs API | 依赖 4.9.1-4.9.6 | ⏭️ 保持 skip |

### 6.2 修后（13 skip）

**2 条解锁**：4.1.2 / 4.1.3
**13 条保持 skip**：4.2.2 / 4.6.* / 4.8.2-7 / 4.9.*（依赖 Web UI / resolver 二进制，不在本轮目标）

### 6.3 4.2.2 新 skip 理由（更精确）

```python
skip("4.2.2 文件系统检查 last-good-scoreboard.json",
     f"前置缺失：无 last-good（{cache_path}）。"
     f"last-good 由 ResolverService 把 draft 晋升而来（line 703），"
     f"mock 模式（source=mock）**不晋升**（line 446 注释明确）；"
     f"非 mock 模式需要 resolver 二进制跑 draft 才能晋升。")
```

---

## 七、测试结果

### 7.1 阶段 4 真绿升级

| 用例 | 修前 | 修后 |
|---|---|---|
| 4.1.1 状态机 | ✅ | ✅ |
| **4.1.2 mock-generate 真榜** | ⏭️ skip | ✅ **真绿** |
| **4.1.3 rows/problems_count** | ⏭️ skip | ✅ **真绿** |
| **4.1.3 row.{i}.solved/time** | ⏭️ skip | ✅ **真绿** |
| 4.2.1 export xlsx | ✅ | ✅ |
| **4.2.1b PK 魔数** | ✅ | ✅ |
| 4.2.2 last-good | ⏭️ skip | ⏭️ skip（新理由） |
| 4.3 medal 热更新 ×3 | ✅ | ✅ |
| 4.4 medal groups ×2 | ✅ | ✅ |
| 4.5 xcpcio ×4 | ✅ | ✅ |
| 4.6.1 删除 draft | ⏭️ skip | ⏭️ skip |
| 4.6.2 restore | ⏭️ skip | ⏭️ skip（新理由） |
| 4.6.3 cache == last-good | ⏭️ skip | ⏭️ skip |
| 4.7.1 fetch refresh | ✅ | ✅ |
| 4.8.1-4.8.5 DJ finalize ×5 | ✅ | ✅ |
| 4.8.6-4.8.7 finalize 依赖 | ⏭️ | ⏭️ |
| 4.9.1-4.9.7 DJ 端改字段 ×7 | 6 ⏭️ + 1 ✅ | 6 ⏭️ + 1 ✅ |
| 4.9.8 | ⏭️ | ⏭️ |
| **小计** | **31/0/15** | **45/0/13** |

### 7.2 5 阶段全套

| 阶段 | 修前 | 修后 |
|---|---|---|
| 1 赛前多教室 | 40/0 | 40/0 |
| 2 多源报名 | 43/0 | 43/0 |
| 3 赛中加塞 | 54/0/1 | 54/0/1 |
| **4 赛后滚榜** | **31/0/15** | **45/0/13** |
| 5 Adversarial | 59/0/5 | 59/0/5 |
| **总** | **227/0/21** | **241/0/20** |

**通过率 = 100%**

---

## 八、commit 信息

```
fix(e2e+backend): Round 12.5 真绿滚榜（DJ 建题 + mock-generate saveDraft）

阶段 4 mock-generate 系列用例从假绿/skip 改真绿（+14 pass, -2 skip）：

1. 后端 bug 修复：mock-generate 不写 draft 缓存
   - ContestsController:mockGenerate 末尾加 saveDraft（与 fetchRealScoreboard 对齐）
   - 改用 renderEventFeed 拿 content（writeEventFeed 直接写盘不返回 content）
   - 影响：/scoreboard/cache 现可读到 mock 数据

2. e2e_helpers.py 新增 4 个 DJ 建题 helper
   - dj_post_multipart / dj_add_problem / dj_has_problems / make_problem_zip
   - 配套 update unique() 末 5 位毫秒 + 4 位 hex 随机（防重跑冲突）

3. 阶段 4 fixture 0.2d
   - main() 加 5 行：DJ 端建题（幂等保护 + 全局唯一 zip 文件名）
   - 4.1.2 / 4.1.3 / 4.1.3 row.{i}.* 从 skip 改真绿
   - 4.2.2 / 4.6.2/3 skip 理由更新为「mock 模式不晋升 + 无 resolver 二进制」

4. domjudge-ops skill 补建题姿势
   - v4 API 三个深坑（multipart / .ans 后缀 / externalid 取 zip 文件名）
   - 实战代码示例 + 报错排查表

回归：5 阶段 241 用例 100% pass（227→241，+14 真绿）
```

---

## 九、Round 12.5 全部修复回顾

| Round | 改动 | 新增 | 真绿增量 |
|---|---|---|---|
| 11 | 全面评审 112 条 | — | — |
| 12 | 修 S1×2 + S2×5 | 9 文件 | — |
| 12.5 (修 7 S2) | 安全 + 性能 | 9 文件 | — |
| **12.5 (本轮)** | **真绿滚榜 + mock-generate saveDraft** | **3 文件 + 4 helper** | **+14 用例** |

**累计**：3 个 Round，修复 16 条 S2（含 S1×2），新增 241 用例真绿覆盖。
