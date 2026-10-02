package com.contesthelper.dto;

import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;
import java.time.LocalDateTime;

/**
 * 比赛列表项 DTO（替代 ContestsController.listContests 返回的 Map<String, Object>）。
 *
 * Round 7 m2：列表端点瘦化为 7 字段 DTO，与前端 types/contest.ts ContestListItem 完全对齐。
 *
 * 字段命名严格 snake_case 兼容前端。
 */
@Data
public class ContestListItemResponse {
    private Long id;
    private String name;
    private String status;

    @JsonProperty("form_name")
    private String formName;

    @JsonProperty("registration_count")
    private Long registrationCount;

    @JsonProperty("created_at")
    private LocalDateTime createdAt;

    /** 静态工厂：纯字段映射 + 表单名（避免 N+1 必传 formName null） */
    public static ContestListItemResponse fromContest(Contest c, String formName, long registrationCount) {
        ContestListItemResponse r = new ContestListItemResponse();
        r.id = c.getId();
        r.name = c.getName();
        r.status = c.getStatus();
        r.formName = formName == null ? "" : formName;
        r.registrationCount = registrationCount;
        r.createdAt = c.getCreatedAt();
        return r;
    }

    /** 默认构造（formName="" + count=0）—— 测试用 */
    public static ContestListItemResponse fromContestBare(Contest c) {
        return fromContest(c, "", 0L);
    }
}