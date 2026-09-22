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
public class TemplateCreate {
    @NotBlank
    @Size(min = 1, max = 100)
    private String name;
    @NotEmpty
    private List<FieldDefSchema> fields;
}
