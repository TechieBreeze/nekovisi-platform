package com.contesthelper.repository;

import com.contesthelper.model.AccountBatch;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface AccountBatchRepository extends JpaRepository<AccountBatch, Long> {
    List<AccountBatch> findByFormIdOrderByCreatedAtDesc(Long formId);
}
