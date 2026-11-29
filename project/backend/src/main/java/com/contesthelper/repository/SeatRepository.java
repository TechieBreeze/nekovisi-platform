package com.contesthelper.repository;

import com.contesthelper.model.Seat;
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
public interface SeatRepository extends JpaRepository<Seat, Long> {
    /** @Deprecated sort_order 字段不再使用；保留仅为兼容。*/
    @Deprecated
    List<Seat> findByRoomIdOrderBySortOrder(Long roomId);

    /** 新排序：(y ASC, x ASC)。座位按行优先、列内按 x 递增。*/
    List<Seat> findByRoomIdOrderByYAscXAsc(Long roomId);

    /** 按 roomId + (x,y) 查找单个座位（用于 batch upsert）。*/
    java.util.Optional<Seat> findByRoomIdAndXAndY(Long roomId, Integer x, Integer y);

    /** 检查同房间内某坐标是否已被占用。*/
    boolean existsByRoomIdAndXAndY(Long roomId, Integer x, Integer y);

    /** 检查同房间内某编号是否已被占用（NULL 不参与）。*/
    boolean existsByRoomIdAndSeatNo(Long roomId, Integer seatNo);

    /** 按 ID 列表批量查询（用于批量编号/清编号）。*/
    List<Seat> findByIdIn(Collection<Long> ids);

    /** 检查坐标是否在房间内已被占用（排除自身 ID，用于 PATCH 防冲突）。*/
    @Query("SELECT COUNT(s) FROM Seat s WHERE s.roomId = :roomId AND s.x = :x AND s.y = :y AND s.id <> :excludeId")
    long countByRoomXyExcludingId(@Param("roomId") Long roomId,
                                  @Param("x") Integer x,
                                  @Param("y") Integer y,
                                  @Param("excludeId") Long excludeId);

    /** 检查编号是否在房间内已被占用（排除自身 ID）。*/
    @Query("SELECT COUNT(s) FROM Seat s WHERE s.roomId = :roomId AND s.seatNo = :seatNo AND s.id <> :excludeId")
    long countByRoomSeatNoExcludingId(@Param("roomId") Long roomId,
                                     @Param("seatNo") Integer seatNo,
                                     @Param("excludeId") Long excludeId);

    /** 查房间内编号已被占用的 IDs（用于拖拽编号冲突检测）。*/
    @Query("SELECT s.id FROM Seat s WHERE s.roomId = :roomId AND s.seatNo IN :seatNos")
    List<Long> findIdsByRoomIdAndSeatNosIn(@Param("roomId") Long roomId,
                                           @Param("seatNos") Collection<Integer> seatNos);

    /** 矩形内所有座位（用于"矩形内编号被占用"检测）。*/
    @Query("SELECT s.id FROM Seat s WHERE s.roomId = :roomId " +
           "AND s.x BETWEEN :x1 AND :x2 AND s.y BETWEEN :y1 AND :y2")
    List<Long> findIdsInRect(@Param("roomId") Long roomId,
                             @Param("x1") Integer x1, @Param("x2") Integer x2,
                             @Param("y1") Integer y1, @Param("y2") Integer y2);

    /** 派生方法：同房间内，x 在 [x1,x2] 且 y 在 [y1,y2] 的座位（按 x,y 升序）。 */
    List<Seat> findByRoomIdAndXBetweenAndYBetweenOrderByXAscYAsc(
            Long roomId, Integer x1, Integer x2, Integer y1, Integer y2);

    @Query("SELECT COALESCE(MAX(s.sortOrder), 0) FROM Seat s WHERE s.roomId = :roomId")
    Integer findMaxSortOrder(@Param("roomId") Long roomId);

    @Query("SELECT s.label FROM Seat s WHERE s.roomId = :roomId")
    List<String> findLabelsByRoomId(@Param("roomId") Long roomId);

    @Query("SELECT s.id FROM Seat s WHERE s.roomId = :roomId")
    List<Long> findIdsByRoomId(@Param("roomId") Long roomId);

    @Query("SELECT s.id FROM Seat s WHERE s.roomId IN :roomIds")
    List<Long> findIdsByRoomIdIn(@Param("roomIds") Collection<Long> roomIds);

    @Modifying
    @Transactional
    void deleteByRoomId(Long roomId);
}