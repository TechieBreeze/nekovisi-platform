package com.contesthelper.repository;

import com.contesthelper.model.GroupRoomMapping;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.List;

@Repository
public interface GroupRoomMappingRepository extends JpaRepository<GroupRoomMapping, Long> {
    List<GroupRoomMapping> findByContestId(Long contestId);

    /**
     * 必须 @Modifying(flushAutomatically=true) 让 JPA 先 flush 实体上下文中的 INSERT，
     * 否则同一事务内 save() 新的 GroupRoomMapping 会被认为撞 unique key。
     * 用 @Query 显式声明 JPQL（派生 deleteBy* 方法不加 @Modifying 注解不会触发 flush 行为）。
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM GroupRoomMapping g WHERE g.contestId = :contestId")
    void deleteByContestId(@Param("contestId") Long contestId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("DELETE FROM GroupRoomMapping g WHERE g.roomId = :roomId")
    void deleteByRoomId(@Param("roomId") Long roomId);

    @Modifying
    @Transactional
    @Query("DELETE FROM GroupRoomMapping g WHERE g.contestId = :contestId AND g.groupName NOT IN :activeGroups")
    int deleteByContestIdAndGroupNameNotIn(@Param("contestId") Long contestId,
                                           @Param("activeGroups") Collection<String> activeGroups);

    /** 获取比赛去重后的分组名列表（推送期望 group 用） */
    @Query("SELECT DISTINCT g.groupName FROM GroupRoomMapping g WHERE g.contestId = :contestId")
    List<String> findDistinctGroupNamesByContestId(@Param("contestId") Long contestId);
}
