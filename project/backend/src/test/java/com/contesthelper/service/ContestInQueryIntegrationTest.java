/**
 * findByContestIdAndRegistrationIdIn 集成测试（评审报告 P1 #6 / commit dce0088）
 *
 * 为什么必须是集成测试而不是 mock 单测：
 * Spring Data JPA 的派生查询是**方法名即查询**。方法名拼错参数、IN 子句顺序写反、
 * Collection vs List 绑定错，编译期完全无感，单测（mock repository）也永远绿 ——
 * 只有真正把 SQL 发给 DB 才能暴露。
 *
 * 覆盖两个同名但签名不同的方法（参数类型 Collection / List 刻意不同，
 * 正是错绑的高发点）：
 *   SeatAssignmentRepository.findByContestIdAndRegistrationIdIn(Long, Collection<Long>)
 *   ContestAccountRepository.findByContestIdAndRegistrationIdIn(Long, List<Long>)
 */
package com.contesthelper.service;

import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.model.SeatAssignment;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ContestInQueryIntegrationTest {

    @Autowired SeatAssignmentRepository seatAssignments;
    @Autowired ContestAccountRepository contestAccounts;
    @Autowired RoomRepository rooms;
    @Autowired SeatRepository seats;

    private static final Long CONTEST_A = 9001L;
    private static final Long CONTEST_B = 9002L;

    @BeforeEach
    void setUp() {
        Long roomId = newRoom("in-query-test-" + System.nanoTime());

        // CONTEST_A：5 条 seatAssignment（regId 100..104）+ 5 条 account
        // 注意 (contest_id, seat_id) 上有唯一约束 uq_contest_id_seat_id ——
        // 同一比赛内每条 assignment 必须用不同座位，所以每次循环新建一个 seat。
        for (int i = 0; i < 5; i++) {
            SeatAssignment sa = new SeatAssignment();
            sa.setContestId(CONTEST_A);
            sa.setRegistrationId(100L + i);
            sa.setSeatId(newSeat(roomId, i + 1));
            sa.setCreatedAt(LocalDateTime.now());
            seatAssignments.save(sa);

            ContestAccount ca = new ContestAccount();
            ca.setContestId(CONTEST_A);
            ca.setRegistrationId(100L + i);
            ca.setUsername("a" + i);
            ca.setPassword("pw" + i);
            ca.setCreatedAt(LocalDateTime.now());
            contestAccounts.save(ca);
        }

        // CONTEST_B：1 条（regId 200）。用于验证「不能跨比赛串数据」：
        // IN 子集恰好命中 A 的 regId 时，B 的行必须不出现；反过来 A 查 200L 必须空。
        SeatAssignment b = new SeatAssignment();
        b.setContestId(CONTEST_B);
        b.setRegistrationId(200L);
        b.setSeatId(newSeat(roomId, 99));
        b.setCreatedAt(LocalDateTime.now());
        seatAssignments.save(b);

        ContestAccount bca = new ContestAccount();
        bca.setContestId(CONTEST_B);
        bca.setRegistrationId(200L);
        bca.setUsername("b0");
        bca.setPassword("pw");
        bca.setCreatedAt(LocalDateTime.now());
        contestAccounts.save(bca);
    }

    private Long newRoom(String name) {
        Room r = new Room();
        r.setName(name);
        r.setCreatedAt(LocalDateTime.now());
        r.setUpdatedAt(LocalDateTime.now());
        rooms.save(r);
        return r.getId();
    }

    private Long newSeat(Long roomId, int no) {
        Seat s = new Seat();
        s.setRoomId(roomId);
        s.setLabel("S" + no);
        s.setX(no);
        s.setY(1);
        s.setSeatNo(no);
        s.setCreatedAt(LocalDateTime.now());
        seats.save(s);
        return s.getId();
    }

    @Test
    void seatAssignmentIn_子集命中且不越比赛() {
        List<SeatAssignment> got = seatAssignments
                .findByContestIdAndRegistrationIdIn(CONTEST_A, Arrays.asList(100L, 102L, 104L));

        assertThat(got).hasSize(3);
        assertThat(got).allSatisfy(sa -> assertThat(sa.getContestId()).isEqualTo(CONTEST_A));
        assertThat(got).extracting(SeatAssignment::getRegistrationId)
                .containsExactlyInAnyOrder(100L, 102L, 104L);
    }

    @Test
    void contestAccountIn_子集命中且不越比赛() {
        List<ContestAccount> got = contestAccounts
                .findByContestIdAndRegistrationIdIn(CONTEST_A, Arrays.asList(101L, 103L));

        assertThat(got).hasSize(2);
        assertThat(got).allSatisfy(ca -> assertThat(ca.getContestId()).isEqualTo(CONTEST_A));
        assertThat(got).extracting(ContestAccount::getRegistrationId)
                .containsExactlyInAnyOrder(101L, 103L);
    }

    /** 传 ArrayList（运行时同为 List）也必须工作 —— 防 Collection/List 绑错。 */
    @Test
    void seatAssignmentIn_接受ArrayList() {
        List<Long> ids = new ArrayList<>(Arrays.asList(100L, 101L));
        assertThat(seatAssignments.findByContestIdAndRegistrationIdIn(CONTEST_A, ids)).hasSize(2);
    }

    /** IN 集合为 null / 空时不能抛 SQL 异常：调用方（批量回填 seatAssignmentId）会传空。 */
    @Test
    void in_空集合与单元素() {
        assertThat(seatAssignments.findByContestIdAndRegistrationIdIn(
                CONTEST_A, Collections.emptyList())).isEmpty();
        assertThat(contestAccounts.findByContestIdAndRegistrationIdIn(
                CONTEST_A, Collections.emptyList())).isEmpty();

        assertThat(seatAssignments.findByContestIdAndRegistrationIdIn(
                CONTEST_A, Collections.singletonList(104L))).hasSize(1);
    }

    /** 关键回归：regId 存在但不属于该比赛 → 必须返回空（IN 参数顺序错位会在这里露馅）。 */
    @Test
    void in_regId存在但不属于该比赛则返回空() {
        // 200L 只存在于 CONTEST_B
        assertThat(seatAssignments.findByContestIdAndRegistrationIdIn(
                CONTEST_A, Collections.singletonList(200L))).isEmpty();
        assertThat(contestAccounts.findByContestIdAndRegistrationIdIn(
                CONTEST_A, Collections.singletonList(200L))).isEmpty();
    }
}
