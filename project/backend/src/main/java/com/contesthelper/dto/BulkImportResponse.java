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
public class BulkImportResponse {
    private int successCount = 0;
    private int errorCount = 0;
    private boolean replaced = false;
    private int oldCount = 0;
    private List<Map<String, Object>> errors = new ArrayList<>();
}
