package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class AccountBatchResponse {
    private Long id;
    private Long formId;
    private String prefix;
    private Integer passwordLength;
    private LocalDateTime createdAt;
    private int accountCount = 0;
    private int pushedCount = 0;
    private int failedCount = 0;
}
