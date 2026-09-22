package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
public class SeatBatchCreate {
    private String mode; // "rule" | "manual"
    @Size(max = 50)
    private String prefix;
    private Integer start;
    private Integer end;
    private List<String> labels;
}
