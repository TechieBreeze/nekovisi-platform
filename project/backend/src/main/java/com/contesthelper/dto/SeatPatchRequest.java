package com.contesthelper.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

/** PATCH /api/seats/{id} — 单座位更新（所有字段可选，不传不改） */
@Data
public class SeatPatchRequest {
    @Min(-9999) @Max(9999) private Integer x;
    @Min(-9999) @Max(9999) private Integer y;
    /** 设置新编号（正整数）；与 clearSeatNo 互斥。*/
    @Min(-9999) @Max(99999) private Integer seatNo;  // 修复 Bug-7: 编号上限 99999
    /** 显式清空编号（true 优先）。*/
    private Boolean clearSeatNo;
}