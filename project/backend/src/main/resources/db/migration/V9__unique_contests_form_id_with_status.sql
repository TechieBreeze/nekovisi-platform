-- contests.form_id 唯一索引加状态条件（2026-10-03）
--
-- 背景：V8 建的 uq_contests_form_id 是**无状态条件**的部分唯一索引：
--     CREATE UNIQUE INDEX uq_contests_form_id ON contests(form_id) WHERE form_id IS NOT NULL
-- 唯一性覆盖全表，于是 **archived 比赛也永久占用 form_id**。而代码侧
-- RegistrationFormGuard.OCCUPYING_STATUSES = {preparing, running, finished, archiving}
-- 明确**不含 archived**，RegistrationFormFreezeIntegrationTest.占用集合_四种状态都算占用
-- 也断言了这点 —— 索引口径与代码口径漂移。
--
-- 实测（真实 PostgreSQL 复现）：一场 archived 比赛用 form_id=901，
-- 再建一场 preparing 比赛用同一张表。按代码语义合法（archived 不占用），
-- 但 DB 报 duplicate key value violates unique constraint "uq_contests_form_id"。
--
-- ── 决定：索引加状态条件，archived 释放表 ──────────────────────
-- 新谓词：WHERE form_id IS NOT NULL AND status <> 'archived'
-- 与 OCCUPYING_STATUSES 逐字对应，不需要改任何已有业务逻辑。
--
-- 两条守卫是**互补**的，缺一不可：
--   本索引管「DB 层面同 form_id 不会有两场未归档比赛」（并发建赛的硬保证）
--   冻结守卫管「已归档比赛的历史快照表不能被新比赛拿去用」
-- 只留索引：archived 不再占索引位，若该表 frozen=false 就能被新比赛抢走。
-- 只留冻结：非 frozen 的脏数据表可被两场比赛同时引用。
--
-- 不选「保留无状态索引 + 把 archived 纳入 OCCUPYING_STATUSES」，因为那会
-- 同时反转解冻/删表守卫：unfreezeIfUnreferenced 与 deleteForm 都按
-- OCCUPYING 判定，archived 纳入后 deleteForm 会永远拒绝删除归档比赛的表，
-- 用户连"手动拆掉历史关联"这条逃生口都没有了。
--
-- ═══ 两个实测出来、决定了本文件形态的事实 ═══
--
-- 事实 1：Flyway 按版本号顺序执行，V8 的无状态索引在
--   「archived + 活比赛共用一张表」的老库上**创建失败**
--   （ERROR: could not create unique index "uq_contests_form_id"
--     DETAIL: Key (form_id)=(901) is duplicated.），
--   V8 被记为 success=false，此后任何 migrate 都被 Flyway 拒绝，
--   **V9 根本轮不到执行**。所以本文件不能假设 V8 成功过 ——
--   DROP INDEX IF EXISTS 让"索引已存在"和"从未建成"两种情况都能往下走。
--
-- 事实 2：contests.form_id 是 **NOT NULL**（V1 建表即 NOT NULL，
--   实体上也是 @Column(name = "form_id", nullable = false)）。
--   实测 UPDATE contests SET form_id = NULL WHERE id = 4; → UPDATE 0 / not-null violation。
--   于是「把多余比赛的 form_id 置 NULL」这条常见的数据清理手段在这里
--   **执行不了**。任务里建议的正是这条，实测走不通，因此改为
--   硬失败 + 给出可操作的人工修复步骤（见下方闸门）。
--
-- ── 脏数据处理：可自动裁决的自动处理，不可裁决的明确报错 ──────
-- 判定口径与新索引谓词完全一致 —— 任何一张表只要还有 ≥2 条非 archived
-- 引用，新索引就建不起来。逐类处理：
--
--   (A) 一张表被**多场 archived** 引用 → 合法（archived 不占索引位）。
--       什么都不做。这正是"归档释放表"要支持的数据形态。
--   (B) 一张表被 **archived + 至少一场非 archived** 引用 → 新索引建不起来。
--       看似能"摘掉非 archived 那几条"，但 form_id NOT NULL 让"摘掉"
--       无处安放：要么把比赛删了（连带丢 oj 实体/账号/座位，不可逆），
--       要么把 form_id 置空（NOT NULL 拒绝），要么给这些比赛各造一张新表
--       顶上（凭空造数据 + registrations 按 form_id 关联会与新表脱钩，
--       那场比赛的报名历史会静默消失）。三条路都是迁移不该替人做的决定。
--       → 报错，附带表 id 与全部引用者，让运维自己去解绑。
--   (C) 一张表被**多场非 archived** 引用 → 同样建不起来，且连"谁是归属者"
--       都无从判断（没有 archived 可当锚点）。
--       → 报错，同上。
--
-- 报错而不是"建个半成品索引"是刻意的：PostgreSQL 的 DDL 是事务性的，
-- Flyway 也把每个迁移包在一个事务里，所以 RAISE EXCEPTION 会让本迁移
-- **整体回滚**，不留任何改动，用户看到的是一条能照着改的具体指令，
-- 而不是启动后偶发的唯一约束冲突。
--
-- 说明：V6/V7/V8 已在本机执行过，不能改（Flyway 校验和会不匹配导致启动失败），
-- 所以本修正作为 V9。

