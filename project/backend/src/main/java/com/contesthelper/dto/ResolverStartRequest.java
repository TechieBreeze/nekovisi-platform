package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class ResolverStartRequest {
    private Double speed = 1.0;
    private Integer display;
    private Boolean test = false;
    private Boolean singleStep = false;
    private Boolean light = false;
    private Boolean info = false;
    private Boolean skipFeed = false;
    private String source; // live | draft | last_good | mock
}
