package com.contesthelper.repository;

import com.contesthelper.model.OjConfig;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface OjConfigRepository extends JpaRepository<OjConfig, Long> {
    List<OjConfig> findAllByOrderByCreatedAtDesc();
    Optional<OjConfig> findFirstByIsActiveTrue();
}
