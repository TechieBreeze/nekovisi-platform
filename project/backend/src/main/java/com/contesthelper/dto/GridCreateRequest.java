package com.contesthelper.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.util.List;

/** POST /api/rooms/{roomId}/seats/grid — 矩形批量建座位 */
@Data
public class GridCreateRequest {
    @NotNull @Min(-9999) @Max(9999) private Integer x1;
    @NotNull @Min(-9999) @Max(9999) private Integer y1;
    @NotNull @Min(-9999) @Max(9999) private Integer x2;
    @NotNull @Min(-9999) @Max(9999) private Integer y2;
}