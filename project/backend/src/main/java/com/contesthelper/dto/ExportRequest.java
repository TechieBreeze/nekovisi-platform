package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class ExportRequest {
    @NotBlank
    @Pattern(regexp = "contest|warmup")
    private String accountType = "contest";
    private String format; // excel | pdf
    private List<String> fields = new ArrayList<>();
    private List<Long> roomIds; // null = 导出所有有人的机房
}
