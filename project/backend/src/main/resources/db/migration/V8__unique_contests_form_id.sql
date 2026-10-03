-- contests.form_id 一表一比赛的 DB 层硬约束（2026-10-03）
--
-- 背景：contests.form_id 上**没有任何索引/约束/外键**（\d contests 只有主键）。
-- 应用层的 assertNotUsedByOccupyingContest 校验原本在事务外做，
-- 两个并发 POST 同 form_id 会双双通过校验、各自建赛成功 —— 一表两比赛。
--
-- 现在占用语义已定为 {preparing, running, finished, archiving}
-- （只有 archived 释放表，但 archived 比赛仍占用这张表），
-- 所以 form_id 在**全表范围**唯一，不需要按状态做部分索引的排除。
--
-- 为什么用部分索引而不是普通 UNIQUE：
--   表结构允许 form_id 为 NULL（应用层虽强制非空，但列本身可空），
--   普通 UNIQUE 会让多行 NULL 互斥。`WHERE form_id IS NOT NULL` 只约束真实引用。
--
-- 唯一约束冲突由 createContest 捕获并转 409（ApiException.conflict），
-- 不落到 GlobalExceptionHandler 的 500 兜底里。
--
-- 上线前置检查：若库里已存在同 form_id 的多场比赛，本索引会创建失败。
--   查法见下方注释，创建前请先跑一遍。

-- SELECT form_id, count(*) AS n, array_agg(id ORDER BY id) AS contest_ids
-- FROM contests WHERE form_id IS NOT NULL GROUP BY form_id HAVING count(*) > 1;

CREATE UNIQUE INDEX IF NOT EXISTS uq_contests_form_id
    ON contests (form_id)
    WHERE form_id IS NOT NULL;
