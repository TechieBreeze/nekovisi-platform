package com.contesthelper.repository;

import com.contesthelper.model.ContestOjEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface ContestOjEntityRepository extends JpaRepository<ContestOjEntity, Long> {
    List<ContestOjEntity> findByContestId(Long contestId);
    List<ContestOjEntity> findByContestIdAndEntityType(Long contestId, String entityType);
    long countByContestId(Long contestId);
    @Transactional
    void deleteByContestId(Long contestId);

    Optional<ContestOjEntity> findByContestIdAndEntityTypeAndEntityId(Long contestId, String entityType, String entityId);
    boolean existsByContestIdAndEntityTypeAndEntityId(Long contestId, String entityType, String entityId);
    @Transactional
    void deleteByContestIdAndEntityTypeAndEntityId(Long contestId, String entityType, String entityId);
}
