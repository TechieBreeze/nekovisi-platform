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
public class BulkImportRequest {
    @NotBlank
    @jakarta.validation.constraints.Pattern(regexp = "append|replace")
    private String mode = "replace";
    @NotBlank
    private String source;
    @NotEmpty
    private List<Map<String, Object>> records;
}
