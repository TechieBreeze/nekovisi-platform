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
    /**
     * "row-major" | "col-major"
     *
     * <p>这一行曾经被从 @Pattern 改成 @NotNull，等于**放宽了约束**：@NotNull 只挡 null，
     * 任意乱串（"diagonal" / "" / "ROW-MAJOR"）都能过 MVC 层，靠 SeatService:170 兜底
     * 抛 badRequest 才没出 500。这里恢复成 @Pattern 让非法值在 422 就被拒，
     * service 层的校验保留为双保险（内部调用 / 非 MVC 路径仍需要）。
     */
    @NotBlank(message = "direction 不能为空")
    @Pattern(regexp = "^(row-major|col-major)$", message = "direction 必须是 row-major 或 col-major")
    private String direction;
    @NotNull @Min(1) private Integer startNo;
    @NotNull private Boolean asc;
}