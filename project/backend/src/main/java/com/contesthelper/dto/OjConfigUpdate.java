package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.time.LocalDateTime;

@Data
public class OjConfigUpdate {
    @Size(min = 1, max = 100)
    private String name;
    @Size(min = 1, max = 500)
    private String baseUrl;
    @Size(min = 1, max = 100)
    private String username;
    @Size(min = 1, max = 200)
    private String password;
    @Size(max = 20)
    private String ojType;
}
