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
public class FormResponse {
    private Long id;
    private String name;
    private List<Object> fields = new ArrayList<>();
    private Map<String, Object> sourceGroups = new HashMap<>();
    private List<String> starredGroups = new ArrayList<>();
    private Map<String, Object> sourceCounts = new HashMap<>();
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private long recordCount = 0;
    private List<String> sources = new ArrayList<>();

    /**
     * 是否已冻结（被某场已归档比赛锁定为历史数据）。
     * 前端据此禁用所有编辑入口，避免用户点了才收到 400。
     */
    private boolean frozen = false;
}
