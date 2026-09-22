package com.contesthelper.dto;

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
    private String password;
    private String displayName;
    private String status;
    private Long ojConfigId;
    private String pushError;
    private LocalDateTime pushedAt;
    private LocalDateTime createdAt;
}
