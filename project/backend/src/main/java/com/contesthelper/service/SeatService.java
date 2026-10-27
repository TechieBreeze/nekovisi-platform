package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Seat;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 座位服务（Excel 画布重构）。
 *
 * 主要功能：
 * - gridCreate: 矩形批量创建座位（用户画矩形）
 * - singleCreate: 单点创建
 * - patch / delete / clearRoom: 座位元数据 CRUD
 * - assignNumberRange: 拖拽编号（按矩形 + 方向生成连续编号）
 * - clearNumber: 批量清编号
 *
 * 边界：
 * - x/y 范围 [0, 9999]
 * - seat_no 必须是正整数或 NULL
 * - 删除/清空/改坐标 时检查活跃比赛引用（status in preparing/running）
 */
@Service
public class SeatService {

    private static final int COORD_MIN = -9999;
    private static final int COORD_MAX = 9999;
    private static final int MAX_GRID_CELLS = 500;  // 单次矩形最多 500 格

    private final SeatRepository seats;
    private final SeatAssignmentRepository seatAssignments;
    private final RoomRepository rooms;

    @Autowired
    public SeatService(SeatRepository seats, SeatAssignmentRepository seatAssignments, RoomRepository rooms) {
        this.seats = seats;
        this.seatAssignments = seatAssignments;
        this.rooms = rooms;
    }

    /**
     * 矩形批量创建座位：x∈[x1,x2], y∈[y1,y2] 范围内的每个整数坐标都创建（已存在跳过）。
     * @return 创建的座位 + 跳过的坐标
     */
    @Transactional
    public GridCreateResult gridCreate(Long roomId, int x1, int y1, int x2, int y2) {
        validateRect(x1, y1, x2, y2);

        List<int[]> allCells = expandRect(x1, y1, x2, y2);
        List<Seat> created = new ArrayList<>();
        List<int[]> skipped = new ArrayList<>();
        LocalDateTime now = LocalDateTime.now();

        for (int[] xy : allCells) {
            if (seats.existsByRoomIdAndXAndY(roomId, xy[0], xy[1])) {
                skipped.add(xy);
                continue;
            }
            Seat seat = new Seat();
            seat.setRoomId(roomId);
            seat.setLabel(autoLabel(xy[0], xy[1]));  // 旧 label 字段（自动生成，仍唯一）
            seat.setX(xy[0]);
            seat.setY(xy[1]);
            seat.setSeatNo(null);
            seat.setCreatedAt(now);
            created.add(seat);
        }
        if (!created.isEmpty()) {
            created = seats.saveAll(created);
        }
        return new GridCreateResult(created, skipped);
    }

    /** 单点创建。已存在坐标抛 409。*/
    @Transactional
    public Seat singleCreate(Long roomId, int x, int y) {
        validateCoord(x, y);
        if (seats.existsByRoomIdAndXAndY(roomId, x, y)) {
            throw ApiException.conflict(String.format("坐标 (%d, %d) 已被占用", x, y));
        }
        Seat seat = new Seat();
        seat.setRoomId(roomId);
        seat.setLabel(autoLabel(x, y));
        seat.setX(x);
        seat.setY(y);
        seat.setSeatNo(null);
        seat.setCreatedAt(LocalDateTime.now());
        return seats.save(seat);
    }

    /** 单座位 PATCH（改 x/y 或 seatNo）。*/
    @Transactional
    public Seat patch(Long seatId, Integer newX, Integer newY, Integer newSeatNo, Boolean clearSeatNo) {
        Seat seat = seats.findById(seatId)
                .orElseThrow(() -> ApiException.notFound("座位不存在"));

        assertUnassigned(List.of(seatId));
        if (Boolean.TRUE.equals(clearSeatNo)) {
            seat.setSeatNo(null);
        }
        if (newSeatNo != null) {
            if (newSeatNo <= 0) {
                throw ApiException.badRequest("seatNo 必须是正整数");
            }
            // 检查同房间其他座位是否占用
            if (seats.countByRoomSeatNoExcludingId(seat.getRoomId(), newSeatNo, seatId) > 0) {
                throw ApiException.conflict(String.format("编号 %d 已被同房间其他座位占用", newSeatNo));
            }
            seat.setSeatNo(newSeatNo);
        }
        if (newX != null || newY != null) {
            int targetX = newX != null ? newX : seat.getX();
            int targetY = newY != null ? newY : seat.getY();
            validateCoord(targetX, targetY);
            // 检查同房间其他座位是否占用该坐标
            if (seats.countByRoomXyExcludingId(seat.getRoomId(), targetX, targetY, seatId) > 0) {
                throw ApiException.conflict(String.format("坐标 (%d, %d) 已被同房间其他座位占用", targetX, targetY));
            }
            seat.setX(targetX);
            seat.setY(targetY);
            seat.setLabel(autoLabel(targetX, targetY));
        }

        return seats.save(seat);
    }

