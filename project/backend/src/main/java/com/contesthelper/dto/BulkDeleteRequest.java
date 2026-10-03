package com.contesthelper.dto;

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
 * DELETE /api/registrations/forms/{formId}/records 请求体。
 *
 * <p><b>本 DTO 的注解是正确且完整的</b>，但 RegistrationController:333 的参数当时**漏了 @Valid**，
 * 于是 {@code @NotEmpty} 完全不生效：{@code {"ids": null}} / {@code {"ids": []}} 直达
 * {@code deleteByFormIdAndIdIn(formId, null)} → Spring Data 抛
 * InvalidDataAccessApiUsageException → 兜底 handler → 500。
 * 修法在 controller 侧加 {@code @Valid}（见报告），本文件只需保持约束强度不减。
 *
 * <p>元素级 @NotNull 同理：{@code {"ids":[null]}} 里的 null 会被级联校验跳过，
 * 生成的 SQL 是 {@code id IN (null)} → 0 行，静默"删不掉"任何东西却不报错。
 */
@Data
public class BulkDeleteRequest {
    @NotEmpty(message = "ids 不能为空（请显式传 {\"ids\": [1, 2]}）")
    private List<@NotNull(message = "ids 里不能有 null 元素") Long> ids;
}
