package com.contesthelper.repository;

import com.contesthelper.model.OjConfig;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OjConfigRepository extends JpaRepository<OjConfig, Long> {
    List<OjConfig> findAllByOrderByCreatedAtDesc();
    Optional<OjConfig> findFirstByIsActiveTrue();

    /**
     * R11-A-014 修复：activateOjConfig 持锁。
     *
     * <p>原实现：{@code findAll()} 在 service 层遍历改 active，并发激活会出现多个 active 配置。
     * 此处加 {@code @Lock(PESSIMISTIC_WRITE)} 在事务内对全表行加 ROW EXCLUSIVE 锁，
     * 第二个并发请求会阻塞直到第一个事务结束。
     *
     * <p>注意：必须由调用方开启事务（@Transactional 已在 controller 加），
     * {@code PESSIMISTIC_WRITE} 才会在 SQL 层发出 {@code SELECT ... FOR UPDATE}。
     * 单条激活场景仍可走 findById，效率更高；本方法专用于「切换 active」批量场景。
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OjConfig o")
    List<OjConfig> findAllForUpdate();
}
