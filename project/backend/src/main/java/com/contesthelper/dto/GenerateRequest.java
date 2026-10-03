package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * POST /api/accounts/generate 请求体。
 *
 * <p>formId 曾经零校验，导致两条 500 路径：
 * <ol>
 *   <li>AccountsController 里 {@code findByFormIdOrderByIdAsc(null)} → Spring Data 抛
 *       InvalidDataAccessApiUsageException（"Value must not be null"）；</li>
 *   <li>更早一步：{@code batches.save()} flush 时命中
 *       {@code account_batches.form_id NOT NULL} 约束 → DataIntegrityViolationException。</li>
 * </ol>
 * 两者都会掉进 GlobalExceptionHandler 的兜底 handler → 500。
 *
 * <p>注意 Jackson 全局 SNAKE_CASE：JSON 侧字段名是 {@code form_id}。
 * 另见 AccountsController.generateAccounts 的存在性校验
 * （formId 非空 ≠ 报名表存在，指向已删除的报名表同样要 400）。
 */
@Data
public class GenerateRequest {
    @NotNull(message = "form_id 不能为空：请指定要为哪张报名表生成账号")
    private Long formId;
    @NotBlank
    @Size(min = 1, max = 50)
    @Pattern(regexp = "^[a-zA-Z0-9_-]+$", message = "prefix can only contain a-z, A-Z, 0-9, _ and -")
    private String prefix;
    private Integer passwordLength = 10;
}
