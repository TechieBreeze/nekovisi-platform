package com.contesthelper.dto;

import jakarta.validation.constraints.*;
import lombok.Data;

/** POST /api/seats/assign-number-range — 拖拽编号 */
@Data
public class AssignNumberRangeRequest {
    @NotNull @Min(0) private Long roomId;
    @NotNull @Min(-9999) @Max(9999) private Integer x1;
    @NotNull @Min(-9999) @Max(9999) private Integer y1;
    @NotNull @Min(-9999) @Max(9999) private Integer x2;
    @NotNull @Min(-9999) @Max(9999) private Integer y2;
    /** "row-major" | "col-major" */
    @NotNull private String direction;
    @NotNull @Min(1) private Integer startNo;
    @NotNull private Boolean asc;
}