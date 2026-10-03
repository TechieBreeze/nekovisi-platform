-- 报名表冻结历史数据回填（V6 的补漏，2026-10-03）
--
-- V6 只加了 frozen 列，**没有回填历史数据**。后果：迁移前就已经归档的比赛，
-- 它们引用的报名表迁移后仍是 frozen=false —— 归档比赛的历史数据照样能被改/被删。
-- V6 自己的注释就写着「实测库里 8/13 个归档比赛已经因为源表被删中招」，
-- 所以这一步是必需的。
--
-- 回填规则（刻意保守）：
--   只冻结「引用它的比赛**全部**是 archived」的表。这正是运行时 archiveContest
--   走过的路径（比赛 archived → 冻结它唯一的表），所以回填结果与
--   「如果当初就有这个功能」的结果一致。
--
-- 不自动冻结的情况：一张表同时被 archived 比赛和活着的比赛引用。
--   自动冻结会冻死活比赛（报名/改表全被 400），而自动不冻结会让归档比赛
--   的历史继续裸奔。两种都不可接受 → 只能人工判断，所以只打 WARN 日志列出
--   表名 + 引用者，交给运维处理，不在迁移里替人做决定。
--
-- 说明：V6 已在本机执行过，本文件**不能**改 V6（Flyway 校验和会不匹配导致启动失败），
-- 所以回填单独作为 V7。开发库已清空，回填影响 0 行是正确结果。

UPDATE registration_forms f
SET frozen = TRUE,
    frozen_at = now()
WHERE f.frozen = FALSE
  AND EXISTS (SELECT 1 FROM contests c WHERE c.form_id = f.id)
  AND NOT EXISTS (
        SELECT 1 FROM contests c
        WHERE c.form_id = f.id
          AND c.status <> 'archived'
      );

-- 混合引用（archived + 活着）→ 不自动冻结，WARN 列出表名与全部引用者
DO $$
DECLARE
    mixed RECORD;
BEGIN
    FOR mixed IN
        SELECT f.id AS form_id,
               f.name AS form_name,
               string_agg(c.id || '(' || c.status || ')', ', ' ORDER BY c.id) AS refs
        FROM registration_forms f
        JOIN contests c ON c.form_id = f.id
        WHERE c.status <> 'archived'
        GROUP BY f.id, f.name
    LOOP
        RAISE WARNING
            '回填未冻结：报名表 %「%」同时被未归档比赛引用（%）。'
            '请人工确认：若这些比赛最终会归档，迁移后手工执行 '
            'UPDATE registration_forms SET frozen = TRUE, frozen_at = now() WHERE id = %;',
            mixed.form_id, mixed.form_name, mixed.refs, mixed.form_id;
    END LOOP;
END $$;
