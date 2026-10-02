package com.contesthelper.dto;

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

        // 计算可用性：前端徽章 + 后端预检共用
        java.util.Map<String, Integer> countMap = new java.util.HashMap<>();
        int numbered = 0;
        for (SeatResponse s : seats) {
            if (s.getSeatNo() != null) {
                numbered++;
                String key = s.getSeatNo().toString();
                countMap.merge(key, 1, Integer::sum);
            }
        }
        r.numberedCount = numbered;
        boolean dup = false;
        for (int c : countMap.values()) {
            if (c > 1) { dup = true; break; }
        }
        r.hasDuplicateNumbers = dup;
        if (seatCount == 0) {
            r.assignable = false;
            r.assignableIssue = "empty";
        } else if (numbered == 0) {
            r.assignable = false;
            r.assignableIssue = "no_numbers";
        } else if (dup) {
            r.assignable = false;
            r.assignableIssue = "duplicate_numbers";
        }
        return r;
    }
}
