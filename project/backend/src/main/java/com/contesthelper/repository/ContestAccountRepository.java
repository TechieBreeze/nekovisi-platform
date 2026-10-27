package com.contesthelper.repository;

import com.contesthelper.model.ContestAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

@Repository
public interface ContestAccountRepository extends JpaRepository<ContestAccount, Long> {
    @Modifying
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.pushStatus='pending', ca.pushError=NULL WHERE ca.contestId=:contestId AND ca.accountType=:accountType")
    int markPendingForSync(@Param("contestId") Long contestId, @Param("accountType") String accountType);
    @Modifying(flushAutomatically = true)
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.seatAssignmentId = NULL WHERE ca.contestId = :contestId")
    int clearSeatAssignmentIds(@Param("contestId") Long contestId);
    List<ContestAccount> findByContestId(Long contestId);
    List<ContestAccount> findByContestIdOrderByIdAsc(Long contestId);
    List<ContestAccount> findByContestIdAndSeatAssignmentIdIsNullAndRegistrationIdIsNotNull(Long contestId);
    @Transactional
    void deleteByContestId(Long contestId);

    /** 获取某比赛指定类型账号的 registration_id 集合（排除空值，用于增量生成） */
    @Query("SELECT ca.registrationId FROM ContestAccount ca " +
           "WHERE ca.contestId = :contestId AND ca.accountType = :accountType AND ca.registrationId IS NOT NULL")
    List<Long> findRegistrationIdsByContestIdAndAccountType(@Param("contestId") Long contestId,
                                                            @Param("accountType") String accountType);

    /** 统计待推送状态的账号数（pending / failed / pushing） */
    long countByContestIdAndPushStatusIn(Long contestId, Collection<String> pushStatuses);

    long countByContestIdAndPushStatusInAndAccountType(Long contestId, Collection<String> pushStatuses, String accountType);

    /** 清除未推送账号的 seat_assignment_id（全量重分配后使用） */
    @Modifying
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.seatAssignmentId = NULL " +
           "WHERE ca.contestId = :contestId AND ca.pushStatus = 'pending'")
    int clearSeatAssignmentIdForPending(@Param("contestId") Long contestId);

    List<ContestAccount> findByContestIdAndRegistrationIdIn(Long contestId, List<Long> registrationIds);
    List<ContestAccount> findByContestIdAndUsername(Long contestId, String username);

    @Modifying
    @Transactional
    @Query("DELETE FROM ContestAccount ca WHERE ca.contestId IN :contestIds AND ca.registrationId IN :registrationIds")
    int deleteByContestIdInAndRegistrationIdIn(@Param("contestIds") List<Long> contestIds,
                                               @Param("registrationIds") List<Long> registrationIds);

    // ============ DOMjudge 推送/校验用 ============

    List<ContestAccount> findByContestIdAndAccountType(Long contestId, String accountType);

    List<ContestAccount> findByContestIdAndAccountTypeAndPushStatusInOrderByIdAsc(Long contestId, String accountType,
                                                                                  Collection<String> pushStatuses);

    List<ContestAccount> findByContestIdAndPushStatus(Long contestId, String pushStatus);

    List<ContestAccount> findByContestIdAndPushStatusAndAccountType(Long contestId, String pushStatus, String accountType);

    /** 同 username 可能对应多个 account_type，返回列表由调用方取第一个（对应 Python 的 .first()） */
    List<ContestAccount> findByContestIdAndUsernameAndPushStatus(Long contestId, String username, String pushStatus);

    @Query("SELECT ca.username FROM ContestAccount ca WHERE ca.contestId = :contestId AND ca.accountType = :accountType")
    List<String> findUsernamesByContestIdAndAccountType(@Param("contestId") Long contestId,
                                                        @Param("accountType") String accountType);

    @Query("SELECT ca.username FROM ContestAccount ca WHERE ca.contestId = :contestId AND ca.accountType <> :accountType")
    List<String> findUsernamesByContestIdAndAccountTypeNot(@Param("contestId") Long contestId,
                                                           @Param("accountType") String accountType);

    @Query("SELECT ca.username FROM ContestAccount ca WHERE ca.contestId = :contestId")
    List<String> findUsernamesByContestId(@Param("contestId") Long contestId);

    /** 恢复上次中断的 pushing 状态账号为 pending（只恢复对应类型） */
    @Modifying
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.pushStatus = 'pending' " +
           "WHERE ca.contestId = :contestId AND ca.accountType = :accountType AND ca.pushStatus = 'pushing'")
    int resetPushingToPending(@Param("contestId") Long contestId, @Param("accountType") String accountType);

    /** 重置某类型全部账号的推送状态为 pending（force 模式用） */
    @Modifying
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.pushStatus = 'pending', ca.pushedAt = NULL, ca.pushError = NULL " +
           "WHERE ca.contestId = :contestId AND ca.accountType = :accountType")
    int resetPushStateByContestIdAndAccountType(@Param("contestId") Long contestId, @Param("accountType") String accountType);

    /** 按用户名重置推送状态（删除重建后，对应 Python 不区分 account_type 的更新） */
    @Modifying
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.pushStatus = 'pending', ca.pushedAt = NULL, ca.pushError = NULL " +
           "WHERE ca.contestId = :contestId AND ca.username = :username")
    int resetPushStateByContestIdAndUsername(@Param("contestId") Long contestId, @Param("username") String username);

    /** 重置比赛全部账号推送状态（归档清理用） */
    @Modifying
    @Transactional
    @Query("UPDATE ContestAccount ca SET ca.pushStatus = 'pending', ca.pushedAt = NULL, ca.pushError = NULL " +
           "WHERE ca.contestId = :contestId")
    int resetPushStateByContestId(@Param("contestId") Long contestId);
}
