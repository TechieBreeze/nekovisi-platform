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
public class TemplateResponse {
    private Long id;
    private String name;
    private List<Object> fields = new ArrayList<>();
    private boolean isBuiltin;
    private LocalDateTime createdAt;
}
