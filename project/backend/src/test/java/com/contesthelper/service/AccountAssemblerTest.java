package com.contesthelper.service;

import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.Registration;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.model.SeatAssignment;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

/**
 * AccountAssembler 单测 — 验证 toAccountMaps 批量组装 + N+1 修复（一次 findAllById 替代 N 次 findById）。
 *
 * 对应端点 GET /api/contests/{id}/accounts（Round 6 M3 重构）。
 */
class AccountAssemblerTest {

    private ContestAccountRepository contestAccounts;
    private SeatAssignmentRepository seatAssignments;
    private SeatRepository seats;
    private RoomRepository rooms;
    private RegistrationRepository registrations;

    private AccountAssembler assembler;

    @BeforeEach
    void setUp() {
        contestAccounts = mock(ContestAccountRepository.class);
        seatAssignments = mock(SeatAssignmentRepository.class);
        seats = mock(SeatRepository.class);
        rooms = mock(RoomRepository.class);
        registrations = mock(RegistrationRepository.class);
        assembler = new AccountAssembler(contestAccounts, seatAssignments, seats, rooms, registrations);
    }

    private ContestAccount newAccount(Long id, Long seatAssignmentId, Long registrationId) {
        ContestAccount a = new ContestAccount();
        a.setId(id);
        a.setAccountType("contest");
        a.setUsername("user_" + id);
        a.setPassword("pwd");
        a.setDisplayName("用户" + id);
        a.setSeatAssignmentId(seatAssignmentId);
        a.setRegistrationId(registrationId);
        a.setPushStatus("pending");
        return a;
    }

    @Test
    void emptyListReturnsEmpty() {
        assertEquals(List.of(), assembler.toAccountMaps(List.of()));
        // 不应触发任何查询
        verifyNoInteractions(contestAccounts, seatAssignments, seats, rooms, registrations);
    }

    @Test
    void singleAccountNoSeatNoRegReturnsMinimalMap() {
        ContestAccount a = newAccount(1L, null, null);
        List<Map<String, Object>> out = assembler.toAccountMaps(List.of(a));

        assertEquals(1, out.size());
        Map<String, Object> m = out.get(0);
        assertEquals(1L, m.get("id"));
        assertEquals("user_1", m.get("username"));
        assertNull(m.get("seat_label"));
        assertNull(m.get("room_name"));
        assertEquals(new LinkedHashMap<>(), m.get("registration_data"));
    }

    @Test
    void batchAssemblyUsesFindAllByIdNotFindById() {
        // 50 个账号，每个有 seat_assignment_id → 验证只调一次 findAllById
        List<ContestAccount> accs = new ArrayList<>();
        for (long i = 1; i <= 50; i++) {
            accs.add(newAccount(i, i, i));
        }

        // mock findAllById 返回空（seatAssignmentId 都查不到）
        when(seatAssignments.findAllById(anyCollection())).thenReturn(List.of());

        List<Map<String, Object>> out = assembler.toAccountMaps(accs);

        assertEquals(50, out.size());
        // 单条 findById 从未被调用
        verify(seatAssignments, never()).findById(any());
        verify(seats, never()).findById(any());
        verify(rooms, never()).findById(any());
        verify(registrations, never()).findById(any());
    }

    @Test
    void assemblesFullChainSeatToRoomToRegistration() {
        ContestAccount a = newAccount(1L, 100L, 200L);

        SeatAssignment sa = new SeatAssignment();
        sa.setId(100L);
        sa.setSeatId(11L);
        sa.setRegistrationId(200L);
        Seat seat = new Seat();
        seat.setId(11L);
        seat.setRoomId(22L);
        seat.setLabel("A3");
        Room room = new Room();
        room.setId(22L);
        room.setName("机房A");
        Registration reg = new Registration();
        reg.setId(200L);
        Map<String, Object> regData = new LinkedHashMap<>();
        regData.put("name", "张三");
        regData.put("school", "某校");
        reg.setData(regData);

        when(seatAssignments.findAllById(anyCollection())).thenReturn(List.of(sa));
        when(seats.findAllById(anyCollection())).thenReturn(List.of(seat));
        when(rooms.findAllById(anyCollection())).thenReturn(List.of(room));
        when(registrations.findAllById(anyCollection())).thenReturn(List.of(reg));

        List<Map<String, Object>> out = assembler.toAccountMaps(List.of(a));
        assertEquals(1, out.size());
        Map<String, Object> m = out.get(0);

        assertEquals("A3", m.get("seat_label"));
        assertEquals("机房A", m.get("room_name"));
        Map<String, Object> outReg = (Map<String, Object>) m.get("registration_data");
        assertEquals("张三", outReg.get("name"));
        assertEquals("某校", outReg.get("school"));
    }

    @Test
    void nullSeatAssignmentIdSkipsLookup() {
        ContestAccount a = newAccount(1L, null, 200L);
        when(registrations.findAllById(anyCollection())).thenReturn(List.of());

        List<Map<String, Object>> out = assembler.toAccountMaps(List.of(a));

        assertNull(out.get(0).get("seat_label"));
        assertNull(out.get(0).get("room_name"));
        // saIds 空 → seatAssignments.findAllById 不被调用（短路优化）
        verify(seatAssignments, never()).findAllById(anyCollection());
        // seatIds 空 → seats/rooms 不查
        verify(seats, never()).findAllById(anyCollection());
        verify(rooms, never()).findAllById(anyCollection());
        // registration 不空 → 查 1 次
        verify(registrations, times(1)).findAllById(anyCollection());
    }
}