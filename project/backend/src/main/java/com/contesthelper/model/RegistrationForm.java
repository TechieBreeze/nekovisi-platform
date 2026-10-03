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
@Table(name = "registration_forms"
)
public class RegistrationForm {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name", length = 100, nullable = false)
    private String name;

    @Column(name = "fields", nullable = false)
    @JdbcTypeCode(SqlTypes.JSON)
    private List<Object> fields = new ArrayList<>();

    @Column(name = "source_groups", nullable = false)
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> sourceGroups = new HashMap<>();

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    /**
     * 冻结标记：true 表示这张表正被某个已归档比赛作为历史数据使用，
     * 任何写操作都要拒绝，直到该比赛被删除（删除时自动解冻）。
     *
     * <p>为什么需要：归档比赛的报名人数、报表名都是实时读这张表的。
     * 表被删或被改，归档比赛的历史就没了 —— 实测库里 8/13 个归档比赛
     * 已经因为源表被删而显示「0 人报名」。
     */
    @Column(name = "frozen", nullable = false)
    private boolean frozen = false;

    @Column(name = "frozen_at")
    private LocalDateTime frozenAt;

}