-- ── 闸门：列出所有违反新谓词的表并报错 ────────────────────────
-- 一条 RAISE EXCEPTION 报一张表，消息里带上 form_id 和全部引用者
-- （id + status），运维照着就能定位。
DO $$
DECLARE
    dirty RECORD;
BEGIN
    FOR dirty IN
        SELECT c.form_id,
               count(*) FILTER (WHERE c.status <> 'archived') AS active_n,
               count(*) FILTER (WHERE c.status =  'archived') AS archived_n,
               string_agg(c.id || '(' || c.status || ')', ', ' ORDER BY c.id) AS refs
        FROM contests c
        WHERE c.form_id IS NOT NULL
        GROUP BY c.form_id
        HAVING count(*) FILTER (WHERE c.status <> 'archived') > 1
    LOOP
        IF dirty.archived_n > 0 THEN
            RAISE EXCEPTION
                '[V9] 迁移中止：报名表 % 同时被 % 场未归档比赛与 % 场已归档比赛引用（%）。'
                'contests.form_id 是 NOT NULL，无法把多余引用置空拆开（迁移不替人删比赛、'
                '也不凭空造新报名表）。请人工把未归档比赛改绑到各自的新报名表后重跑。'
                '本次迁移已整体回滚，未做任何修改。',
                dirty.form_id, dirty.active_n, dirty.archived_n, dirty.refs;
        ELSE
            RAISE EXCEPTION
                '[V9] 迁移中止：报名表 % 被 % 场未归档比赛同时引用（%），'
                '无法自动判定哪一场才是它的归属者。请人工为每场比赛各建一张报名表'
                '并改绑后重跑。本次迁移已整体回滚，未做任何修改。',
                dirty.form_id, dirty.active_n, dirty.refs;
        END IF;
    END LOOP;
END $$;

-- ── 重建索引：先 DROP 再建（不留下同名旧定义）─────────────────
-- IF EXISTS 覆盖"V8 从未建成"（事实 1）；没有 IF NOT EXISTS 是刻意的 ——
-- 万一存在一个**同名但谓词不同**的索引，IF NOT EXISTS 会静默跳过，
-- 迁移"成功"了但语义没修好，正是本文件要消灭的那类漂移。
DROP INDEX IF EXISTS uq_contests_form_id;

CREATE UNIQUE INDEX uq_contests_form_id
    ON contests (form_id)
    WHERE form_id IS NOT NULL AND status <> 'archived';

-- ── 验证索引真的带上了状态条件 ──────────────────────────────
-- 只查索引名的话，同名不同谓词也能骗过去。indpred 是内部节点树，
-- 直接 ::text 转出来是 opno/参数表示，要用 pg_get_expr 拿可读谓词。
DO $$
DECLARE
    pred text;
BEGIN
    SELECT pg_get_expr(i.indpred, i.indrelid) INTO STRICT pred
    FROM pg_index i
    JOIN pg_class c ON c.oid = i.indexrelid
    WHERE c.relname = 'uq_contests_form_id';

    IF pred IS NULL THEN
        RAISE EXCEPTION
            '[V9] uq_contests_form_id 没有 WHERE 谓词 —— 它会把 archived 比赛'
            '也算唯一，代码语义与索引再次漂移。';
    END IF;
    IF pred NOT LIKE '%status%' OR pred NOT LIKE '%archived%' THEN
        RAISE EXCEPTION
            '[V9] uq_contests_form_id 的谓词不含 status/archived（实际: %），'
            '与 RegistrationFormGuard.OCCUPYING_STATUSES 口径不一致。', pred;
    END IF;
    RAISE NOTICE '[V9] uq_contests_form_id 谓词已验证: %', pred;
END $$;
