-- 报名表冻结 + 一表一比赛（2026-10-03）
--
-- 背景：一张报名表可被多场比赛共用（库里实测最多 8 场），于是：
--   1. 归档比赛的 registration_count / form_name 是实时 COUNT/读取的，
--      源表被删后归档比赛的历史数据就消失了（实测 8/13 个归档比赛已中招）。
--   2. 改一张共用表会同时影响所有引用它的比赛，包括已归档的。
--
-- 方案（已确认）：
--   - 一表一比赛：一张表同一时刻只能被一个「非终态」比赛占用。
--     归档态的引用不占用（源表归档后可以拿去建新比赛）。
--   - 比赛归档时冻结其报名表；冻结后该表**任何形式的写操作都被拒绝**，
--     直到冻结它的比赛被删除（删除比赛时自动解冻）。
--   - 字段定义（fields）也一并冻结：改了 fields 而已有 records 存的是旧 key，
--     历史数据会错位。
--
-- 本迁移只加 frozen 列。frozen_at 记录冻结时间，便于排查是哪场比赛冻结的
-- （frozen_by_contest_id 存在 contests 表，反查即可，故不冗余存 id）。
ALTER TABLE registration_forms
    ADD COLUMN IF NOT EXISTS frozen BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE registration_forms
    ADD COLUMN IF NOT EXISTS frozen_at TIMESTAMP NULL;

CREATE INDEX IF NOT EXISTS idx_registration_forms_frozen
    ON registration_forms (frozen);
