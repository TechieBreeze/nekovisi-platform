package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * POST /api/registrations/forms 请求体。
 *
 * <p>fields 的三件套（@NotEmpty / @Valid / 元素级 @NotNull）缺一不可：
 * {@code {"fields":[null]}} 里 null 元素会被级联校验**跳过**，穿透到
 * RegistrationController:205 的 {@code FieldDefSchema::getKey} → NPE → 500。
 */
@Data
public class FormCreate {
    @NotBlank
    @Size(min = 1, max = 100)
    private String name;

    @NotEmpty(message = "fields 不能为空（至少要有一个字段）")
    @Valid
    private List<@NotNull(message = "fields 里不能有 null 元素") FieldDefSchema> fields;
}
