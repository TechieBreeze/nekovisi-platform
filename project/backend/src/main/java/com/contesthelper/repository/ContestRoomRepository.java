package com.contesthelper.repository;

import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestRoom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface ContestRoomRepository extends JpaRepository<ContestRoom, Long> {
    List<ContestRoom> findByContestId(Long contestId);
    @Transactional
    void deleteByContestId(Long contestId);

    @Query("SELECT c FROM Contest c JOIN ContestRoom cr ON cr.contestId = c.id " +
           "WHERE cr.roomId = :roomId AND c.status <> 'archived'")
    List<Contest> findActiveContestsByRoomId(@Param("roomId") Long roomId);
}
