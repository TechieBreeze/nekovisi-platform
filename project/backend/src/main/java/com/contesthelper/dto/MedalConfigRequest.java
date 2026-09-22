package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class MedalConfigRequest {
    private String mode = "percent"; // percent | count
    private Integer gold = 10;
    private Integer silver = 20;
    private Integer bronze = 30;
    private Object groups; // Map<String, Object> 或 null
}
