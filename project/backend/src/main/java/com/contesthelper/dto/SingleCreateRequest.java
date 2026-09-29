package com.contesthelper.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** POST /api/rooms/{roomId}/seats/single — 单点建座位 */
@Data
public class SingleCreateRequest {
    @NotNull @Min(-9999) @Max(9999) private Integer x;
    @NotNull @Min(-9999) @Max(9999) private Integer y;
}