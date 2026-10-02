package com.contesthelper.dto;

import com.contesthelper.util.SeatAvailabilityCalculator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class RoomResponse {
    private Long id;
    private String name;
    private int seatCount = 0;
    private List<SeatResponse> seats = new ArrayList<>();
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    /** 已编号座位数（seat_no != null） — 用于徽章 */
    private int numberedCount = 0;
    /** 机房内是否存在重复编号 — 用于徽章 */
    private boolean hasDuplicateNumbers = false;
    /** 是否可用于比赛座位分配。false 时需配合 assignableIssue 给出原因 */
    private boolean assignable = true;
    /** assignable=false 时的具体原因：empty / no_numbers / duplicate_numbers */
    private String assignableIssue = null;

    public static RoomResponse fromSeatSelections(Long id, String name, int seatCount,
                                                  List<SeatResponse> seats,
                                                  LocalDateTime createdAt, LocalDateTime updatedAt) {
        RoomResponse r = new RoomResponse();
        r.id = id;
        r.name = name;
        r.seatCount = seatCount;
        r.seats = seats;
        r.createdAt = createdAt;
        r.updatedAt = updatedAt;

        // 委托给工具类（统一三处算法：ContestsController + SeatAssignmentService）
        SeatAvailabilityCalculator.AvailabilityResult av =
            SeatAvailabilityCalculator.computeGeneric(seats, SeatResponse::getSeatNo, seatCount);
        r.numberedCount = av.numberedCount;
        r.hasDuplicateNumbers = av.hasDuplicateNumbers;
        r.assignable = av.assignable;
        r.assignableIssue = av.assignableIssue;
        return r;
    }
}
