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
    @com.fasterxml.jackson.annotation.JsonIgnore
    private boolean ojConfigIdPresent;
    @com.fasterxml.jackson.annotation.JsonSetter("oj_config_id")
    public void setOjConfigId(Long value) { this.ojConfigId = value; this.ojConfigIdPresent = true; }
    private String ojContestId;
    private String ojWarmupId;
    @jakarta.validation.constraints.Min(6)
    @jakarta.validation.constraints.Max(20)
    private Integer passwordLength;
    private String startTime;
    private String duration;
    private String freezeDuration;
    @jakarta.validation.constraints.Min(0)
    private Integer penaltyTime;
    private String warmupStartTime;
    private String warmupDuration;
    private Boolean isPublic;
}
