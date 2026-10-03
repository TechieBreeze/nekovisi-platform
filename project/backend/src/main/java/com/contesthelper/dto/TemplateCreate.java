package com.contesthelper.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * POST/PUT /api/registrations/templates 请求体。
 *
 * <p>与 {@link FormCreate} 同构：@NotEmpty + @Valid + 元素级 @NotNull 三件套。
 * 这里虽然不像 createForm 那样会立刻 {@code FieldDefSchema::getKey} NPE，
 * 但缺 @Valid 意味着字段里的空 key/非法 type 会静默入库，模板再被套用到报名表时才炸。
 */
@Data
public class TemplateCreate {
    @NotBlank
    @Size(min = 1, max = 100)
    private String name;

    @NotEmpty(message = "fields 不能为空（至少要有一个字段）")
    @Valid
    private List<@NotNull(message = "fields 里不能有 null 元素") FieldDefSchema> fields;
}
