package com.contesthelper.service;

import com.contesthelper.ContestHelperApplication;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 集成测试：Service 与真实 Repository 协作。
 *
 * 目的：防止 Bug-1 类问题（Service 调用 Repository 时参数顺序错位）再次逃过单测。
 * 单测 mock Repository 不走 SQL，会错过参数错位。
 * 集成测试用真实 DB 触发 SQL，参数错位立刻表现为返回空/异常。
 *
 * <p><b>数据隔离</b>：全类标 {@code @Transactional}（且<b>不标</b> {@code @Commit}），
 * 每个用例造出来的机房（名字 {@code 集成测试机房-<8位UUID>}）与座位随事务回滚丢弃。
 * 曾有一个用例带 {@code @Commit}，把回滚反转成提交，每跑一次往 5432 库里永久写
 * 一个机房（历史累积 91 个）—— 已删除该注解：断言只依赖本事务内可见的状态，
 * 不需要落库之后回读，删掉后测试仍全绿即证明提交是多余的。
 *
 * <p>留下的数据：无。
 */
@SpringBootTest(classes = ContestHelperApplication.class)
@ActiveProfiles("test")
class SeatServiceIntegrationTest {

    @Autowired
    private SeatService seatService;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private SeatRepository seatRepository;

    private Room createTestRoom() {
        Room r = new Room();
        r.setName("集成测试机房-" + UUID.randomUUID().toString().substring(0, 8));
        r.setCreatedAt(java.time.LocalDateTime.now());
        r.setUpdatedAt(java.time.LocalDateTime.now());
        return roomRepository.save(r);
    }

    @Test
    @Transactional
    void assignNumberRange_shouldProcessAllSeatsInRect() {
        // 创建 5x5 网格
        Room room = createTestRoom();
        long roomId = room.getId();
        for (int y = 1; y <= 5; y++) {
            for (int x = 1; x <= 5; x++) {
                Seat s = new Seat();
                s.setRoomId(roomId);
                s.setX(x);
                s.setY(y);
                s.setLabel("T" + x + y);
                s.setSortOrder(0);
                s.setCreatedAt(java.time.LocalDateTime.now());
                seatRepository.save(s);
            }
        }

        // 调 Service 给整个 5x5 矩形编号
        SeatService.AssignNumberResult result = seatService.assignNumberRange(
                roomId, 1, 1, 5, 5, "row-major", 100, true);

        assertEquals(25, result.assigned().size(),
                "Bug-1 防护：Service 应返回 25 个座位（含端点），实际 = " + result.assigned().size());
        assertEquals(0, result.skipped().size(),
                "不应有 skipped，实际 = " + result.skipped().size());

        // 验证编号值
        Seat s11 = seatRepository.findByRoomIdOrderBySortOrder(roomId).stream()
                .filter(s -> s.getX() == 1 && s.getY() == 1).findFirst().orElseThrow();
        assertEquals(100, s11.getSeatNo(), "(1,1) 应被编号 100");
    }

    @Test
    @Transactional
    void assignNumberRange_colMajorDesc() {
        Room room = createTestRoom();
        long roomId = room.getId();
        for (int y = 1; y <= 3; y++) {
            for (int x = 1; x <= 3; x++) {
                Seat s = new Seat();
                s.setRoomId(roomId);
                s.setX(x);
                s.setY(y);
                s.setLabel("C" + x + y);
                s.setSortOrder(0);
                s.setCreatedAt(java.time.LocalDateTime.now());
                seatRepository.save(s);
            }
        }

        SeatService.AssignNumberResult result = seatService.assignNumberRange(
                roomId, 1, 1, 3, 3, "col-major", 1, false);

        assertEquals(9, result.assigned().size());
        // col-major desc 9 座：1+9-1=9, 9-1=8, 7, 6, 5, 4, 3, 2, 1
        Seat first = result.assigned().get(0);
        assertEquals(9, first.getSeatNo(), "col-major desc 首座 seat_no 应为 9");
    }

    @Test
    @Transactional
    void assignNumberRange_emptyRect() {
        Room room = createTestRoom();
        long roomId = room.getId();

        // 没座位，矩形查询应返回 0
        SeatService.AssignNumberResult result = seatService.assignNumberRange(
                roomId, 1, 1, 5, 5, "row-major", 1, true);

        assertEquals(0, result.assigned().size());
        assertEquals(0, result.skipped().size());
    }

    @Test
    @Transactional
    void clearNumber_shouldCountCleared() {
        Room room = createTestRoom();
        long roomId = room.getId();
        Seat s1 = new Seat();
        s1.setRoomId(roomId);
        s1.setX(1); s1.setY(1);
        s1.setLabel("K1");
        s1.setSortOrder(0);
        s1.setSeatNo(1);
        s1.setCreatedAt(java.time.LocalDateTime.now());
        seatRepository.save(s1);
        long id1 = s1.getId();

        Seat s2 = new Seat();
        s2.setRoomId(roomId);
        s2.setX(2); s2.setY(1);
        s2.setLabel("K2");
        s2.setSortOrder(0);
        s2.setSeatNo(2);
        s2.setCreatedAt(java.time.LocalDateTime.now());
        seatRepository.save(s2);
        long id2 = s2.getId();

        int cleared = seatService.clearNumber(java.util.List.of(id1, id2));
        assertEquals(2, cleared);

        // 验证已清
        Seat reloaded = seatRepository.findById(id1).orElseThrow();
        assertNull(reloaded.getSeatNo(), "编号应被清空");
    }
}