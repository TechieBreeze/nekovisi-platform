package com.contesthelper.repository;

import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestRoom;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Repository
public interface ContestRoomRepository extends JpaRepository<ContestRoom, Long> {
    List<ContestRoom> findByContestId(Long contestId);

    /**
     * 删除某比赛关联的全部机房记录。
     * 必须 @Modifying(flushAutomatically=true) 让 JPA 先 flush 实体上下文中的 INSERT，
     * 否则同一事务内 save() 新的 ContestRoom 会被认为撞 unique key (uq_contest_id_room_id)。
     * 用 @Query 显式声明 JPQL（派生 deleteBy* 方法不加 @Modifying 注解不会触发 flush 行为）。
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM ContestRoom cr WHERE cr.contestId = :contestId")
    void deleteByContestId(@Param("contestId") Long contestId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM ContestRoom cr WHERE cr.roomId = :roomId")
    void deleteByRoomId(@Param("roomId") Long roomId);

    @Query("SELECT c FROM Contest c JOIN ContestRoom cr ON cr.contestId = c.id " +
           "WHERE cr.roomId = :roomId AND c.status <> 'archived'")
    List<Contest> findActiveContestsByRoomId(@Param("roomId") Long roomId);
}
