package com.contesthelper.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.LocalDateTime;
import java.util.*;


@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "contests", uniqueConstraints = {
        @UniqueConstraint(name = "uq_contest_oj_prefix", columnNames = {"oj_config_id", "prefix"})
})
public class Contest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", length = 200, nullable = false)
    private String name;

    @Column(name = "prefix", length = 50, nullable = false)
    private String prefix;

    @Column(name = "status", length = 20, nullable = false)
    private String status = "preparing";

    @Column(name = "form_id", nullable = false)
    private Long formId;

    @Column(name = "oj_config_id")
    private Long ojConfigId;

    @Column(name = "oj_contest_id", length = 100)
    private String ojContestId;

    @Column(name = "oj_warmup_id", length = 100)
    private String ojWarmupId;

    @Column(name = "password_length", nullable = false)
    private Integer passwordLength = 10;

    @Column(name = "start_time", length = 50)
    private String startTime;

    @Column(name = "duration", length = 20)
    private String duration;

    @Column(name = "freeze_duration", length = 20)
    private String freezeDuration;

    @Column(name = "penalty_time", nullable = false)
    private Integer penaltyTime = 20;

    @Column(name = "warmup_start_time", length = 50)
    private String warmupStartTime;

    @Column(name = "warmup_duration", length = 20)
    private String warmupDuration;

    @Column(name = "is_public", nullable = false)
    private Boolean isPublic = true;

    @Column(name = "export_fields", nullable = false)
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Object> exportFields = new ArrayList<>();

    @Column(name = "medal_config")
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> medalConfig;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

}
