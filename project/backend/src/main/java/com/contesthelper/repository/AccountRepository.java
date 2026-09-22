package com.contesthelper.repository;

import com.contesthelper.model.Account;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AccountRepository extends JpaRepository<Account, Long> {
    List<Account> findByBatchIdOrderByIdAsc(Long batchId);
    long countByBatchId(Long batchId);
    List<Account> findByBatchIdAndStatusInOrderByIdAsc(Long batchId, List<String> statuses);

    @Query("SELECT a.registrationId FROM Account a WHERE a.batchId = :batchId " +
           "AND a.status <> 'abandoned' AND a.registrationId IS NOT NULL")
    List<Long> findNonAbandonedRegistrationIdsByBatchId(@Param("batchId") Long batchId);
}
