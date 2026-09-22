package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class GenerateRequest {
    private Long formId;
    @NotBlank
    @Size(min = 1, max = 50)
    @Pattern(regexp = "^[a-zA-Z0-9_-]+$", message = "prefix can only contain a-z, A-Z, 0-9, _ and -")
    private String prefix;
    private Integer passwordLength = 10;
}
