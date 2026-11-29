package com.contesthelper.repository;

import com.contesthelper.model.Contest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface ContestRepository extends JpaRepository<Contest, Long> {
    List<Contest> findByStatus(String status);

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Contest c where c.id = :id")
    Optional<Contest> findLockedById(@Param("id") Long id);
    List<Contest> findByFormId(Long formId);

    /**
     * 引用该报名表、且**仍在占用**它的比赛。
     *
     * <p>占用状态集合 = {preparing, running, finished, archiving}；只有 archived
     * 释放表。**传进来的就是"算占用"的状态列表本身**，不是它的补集 ——
     * 用 {@code StatusIn} 而不是 {@code StatusNotIn} 是刻意的：补集形式
     * （"排除 finished/archived"）在语义翻转时极易把两个词搞混，
     * 而正列表把"哪些状态算占用"直接写在调用处，读错一眼能看出来。
     *
     * <p>⚠️ 语义变更（2026-10-03）：原先的排除列表是 {@code List.of("finished","archived")}
     * —— 即 finished 不算占用。后果：A(finished) 和 B(preparing) 能共用一张表，
     * A 归档时冻结这张表会把 B 冻死（B 的报名/改表全被 400）。
     *
     * <p>测试里必须用 {@code eq(List.of("preparing","running","finished","archiving"))}
     * 精确断言，别用 any()—— any() 会让"占用集合退化成全集或空集"的
     * 生产 bug（=一表一比赛规则完全失效）在测试里全绿。
     */
    List<Contest> findByFormIdAndStatusIn(Long formId, List<String> statuses);

    /**
     * 除 {@code excludeContestId} 之外、仍占用该报名表的其他比赛。
     *
     * <p>用于 freeze 前的守卫：归档 A 冻结它唯一的表时，如果还有别的**未归档**
     * 比赛在用这张表，冻结会冻死对方 → 必须拒绝归档并指出是哪一场。
     *
     * <p>{@code excludeContestId} 可为 null（新建场景）。
     */
    @Query("select c from Contest c where c.formId = :formId and c.status <> 'archived' "
            + "and (:excludeContestId is null or c.id <> :excludeContestId) order by c.id")
    List<Contest> findOtherOccupyingContests(@Param("formId") Long formId,
                                             @Param("excludeContestId") Long excludeContestId);

    Optional<Contest> findByPrefix(String prefix);
    List<Contest> findByOjConfigId(Long ojConfigId);
    List<Contest> findAllByOrderByIdDesc();

    /**
     * 只更新同步 OJ 后回写的两列。
     *
     * <p>不能用 contests.save(entity)：Contest 无 @DynamicUpdate，merge 会发出
     * 全列 UPDATE。同步期间（远程 HTTP，最多 30s）调用方持有的实体是旧快照，
     * 整行回写会把并发修改（改名/改时间/改状态）无声覆盖 —— 丢更新。
     * 定向 UPDATE 只碰这两列，无论快照多旧都不影响其他字段。
     */
    @Modifying
    @Transactional
    @Query("update Contest c set c.ojContestId = :ojContestId, c.ojWarmupId = :ojWarmupId, "
            + "c.updatedAt = :updatedAt where c.id = :id")
    int updateOjIds(@Param("id") Long id,
                    @Param("ojContestId") String ojContestId,
                    @Param("ojWarmupId") String ojWarmupId,
                    @Param("updatedAt") LocalDateTime updatedAt);
}
