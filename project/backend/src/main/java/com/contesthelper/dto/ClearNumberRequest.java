package com.contesthelper.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/** POST /api/seats/clear-number — 批量清编号 */
@Data
public class ClearNumberRequest {
    @NotEmpty private List<Long> seatIds;
}