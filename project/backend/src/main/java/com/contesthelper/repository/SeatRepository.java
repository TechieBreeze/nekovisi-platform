package com.contesthelper.repository;

import com.contesthelper.model.Seat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SeatRepository extends JpaRepository<Seat, Long> {
    List<Seat> findByRoomIdOrderBySortOrder(Long roomId);

    @Query("SELECT COALESCE(MAX(s.sortOrder), 0) FROM Seat s WHERE s.roomId = :roomId")
    Integer findMaxSortOrder(@Param("roomId") Long roomId);

    @Query("SELECT s.label FROM Seat s WHERE s.roomId = :roomId")
    List<String> findLabelsByRoomId(@Param("roomId") Long roomId);

    @Query("SELECT s.id FROM Seat s WHERE s.roomId = :roomId")
    List<Long> findIdsByRoomId(@Param("roomId") Long roomId);

    @Modifying
    void deleteByRoomId(Long roomId);
}
