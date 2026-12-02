package com.contesthelper.model;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "contest_problems")
public class ContestProblem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "contest_id", nullable = false)
    private Long contestId;

    @Column(name = "label", length = 20, nullable = false)
    private String label;

    @Builder.Default
    @Column(name = "ordinal", nullable = false)
    private Integer ordinal = 1;

    @Column(name = "short_name", length = 100, nullable = false)
    private String shortName;

    @Column(name = "title", length = 255, nullable = false)
    private String title;

    @Column(name = "color", length = 20)
    private String color;

    /** zip_polygon | zip_domjudge | polygon_api */
    @Column(name = "source_type", length = 30, nullable = false)
    private String sourceType;

    @Column(name = "polygon_problem_id", length = 64)
    private String polygonProblemId;

    @Column(name = "polygon_revision")
    private Integer polygonRevision;

    @Column(name = "time_limit_ms")
    private Integer timeLimitMs;

    @Column(name = "memory_limit_mb")
    private Integer memoryLimitMb;

    @Builder.Default
    @Column(name = "sample_count", nullable = false)
    private Integer sampleCount = 0;

    @Builder.Default
    @Column(name = "secret_count", nullable = false)
    private Integer secretCount = 0;

    @Column(name = "checker_type", length = 64)
    private String checkerType;

    @Builder.Default
    @Column(name = "interactive", nullable = false)
    private Boolean interactive = false;

    @Builder.Default
    @Column(name = "has_statement_pdf", nullable = false)
    private Boolean hasStatementPdf = false;

    @Column(name = "raw_package_path", length = 500)
    private String rawPackagePath;

    @Column(name = "converted_package_path", length = 500)
    private String convertedPackagePath;

    @Column(name = "converted_format", length = 30)
    private String convertedFormat;

    @Builder.Default
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "conversion_warnings", columnDefinition = "jsonb", nullable = false)
    private List<String> conversionWarnings = new ArrayList<>();

    @Column(name = "oj_problem_id", length = 100)
    private String ojProblemId;

    /** pending | synced | failed */
    @Builder.Default
    @Column(name = "sync_status", length = 20, nullable = false)
    private String syncStatus = "pending";

    @Column(name = "sync_error", length = 1000)
    private String syncError;

    @Column(name = "synced_at")
    private LocalDateTime syncedAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}
