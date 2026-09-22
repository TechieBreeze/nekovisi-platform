package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class OjConfigCreate {
    @NotBlank
    @Size(min = 1, max = 100)
    private String name;
    @NotBlank
    @Size(min = 1, max = 500)
    private String baseUrl;
    @NotBlank
    @Size(min = 1, max = 100)
    private String username;
    @NotBlank
    @Size(min = 1, max = 200)
    private String password;
    @Size(max = 20)
    private String ojType = "domjudge";
}
