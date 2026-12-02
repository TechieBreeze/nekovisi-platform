package com.contesthelper.repository;

import com.contesthelper.model.ContestProblem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ContestProblemRepository extends JpaRepository<ContestProblem, Long> {
    List<ContestProblem> findByContestIdOrderByOrdinalAscIdAsc(Long contestId);
    Optional<ContestProblem> findByContestIdAndId(Long contestId, Long id);
    Optional<ContestProblem> findByContestIdAndPolygonProblemId(Long contestId, String polygonProblemId);
    long countByContestId(Long contestId);
    void deleteByContestId(Long contestId);
}
