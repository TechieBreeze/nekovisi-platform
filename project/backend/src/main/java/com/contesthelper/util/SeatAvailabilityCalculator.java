package com.contesthelper.util;

import com.contesthelper.model.Seat;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 机房可用性元信息计算（与 RoomResponse.fromSeatSelections 共用同一规则）。
 *
 * 抽成工具类以便单元测试，ContestsController.getSeatAssignments 和
 * RoomResponse.fromSeatSelections 都调用同一规则，避免两端算法漂移。
 *
 * 返回的 assignable_issue 字段：
 * - empty:               机房没有任何座位
 * - no_numbers:          有座位但都没编号
 * - duplicate_numbers:   存在重号（Excel 填充语义下重号允许，但不允许参与比赛分配）
 */
public final class SeatAvailabilityCalculator {

    private SeatAvailabilityCalculator() {}

    /** 计算机房可用性元信息 */
    public static AvailabilityResult compute(List<Seat> seats) {
        if (seats == null || seats.isEmpty()) {
            return AvailabilityResult.empty();
        }
        Map<String, Integer> countMap = new HashMap<>();
        int numbered = 0;
        for (Seat s : seats) {
            if (s.getSeatNo() != null) {
                numbered++;
                countMap.merge(s.getSeatNo().toString(), 1, Integer::sum);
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

    /** 空机房的快捷构造 */
    public static AvailabilityResult empty() {
        return AvailabilityResult.empty();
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