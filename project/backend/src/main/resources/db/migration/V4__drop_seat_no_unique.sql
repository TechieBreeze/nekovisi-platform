-- V4: 放开 seat_no 唯一约束 —— 重号允许（Excel 填充语义），前端对重号格子做背景色提醒
-- 前置：batchUpsert 已不再做 seat_no_conflict 拒绝
DROP INDEX IF EXISTS uq_seats_seat_no;