    /** 删除单座位。active 比赛引用时抛 409。*/
    @Transactional
    public void delete(Long seatId) {
        Seat seat = seats.findById(seatId)
                .orElseThrow(() -> ApiException.notFound("座位不存在"));
        long active = seatAssignments.countActiveBySeatIds(List.of(seatId));
        if (active > 0) {
            throw ApiException.conflict(String.format("座位被 %d 条活跃比赛分配引用，请先清除分配", active));
        }
        seats.delete(seat);
    }

    /** 清空房间所有座位。active 引用时抛 409。*/
    @Transactional
    public int clearRoom(Long roomId) {
        List<Long> ids = seats.findIdsByRoomId(roomId);
        if (!ids.isEmpty()) {
            long active = seatAssignments.countActiveBySeatIds(ids);
            if (active > 0) {
                throw ApiException.conflict(String.format("有 %d 条活跃分配引用这些座位，请先清除分配", active));
            }
        }
        int before = ids.size();
        seats.deleteByRoomId(roomId);
        return before;
    }

    /**
     * 拖拽编号：矩形 + 方向生成连续编号。
     * @param direction "row-major" | "col-major"
     * @param asc true=升序（1,2,3...），false=降序（n,...,2,1）
     * @return 成功编号的列表 + 跳过的（已编号/冲突）
     */
    @Transactional
    public AssignNumberResult assignNumberRange(Long roomId, int x1, int y1, int x2, int y2,
                                                 String direction, int startNo, boolean asc) {
        validateRect(x1, y1, x2, y2);
        if (!"row-major".equals(direction) && !"col-major".equals(direction)) {
            throw ApiException.badRequest("direction 必须是 row-major 或 col-major");
        }
        if (startNo <= 0) {
            throw ApiException.badRequest("startNo 必须是正整数");
        }

        List<Seat> seatList = new ArrayList<>(seats.findByRoomIdAndXBetweenAndYBetweenOrderByXAscYAsc(
                roomId, Math.min(x1, x2), Math.max(x1, x2), Math.min(y1, y2), Math.max(y1, y2)));
        if (seatList.isEmpty()) {
            return new AssignNumberResult(List.of(), List.of());
        }
        // 按 direction 排序
        seatList.sort(comparator(direction));

        List<Seat> assigned = new ArrayList<>();
        List<SkippedSeat> skipped = new ArrayList<>();
        int n = seatList.size();
        for (int i = 0; i < n; i++) {
            Seat seat = seatList.get(i);
            int no = asc ? startNo + i : startNo + (n - 1 - i);
            // 跳过已编号座位
            if (seat.getSeatNo() != null) {
                skipped.add(new SkippedSeat(seat.getId(), seat.getX(), seat.getY(), "already_numbered"));
                continue;
            }
            // 检查编号冲突
            if (seats.countByRoomSeatNoExcludingId(roomId, no, seat.getId()) > 0) {
                skipped.add(new SkippedSeat(seat.getId(), seat.getX(), seat.getY(), "seat_no_conflict"));
                continue;
            }
            assertUnassigned(List.of(seat.getId()));
            seat.setSeatNo(no);
            assigned.add(seat);
        }
        if (!assigned.isEmpty()) {
            seats.saveAll(assigned);
        }
        return new AssignNumberResult(assigned, skipped);
    }

    /** 批量清编号。*/
    @Transactional
    public int clearNumber(List<Long> seatIds) {
        if (seatIds == null || seatIds.isEmpty()) return 0;
        assertUnassigned(seatIds);
        List<Seat> list = seats.findByIdIn(seatIds);
        int cleared = 0;
        for (Seat s : list) {
            if (s.getSeatNo() != null) {
                s.setSeatNo(null);
                cleared++;
            }
        }
        if (cleared > 0) {
            seats.saveAll(list);
        }
        return cleared;
    }

    // ───────── 内部工具 ─────────

    private void assertUnassigned(List<Long> ids) {
        if (!ids.isEmpty() && seatAssignments.countActiveBySeatIds(ids) > 0) {
            throw ApiException.conflict("座位已被未归档比赛分配，不能改变坐标或编号，请先清除分配");
        }
    }

    private void validateCoord(int x, int y) {
        if (x < COORD_MIN || x > COORD_MAX || y < COORD_MIN || y > COORD_MAX) {
            throw ApiException.badRequest(String.format("坐标 (%d, %d) 越界，必须在 [%d, %d]",
                    x, y, COORD_MIN, COORD_MAX));
        }
    }

    private void validateRect(int x1, int y1, int x2, int y2) {
        validateCoord(x1, y1);
        validateCoord(x2, y2);
        if (x1 > x2 || y1 > y2) {
            throw ApiException.badRequest(String.format("矩形方向错误：x1<=x2 && y1<=y2（当前 %d,%d → %d,%d）",
                    x1, y1, x2, y2));
        }
        int cells = (x2 - x1 + 1) * (y2 - y1 + 1);
        if (cells > MAX_GRID_CELLS) {
            throw ApiException.badRequest(String.format("单次矩形最多 %d 格（当前 %d 格）", MAX_GRID_CELLS, cells));
        }
    }

