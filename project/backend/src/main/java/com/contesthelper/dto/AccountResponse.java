package com.contesthelper.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AccountResponse {
    private Long id;
    private Long batchId;
    private Long registrationId;
    private String username;
    /**
     * **Round 11 / R11-C-001 修复**：password 不再随列表响应返回。
     * 业务上用户拿账号密码的路径是 {@code GET /api/accounts/batch/{batchId}/export}
     * （下载 CSV），不再通过 GET 列表返回。前端日志 / CDN 缓存 / 浏览器历史
     * 等任意拦截 GET 响应的中间环节再也拿不到明文密码。
     * <p>
     * 注：原字段保留是因为部分控制器内部拷贝（{@code toAccountResponse}）仍写入；
     * 反序列化时仍然接受（{@code @RequestBody} 兼容历史请求体）；
     * 但 GET 响应序列化时 Jackson 会跳过（{@link JsonIgnore}）。
     */
    @JsonIgnore
    private String password;
    private String displayName;
    private String status;
    private Long ojConfigId;
    private String pushError;
    private LocalDateTime pushedAt;
    private LocalDateTime createdAt;
}
