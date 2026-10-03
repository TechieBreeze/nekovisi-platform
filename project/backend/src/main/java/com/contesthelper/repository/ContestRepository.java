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
    List<Contest> findByFormId(Long formId);
    Optional<Contest> findByPrefix(String prefix);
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
