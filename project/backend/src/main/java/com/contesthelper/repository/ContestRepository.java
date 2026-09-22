package com.contesthelper.repository;

import com.contesthelper.model.Contest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ContestRepository extends JpaRepository<Contest, Long> {
    List<Contest> findByFormId(Long formId);
    Optional<Contest> findByPrefix(String prefix);
    List<Contest> findAllByOrderByIdDesc();
}
