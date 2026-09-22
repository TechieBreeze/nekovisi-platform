package com.contesthelper.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class TemplateResponse {
    private Long id;
    private String name;
    private List<Object> fields = new ArrayList<>();
    @JsonProperty("is_builtin")
    private boolean isBuiltin;
    private LocalDateTime createdAt;
}
