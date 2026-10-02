package com.contesthelper.util;

import com.contesthelper.model.Seat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 机房可用性元信息计算（与 RoomResponse.fromSeatSelections + SeatAssignmentService.assignSeatsForContest 共用同一规则）。
 *
 * 抽成工具类以便单元测试 + 避免三处算法漂移。三处调用方：
 * - ContestsController.getSeatAssignments：每个 room group 携带 available 元信息给前端 SeatAssignmentTab
 * - RoomResponse.fromSeatSelections：GET /api/rooms/{id} 返回 assignable + issue 字段
 * - SeatAssignmentService.assignSeatsForContest：分配前扫描所有机房，跳过不可分配机房
 *
 * 返回的 assignable_issue 字段：
 * - empty:               机房没有任何座位
 * - no_numbers:          有座位但都没编号
 * - duplicate_numbers:   存在重号（Excel 填充语义下重号允许，但不允许参与比赛分配）
 */
public final class SeatAvailabilityCalculator {

    private SeatAvailabilityCalculator() {}

    /**
     * 从 Seat 实体列表计算机房可用性。
     */
    public static AvailabilityResult compute(List<Seat> seats) {
        return computeFromExtractors(seats, Seat::getSeatNo, seats == null ? 0 : seats.size());
    }

    /**
     * 从任意带编号字段的对象列表计算机房可用性 — 避免 RoomResponse 把 DTO 字段映射成 Seat 实体。
     *
     * @param items  对象列表（null/空 → empty）
     * @param noFn   提取 seat_no 字段（null 表示未编号）
     * @param sizeOverride 当 items 为 null 时使用此 size（RoomsController 传 seatList.size() 等价于 items.size）
     */
    public static <T> AvailabilityResult computeGeneric(List<T> items, Function<T, Integer> noFn, int sizeOverride) {
        return computeFromExtractors(items, noFn, items == null ? sizeOverride : items.size());
    }

    private static <T> AvailabilityResult computeFromExtractors(List<T> items, Function<T, Integer> noFn, int totalSeats) {
        if (items == null || items.isEmpty()) {
            if (totalSeats == 0) return AvailabilityResult.empty();
            return AvailabilityResult.empty();
        }
        Map<String, Integer> countMap = new HashMap<>(items.size());
        int numbered = 0;
        for (T item : items) {
            Integer no = noFn.apply(item);
            if (no != null) {
                numbered++;
                countMap.merge(no.toString(), 1, Integer::sum);
            }
        }
        boolean dup = false;
        for (int c : countMap.values()) {
            if (c > 1) { dup = true; break; }
        }
        if (numbered == 0) {
            return new AvailabilityResult(false, 0, dup, "no_numbers");
        }
        if (dup) {
            return new AvailabilityResult(false, numbered, dup, "duplicate_numbers");
        }
        return new AvailabilityResult(true, numbered, dup, null);
    }

    /** 可用性结果 POJO（不可变） */
    public static final class AvailabilityResult {
        public final boolean assignable;
        public final int numberedCount;
        public final boolean hasDuplicateNumbers;
        /** null / "empty" / "no_numbers" / "duplicate_numbers" */
        public final String assignableIssue;

        private AvailabilityResult(boolean assignable, int numberedCount, boolean dup, String issue) {
            this.assignable = assignable;
            this.numberedCount = numberedCount;
            this.hasDuplicateNumbers = dup;
            this.assignableIssue = issue;
        }

        public static AvailabilityResult empty() {
            return new AvailabilityResult(false, 0, false, "empty");
        }
    }
}