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

    @Column(name = "starred_groups", nullable = false)
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> starredGroups = new ArrayList<>();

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
     *
     * <p><b>updatable = false 是安全关键，不能去掉</b>：本实体无 @Version，
     * {@code forms.save(detachedEntity)} 走 merge 会发全列 UPDATE。
     * 交错时序下这会静默撤销冻结：
     * <pre>
     * A 线程 PUT /forms/{id} 读到 frozen=false
     * B 线程 归档比赛 → 定向 UPDATE 写入 frozen=true
     * A 线程 forms.save(陈旧快照) → 全列 UPDATE 把 frozen 写回 false → 返回 200
     * </pre>
     * {@code updatable=false} 让 Hibernate 永远不在 UPDATE 语句里带这两列，
     * frozen 只能被 {@link com.contesthelper.repository.RegistrationFormRepository}
     * 的定向 {@code @Modifying @Query} 改写。这样即使实体快照是陈旧的，
     * 普通 save 也**在 SQL 层面**碰不到 frozen —— 比 @DynamicUpdate 更强：
     * @DynamicUpdate 只在托管实体的脏检查里生效，detached merge 场景下不保证。
     * 解冻（unfreezeIfUnreferenced）同样走定向 UPDATE。
     */
    @Column(name = "frozen", nullable = false, updatable = false)
    private boolean frozen = false;

    @Column(name = "frozen_at", updatable = false)
    private LocalDateTime frozenAt;

}
