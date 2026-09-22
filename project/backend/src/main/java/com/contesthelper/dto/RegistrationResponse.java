package com.contesthelper.dto;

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
public class RegistrationResponse {
    private Long id;
    private Long formId;
    private String source = "";
    private Map<String, Object> data = new HashMap<>();
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
