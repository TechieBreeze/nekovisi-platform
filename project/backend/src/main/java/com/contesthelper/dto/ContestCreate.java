package com.contesthelper.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;
import java.util.ArrayList;
import java.util.List;

@Data
public class ContestCreate {
    @NotBlank
    @Size(min = 1, max = 200)
    private String name;
    @NotBlank
    @Size(min = 1, max = 50)
    @Pattern(regexp = "^[a-zA-Z0-9_-]+$")
    private String prefix;
    private Long formId;
    private Long ojConfigId;
    private String ojContestId;
    private String ojWarmupId;
    private Integer passwordLength = 10;
    private List<Long> roomIds = new ArrayList<>();
    private String startTime;
    private String duration;
    private String freezeDuration;
    private Integer penaltyTime = 20;
    private String warmupStartTime;
    private String warmupDuration;
    private Boolean isPublic = true;
}
