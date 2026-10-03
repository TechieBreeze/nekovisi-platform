package com.contesthelper.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

/**
 * 颁奖配置请求体。
 *
 * <p>**Round 11 / R11-A-006 修复**：之前无字段约束，gold/silver/bronze 可传
 * 负数或极大值（Integer.MIN_VALUE / Integer.MAX_VALUE）。后台按 medalToMap
 * 序列化进 medal_config JSON 列，下游 ScoreboardService 颁奖时会触发 NPE
 * 或越界（百分比累加 100% 校验失败）。
 */
@Data
public class MedalConfigRequest {
    @NotBlank
    @Pattern(regexp = "percent|count|groups", message = "mode 必须是 percent / count / groups 之一")
    private String mode = "percent";

    @Min(value = 0, message = "gold 不能为负数")
    @Max(value = 10000, message = "gold 不能超过 10000")
    private Integer gold = 10;

    @Min(value = 0, message = "silver 不能为负数")
    @Max(value = 10000, message = "silver 不能超过 10000")
    private Integer silver = 20;

    @Min(value = 0, message = "bronze 不能为负数")
    @Max(value = 10000, message = "bronze 不能超过 10000")
    private Integer bronze = 30;

    private Object groups; // Map<String, Object> 或 null
}