package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class ContestUpdate {
    @Size(min = 1, max = 200)
    private String name;
    @Size(min = 1, max = 50)
    @Pattern(regexp = "^[a-zA-Z0-9_-]+$")
    private String prefix;
    private Long ojConfigId;
    private String ojContestId;
    private String ojWarmupId;
    private Integer passwordLength;
    private String startTime;
    private String duration;
    private String freezeDuration;
    private Integer penaltyTime;
    private String warmupStartTime;
    private String warmupDuration;
    private Boolean isPublic;
}
