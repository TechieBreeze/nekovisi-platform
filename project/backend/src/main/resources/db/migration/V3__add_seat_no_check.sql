-- V3: seat_no 必须为正整数（应用层 batchUpsert 已加校验，DB 层兜底约束）
-- 前置：确认无历史非法数据（seat_no <= 0 的行需先清理）
ALTER TABLE seats DROP CONSTRAINT IF EXISTS ck_seats_seat_no_positive;
ALTER TABLE seats ADD CONSTRAINT ck_seats_seat_no_positive CHECK (seat_no IS NULL OR seat_no > 0);