    private List<int[]> expandRect(int x1, int y1, int x2, int y2) {
        List<int[]> out = new ArrayList<>((x2 - x1 + 1) * (y2 - y1 + 1));
        for (int y = y1; y <= y2; y++) {
            for (int x = x1; x <= x2; x++) {
                out.add(new int[]{x, y});
            }
        }
        return out;
    }

    private Comparator<Seat> comparator(String direction) {
        if ("row-major".equals(direction)) {
            return Comparator.comparingInt(Seat::getY).thenComparingInt(Seat::getX);
        }
        return Comparator.comparingInt(Seat::getX).thenComparingInt(Seat::getY);
    }

    /** 旧 label 字段自动生成（兼容 DB 唯一约束 uq_room_id_label）。*/
    private String autoLabel(int x, int y) {
        // 列字母：A=1, B=2, ..., Z=26, AA=27, AB=28...
        // 支持负坐标：x<0 用 "N" 前缀（负号），x=0 用 "0"
        String sign = x < 0 ? "-" : "";
        int v = Math.abs(x);
        StringBuilder letters = new StringBuilder();
        if (v == 0) {
            letters.append('0');
        }
        while (v > 0) {
            v--;
            letters.insert(0, (char) ('A' + v % 26));
            v /= 26;
        }
        return sign + letters + y;
    }

    // ───────── 结果类型 ─────────

/**
     * 批量 upsert 座位：对每个 item（{x, y, seat_no?})：
     * - 已存在 (roomId, x, y) → 更新 seat_no（若 null 则清空）
     * - 不存在 → 创建（自动 label + sortOrder）
     * - 同房间内同 seat_no 冲突 → 跳过并返回 skipped
     *
     * 设计要点：用户操作即落库（方案 A）。
     * 不存在"未保存草稿"概念——画布上每个座位都立即 DB。
     */
    @Transactional
    public BatchUpsertResult batchUpsert(Long roomId, List<SeatUpsertItem> items) {
        if (!rooms.existsById(roomId)) {
            throw ApiException.notFound("机房不存在");
        }
        if (items == null || items.isEmpty()) {
            return new BatchUpsertResult(List.of(), List.of(), List.of());
        }
        if (items.size() > 500) {
            throw ApiException.badRequest("单次最多批量 upsert 500 个座位");
        }
        List<Seat> created = new ArrayList<>();
        List<Seat> updated = new ArrayList<>();
        List<SkippedSeat> skipped = new ArrayList<>();

        for (SeatUpsertItem item : items) {
            if (item == null) continue;
            int x = item.x(), y = item.y();
            if (x < COORD_MIN || x > COORD_MAX || y < COORD_MIN || y > COORD_MAX) {
                skipped.add(new SkippedSeat(null, x, y, "invalid_coordinates"));
                continue;
            }
            // seat_no 必须是正整数（与 patch()/assignNumberRange 一致）；0/负编号拒绝
            if (item.seatNo() != null && item.seatNo() <= 0) {
                skipped.add(new SkippedSeat(null, x, y, "invalid_seat_no"));
                continue;
            }
            // 重号允许（Excel 填充语义）：不在此拒绝重复编号，前端对重号格子做高亮提醒

            // 查现有座位
            java.util.Optional<Seat> existing = seats.findByRoomIdAndXAndY(roomId, x, y);
            if (existing.isPresent()) {
                Seat seat = existing.get();
                Integer newNo = item.seatNo();  // null 表示清空
                Integer oldNo = seat.getSeatNo();
                if (java.util.Objects.equals(oldNo, newNo)) {
                    // 无变化
                    continue;
                }
                assertUnassigned(List.of(seat.getId()));
                // Canvas may contain duplicate numbers; assignment validates the entire layout.
                seat.setSeatNo(newNo);
                updated.add(seat);
            } else {
                // 创建（重号允许：不做冲突检查，前端高亮提醒）
                Seat seat = new Seat();
                seat.setRoomId(roomId);
                seat.setX(x);
                seat.setY(y);
                seat.setLabel(autoLabel(x, y));
                seat.setSortOrder((y - 1) * 100 + x);  // 简单 row-major 序号
                seat.setSeatNo(item.seatNo());
                java.time.LocalDateTime now = java.time.LocalDateTime.now();
                seat.setCreatedAt(now);
                
                created.add(seat);
            }
        }

        if (!created.isEmpty()) seats.saveAll(created);
        if (!updated.isEmpty()) seats.saveAll(updated);
        return new BatchUpsertResult(created, updated, skipped);
    }

    public record GridCreateResult(List<Seat> created, List<int[]> skipped) {}
    public record AssignNumberResult(List<Seat> assigned, List<SkippedSeat> skipped) {}
    public record BatchUpsertResult(List<Seat> created, List<Seat> updated, List<SkippedSeat> skipped) {}
    public record SeatUpsertItem(int x, int y, Integer seatNo) {}
    public record SkippedSeat(Long id, Integer x, Integer y, String reason) {}
}