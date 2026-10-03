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
 * PUT /api/registrations/forms/{formId} 请求体。
 *
 * <p>fields 的三件套（@Valid + 元素级 @NotNull）缺一不可，理由同 {@link GroupRoomMappingUpdate}：
 * <ul>
 *   <li>缺 @Valid → 嵌套 FieldDefSchema 上的约束完全不校验（Spring 只校验到第一层）；</li>
 *   <li>缺元素级 @NotNull → {@code {"fields":[null]}} 里的 null 会被级联校验**跳过**，
 *       穿透到 RegistrationController:251 的 {@code FieldDefSchema::getKey} → NPE → 500。</li>
 * </ul>
 *
 * <p>fields 允许 null：null = "本次只改 name，不动字段"
 * （RegistrationController:250 有 {@code if (payload.getFields() != null)} 分支）。
 */
@Data
public class FormUpdate {
    @Size(min = 1, max = 100)
    private String name;

    @Valid
    private List<@NotNull(message = "fields 里不能有 null 元素") FieldDefSchema> fields;
}
