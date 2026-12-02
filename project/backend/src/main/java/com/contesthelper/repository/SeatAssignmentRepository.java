package com.contesthelper.repository;

import com.contesthelper.model.SeatAssignment;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface SeatAssignmentRepository extends JpaRepository<SeatAssignment, Long> {
    List<SeatAssignment> findByContestId(Long contestId);
    Optional<SeatAssignment> findByContestIdAndId(Long contestId, Long id);
    Optional<SeatAssignment> findByContestIdAndRegistrationId(Long contestId, Long registrationId);
    Optional<SeatAssignment> findByContestIdAndSeatId(Long contestId, Long seatId);
    List<SeatAssignment> findByContestIdAndRegistrationIdIsNotNull(Long contestId);
    List<SeatAssignment> findByContestIdAndRegistrationIdIn(Long contestId, Collection<Long> registrationIds);
    @Transactional
    void deleteByContestId(Long contestId);

    /** 获取某比赛已分配座位的 registration_id 集合（排除空值） */
    @Query("SELECT sa.registrationId FROM SeatAssignment sa WHERE sa.contestId = :contestId AND sa.registrationId IS NOT NULL")
    List<Long> findRegistrationIdsByContestId(@Param("contestId") Long contestId);

    /** 获取某比赛已占用的 seat_id 集合（排除空值） */
    @Query("SELECT sa.seatId FROM SeatAssignment sa WHERE sa.contestId = :contestId AND sa.seatId IS NOT NULL")
    List<Long> findSeatIdsByContestId(@Param("contestId") Long contestId);

    @Query("SELECT COUNT(sa) FROM SeatAssignment sa JOIN Contest c ON c.id = sa.contestId " +
           "WHERE sa.seatId IN :seatIds AND c.status IN ('preparing','running','finished','archiving')")
    long countActiveBySeatIds(@Param("seatIds") Collection<Long> seatIds);

    @Query("SELECT COUNT(sa) FROM SeatAssignment sa WHERE sa.contestId = :contestId AND sa.seatId IN :seatIds")
    long countByContestIdAndSeatIdIn(@Param("contestId") Long contestId, @Param("seatIds") Collection<Long> seatIds);

    @Modifying
    @Transactional
    @Query("DELETE FROM SeatAssignment sa WHERE sa.contestId IN :contestIds AND sa.registrationId IN :registrationIds")
    int deleteByContestIdInAndRegistrationIdIn(@Param("contestIds") List<Long> contestIds,
                                               @Param("registrationIds") List<Long> registrationIds);
}
