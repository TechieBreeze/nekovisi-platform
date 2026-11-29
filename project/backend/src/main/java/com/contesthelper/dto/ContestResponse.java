package com.contesthelper.dto;

import com.contesthelper.model.Contest;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 比赛响应 DTO（替代 ContestsController.buildContestResponse 返回的 Map<String, Object>）。
 *
 * 字段命名严格 snake_case（前端 types/contest.ts ContestResponse 已经手工对齐过这些字段名）。
 *
 * 用 @JsonProperty + camelCase Java 字段映射：Java 字段 id/name/prefix → JSON 字段 id/name/whatever，
 * 对于 "form_id"/"oj_contest_id" 等多词字段用 @JsonProperty("form_id") 显式映射。
 *
 * 优点：
 * - 编译时类型安全（前端 Jackson 反序列化直接拿到 ContestResponse）
 * - 测试时可以直接 Mock
 * - swagger 自动生成 schema
 */
@Data
public class ContestResponse {
    private Long id;
    private String name;
    private String prefix;
    private String status;

    @JsonProperty("form_id")
    private Long formId;
    @JsonProperty("oj_config_id")
    private Long ojConfigId;
    @JsonProperty("oj_contest_id")
    private String ojContestId;
    @JsonProperty("oj_warmup_id")
    private String ojWarmupId;
    @JsonProperty("password_length")
    private Integer passwordLength;
    @JsonProperty("start_time")
    private String startTime;
    @JsonProperty("duration")
    private String duration;
    @JsonProperty("freeze_duration")
    private String freezeDuration;
    @JsonProperty("penalty_time")
    private Integer penaltyTime;
    @JsonProperty("warmup_start_time")
    private String warmupStartTime;
    @JsonProperty("warmup_duration")
    private String warmupDuration;
    @JsonProperty("is_public")
    private Boolean isPublic;
    @JsonProperty("export_fields")
    private List<String> exportFields;
    @JsonProperty("medal_config")
    private Map<String, Object> medalConfig;
    @JsonProperty("room_ids")
    private List<Long> roomIds;
    @JsonProperty("group_mappings")
    private List<Map<String, Object>> groupMappings;
    @JsonProperty("registration_count")
    private Long registrationCount;
    @JsonProperty("assigned_count")
    private Long assignedCount;
    @JsonProperty("account_count")
    private Long accountCount;
    @JsonProperty("contest_account_count")
    private Long contestAccountCount;
    @JsonProperty("created_at")
    private LocalDateTime createdAt;
    @JsonProperty("updated_at")
    private LocalDateTime updatedAt;
    @JsonProperty("form_name")
    private String formName;

    /** 静态工厂：纯字段映射（聚合字段调用方填 0/null，由后续 query 填充） */
    public static ContestResponse fromContest(Contest contest) {
        ContestResponse r = new ContestResponse();
        r.id = contest.getId();
        r.name = contest.getName();
        r.prefix = contest.getPrefix();
        r.status = contest.getStatus();
        r.formId = contest.getFormId();
        r.ojConfigId = contest.getOjConfigId();
        r.ojContestId = contest.getOjContestId();
        r.ojWarmupId = contest.getOjWarmupId();
        r.passwordLength = contest.getPasswordLength();
        r.startTime = contest.getStartTime();
        r.duration = contest.getDuration();
        r.freezeDuration = contest.getFreezeDuration();
        r.penaltyTime = contest.getPenaltyTime();
        r.warmupStartTime = contest.getWarmupStartTime();
        r.warmupDuration = contest.getWarmupDuration();
        r.isPublic = contest.getIsPublic();
        r.exportFields = new ArrayList<>();
        if (contest.getExportFields() != null) {
            for (Object o : contest.getExportFields()) {
                r.exportFields.add(exportFieldToString(o));
            }
        }
        r.medalConfig = contest.getMedalConfig();
        r.createdAt = contest.getCreatedAt();
        r.updatedAt = contest.getUpdatedAt();
        // 聚合字段默认空，由调用方（service）填充
        r.roomIds = new ArrayList<>();
        r.groupMappings = new ArrayList<>();
        r.registrationCount = 0L;
        r.assignedCount = 0L;
        r.accountCount = 0L;
        r.contestAccountCount = 0L;
        return r;
    }

    /**
     * exportFields 元素转字符串。
     *
     * <p>实体侧是 {@code List<Object>}（JSON 列），DTO 侧是 {@code List<String>}，前端
     * 按 {@code string[]} 消费。原实现直接 {@code o.toString()}，对嵌套结构会拍平成
     * {@code "{type=school}"} 这种 Java Map 语法 —— 不是合法 JSON、也不是前端能用的
     * 字段名，下游导出只会拿到一个诡异字符串，而且**没有任何报错**。
     *
     * <p>所以这里对非标量（Map / Collection / 数组）显式抛异常：脏数据要炸在写入侧，
     * 不能靠 toString 蒙混过关一路传到导出文件。标量（数字/布尔/字符串）行为不变。
     */
    private static String exportFieldToString(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Map || o instanceof Iterable || o.getClass().isArray()) {
            throw new IllegalArgumentException(
                    "exportFields 只接受字符串/数字/布尔等标量，收到嵌套结构："
                            + o.getClass().getSimpleName() + " → " + o);
        }
        return o.toString();
    }
}