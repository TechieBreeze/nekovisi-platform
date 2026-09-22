package com.contesthelper.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
public class FieldDefSchema {
    private String key;
    private String label;
    private String type; // text | textarea | number | select | multiselect | date
    private boolean required = false;
    /** Python 模型字段名为 camelCase maxLength（前端 FieldDef 同），SNAKE_CASE 策略下需显式指定 */
    @JsonProperty("maxLength")
    private Integer maxLength;
    private Double min;
    private Double max;
    private List<String> options;
}
