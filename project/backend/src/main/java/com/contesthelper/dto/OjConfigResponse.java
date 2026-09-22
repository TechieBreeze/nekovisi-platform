package com.contesthelper.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class OjConfigResponse {
    private Long id;
    private String name;
    private String baseUrl;
    private String username;
    private String ojType;
    @JsonProperty("is_active")
    private boolean isActive;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
}
