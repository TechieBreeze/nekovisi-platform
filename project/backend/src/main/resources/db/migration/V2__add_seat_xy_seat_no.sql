-- V2: 座位表重构（Excel 画布）— 加 (x,y) 平面坐标 + seat_no 数字编号
-- 1. 加列 x, y, seat_no（先 ADD，后迁数据，最后加约束）
-- 2. 数据迁移：从 label 解析 x, y（A1→x=1,y=1；AA2→x=27,y=2）
-- 3. 唯一约束：同房间内 (x,y) 唯一，seat_no 唯一（NULL 不参与）— 数据迁移后再加
-- 4. seat_no 初值：y*10000+x（保证同房间内不重复）

-- 1. 加列（暂不加 NOT NULL 约束，先用 DEFAULT 0 兼容历史数据）
ALTER TABLE seats ADD COLUMN x INT NOT NULL DEFAULT 0;
ALTER TABLE seats ADD COLUMN y INT NOT NULL DEFAULT 0;
ALTER TABLE seats ADD COLUMN seat_no INT;

-- 2. 数据迁移：创建临时函数把 label 拆成 (x, y)
CREATE OR REPLACE FUNCTION parse_seat_label(label TEXT, OUT x INT, OUT y INT) AS $$
DECLARE
    prefix TEXT;
    suffix TEXT;
    chars TEXT[];
    i INT;
    val INT;
BEGIN
    prefix := substring(label FROM '^([A-Z]+)');
    suffix := substring(label FROM '([0-9]+)$');
    IF prefix IS NULL OR suffix IS NULL THEN
        x := 0; y := 0; RETURN;
    END IF;
    chars := string_to_array(prefix, NULL);
    val := 0;
    FOR i IN 1..array_length(chars, 1) LOOP
        val := val * 26 + (ascii(chars[i]) - ascii('A') + 1);
    END LOOP;
    x := val;
    y := suffix::INT;
END;
$$ LANGUAGE plpgsql IMMUTABLE;

UPDATE seats s SET
    x = (parse_seat_label(s.label)).x,
    y = (parse_seat_label(s.label)).y
WHERE s.label ~ '^[A-Z]+[0-9]+$';

DROP FUNCTION parse_seat_label(TEXT);

-- 3. 唯一约束（数据迁移后才加）
ALTER TABLE seats ADD CONSTRAINT uq_seats_xy UNIQUE (room_id, x, y);
CREATE UNIQUE INDEX uq_seats_seat_no ON seats (room_id, seat_no) WHERE seat_no IS NOT NULL;

-- 4. seat_no 初值：y*10000+x（seat_no=0 是 NOT NULL 默认值，需特殊处理）
UPDATE seats SET seat_no = y * 10000 + x WHERE seat_no IS NULL OR seat_no = 0;
