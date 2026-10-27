package com.contesthelper.repository;

import com.contesthelper.model.ContestOjEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Repository
public interface ContestOjEntityRepository extends JpaRepository<ContestOjEntity, Long> {
    @org.springframework.data.jpa.repository.Modifying
    @Transactional
    @org.springframework.data.jpa.repository.Query("UPDATE ContestOjEntity e SET e.entityName=:name WHERE e.contestId=:contestId AND e.entityType=:type AND e.entityId=:id")
    int updateEntityName(@org.springframework.data.repository.query.Param("contestId") Long contestId,
                         @org.springframework.data.repository.query.Param("type") String type,
                         @org.springframework.data.repository.query.Param("id") String id,
                         @org.springframework.data.repository.query.Param("name") String name);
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
