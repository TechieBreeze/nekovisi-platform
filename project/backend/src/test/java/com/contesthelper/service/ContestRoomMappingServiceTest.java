package com.contesthelper.service;

import com.contesthelper.dto.GroupRoomMappingItem;
import com.contesthelper.dto.GroupRoomMappingUpdate;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestRoom;
import com.contesthelper.model.GroupRoomMapping;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.ContestRoomRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * ContestRoomMappingService 单测 — 比赛-机房关联 + 组别-机房映射 业务规则。
 *
 * 边界覆盖：
 * - 状态机校验（finished/archived 禁止修改）
 * - running 状态禁止删除已有机房/映射
 * - 房间 ID 必须存在且被比赛引用
 * - cleanupEmptyGroupMappings 清理被删除组别的座位分配 + 账号关联
 */
class ContestRoomMappingServiceTest {

    private ContestRepository contests;
    private ContestRoomRepository contestRooms;
    private RoomRepository rooms;
    private GroupRoomMappingRepository groupMappings;
    private RegistrationFormRepository forms;
    private RegistrationRepository registrations;
    private SeatAssignmentRepository seatAssignments;
    private ContestAccountRepository contestAccounts;
    private EntityManager entityManager;

    private ContestRoomMappingService service;

    @BeforeEach
    void setUp() {
        contests = mock(ContestRepository.class);
        contestRooms = mock(ContestRoomRepository.class);
        rooms = mock(RoomRepository.class);
        groupMappings = mock(GroupRoomMappingRepository.class);
        forms = mock(RegistrationFormRepository.class);
        registrations = mock(RegistrationRepository.class);
        seatAssignments = mock(SeatAssignmentRepository.class);
        contestAccounts = mock(ContestAccountRepository.class);
        entityManager = mock(EntityManager.class);

        service = new ContestRoomMappingService(
            contests, contestRooms, rooms, groupMappings,
            forms, registrations, seatAssignments, contestAccounts);
        // @PersistenceContext 是 JPA 注入，构造时不赋值；用反射注入 mock
        ReflectionTestUtils.setField(service, "entityManager", entityManager);
    }

    private Contest newContest(Long id, String status) {
        Contest c = new Contest();
        c.setId(id);
        c.setStatus(status);
        return c;
    }

    // ─── updateContestRooms ─────────────────────────────────────

    @Test
    void updateContestRoomsFinishedThrows() {
        Contest c = newContest(1L, "finished");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateContestRooms(1L, List.of(10L, 11L)));
        assertEquals("已结束/归档的比赛不允许修改机房配置", ex.getMessage());
    }

    @Test
    void updateContestRoomsArchivedThrows() {
        Contest c = newContest(1L, "archived");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        assertThrows(ApiException.class,
            () -> service.updateContestRooms(1L, List.of(10L)));
    }

    @Test
    void updateContestRoomsRunningCannotRemove() {
        Contest c = newContest(1L, "running");
        ContestRoom cr = new ContestRoom();
        cr.setRoomId(10L);
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(contestRooms.findByContestId(1L)).thenReturn(List.of(cr));

        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateContestRooms(1L, List.of(11L))); // 尝试移除 10
        assertTrue(ex.getMessage().contains("不允许移除已有机房"));
    }

    @Test
    void updateContestRoomsRunningCanAddOnly() {
        Contest c = newContest(1L, "running");
        ContestRoom cr = new ContestRoom();
        cr.setRoomId(10L);
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(contestRooms.findByContestId(1L)).thenReturn(List.of(cr));
        when(rooms.existsById(10L)).thenReturn(true);
        when(rooms.existsById(11L)).thenReturn(true);
        when(contests.save(any(Contest.class))).thenAnswer(inv -> inv.getArgument(0));

        Contest updated = service.updateContestRooms(1L, List.of(10L, 11L));
        assertNotNull(updated);
        verify(contestRooms).deleteByContestId(1L);
        verify(contestRooms, times(2)).save(any(ContestRoom.class));
    }

    @Test
    void updateContestRoomsValidatesExistence() {
        Contest c = newContest(1L, "preparing");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(rooms.existsById(99L)).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateContestRooms(1L, List.of(99L)));
        assertTrue(ex.getMessage().contains("不存在"));
    }

    // ─── updateGroupMappings ────────────────────────────────────

    @Test
    void updateGroupMappingsFinishedThrows() {
        Contest c = newContest(1L, "finished");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        GroupRoomMappingUpdate data = new GroupRoomMappingUpdate();
        data.setMappings(List.of());
        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateGroupMappings(1L, data));
        assertEquals("已结束/归档的比赛不允许修改组别映射", ex.getMessage());
    }

    @Test
    void updateGroupMappingsRunningCannotRemove() {
        Contest c = newContest(1L, "running");
        GroupRoomMapping existing = new GroupRoomMapping();
        existing.setGroupName("g1");
        existing.setRoomId(10L);
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of(existing));

        // 试图修改 g1 改到 11（删 10+11）→ running 禁止删除
        GroupRoomMappingItem item = new GroupRoomMappingItem();
        item.setGroupName("g1");
        item.setRoomIds(List.of(11L));
        GroupRoomMappingUpdate data = new GroupRoomMappingUpdate();
        data.setMappings(List.of(item));
        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateGroupMappings(1L, data));
        assertTrue(ex.getMessage().contains("不允许删除已有的组别映射"));
    }

    @Test
    void updateGroupMappingsValidatesRoomReference() {
        Contest c = newContest(1L, "preparing");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(rooms.existsById(99L)).thenReturn(true);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of());  // 比赛没引用 99

        GroupRoomMappingItem item = new GroupRoomMappingItem();
        item.setGroupName("g1");
        item.setRoomIds(List.of(99L));
        GroupRoomMappingUpdate data = new GroupRoomMappingUpdate();
        data.setMappings(List.of(item));
        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateGroupMappings(1L, data));
        assertTrue(ex.getMessage().contains("未被本比赛引用"));
    }

    @Test
    void updateGroupMappingsValidatesExistence() {
        Contest c = newContest(1L, "preparing");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(rooms.existsById(99L)).thenReturn(false);

        GroupRoomMappingItem item = new GroupRoomMappingItem();
        item.setGroupName("g1");
        item.setRoomIds(List.of(99L));
        GroupRoomMappingUpdate data = new GroupRoomMappingUpdate();
        data.setMappings(List.of(item));
        ApiException ex = assertThrows(ApiException.class,
            () -> service.updateGroupMappings(1L, data));
        assertTrue(ex.getMessage().contains("不存在"));
    }

    @Test
    void updateGroupMappingsSuccessReplacesAndCleansUp() {
        Contest c = newContest(1L, "preparing");
        c.setFormId(7L);
        // 旧映射：g1→10
        GroupRoomMapping existing = new GroupRoomMapping();
        existing.setGroupName("g1");
        existing.setRoomId(10L);
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of(existing));
        when(rooms.existsById(20L)).thenReturn(true);
        ContestRoom cr20 = new ContestRoom();
        cr20.setRoomId(20L);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of(cr20));
        when(contests.save(any(Contest.class))).thenAnswer(inv -> inv.getArgument(0));
        // form source_groups
        com.contesthelper.model.RegistrationForm form = new com.contesthelper.model.RegistrationForm();
        form.setSourceGroups(new java.util.HashMap<>(java.util.Map.of("东华大学", "g1")));
        when(forms.findById(7L)).thenReturn(Optional.of(form));
        when(registrations.findIdsByFormIdAndSourceIn(eq(7L), anyList())).thenReturn(List.of(100L, 101L));
        when(contestAccounts.findByContestIdAndRegistrationIdIn(anyLong(), anyList())).thenReturn(new ArrayList<>());

        // 新映射：g2→20（g1 被删除）
        GroupRoomMappingItem item = new GroupRoomMappingItem();
        item.setGroupName("g2");
        item.setRoomIds(List.of(20L));
        GroupRoomMappingUpdate data = new GroupRoomMappingUpdate();
        data.setMappings(List.of(item));

        Contest updated = service.updateGroupMappings(1L, data);
        assertNotNull(updated);
        verify(groupMappings).deleteByContestId(1L);
        verify(groupMappings).save(any(GroupRoomMapping.class));
        // 清理被删组别 g1 的座位分配 + 账号
        verify(seatAssignments).deleteByContestIdInAndRegistrationIdIn(eq(List.of(1L)), eq(List.of(100L, 101L)));
    }

    // ─── getGroupMappings ───────────────────────────────────────

    @Test
    void getGroupMappingsAggregatesByGroup() {
        Contest c = newContest(1L, "preparing");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        GroupRoomMapping m1 = new GroupRoomMapping();
        m1.setGroupName("g1");
        m1.setRoomId(10L);
        GroupRoomMapping m2 = new GroupRoomMapping();
        m2.setGroupName("g1");
        m2.setRoomId(11L);
        GroupRoomMapping m3 = new GroupRoomMapping();
        m3.setGroupName("g2");
        m3.setRoomId(20L);
        when(groupMappings.findByContestId(1L)).thenReturn(List.of(m1, m2, m3));

        List<java.util.Map<String, Object>> result = service.getGroupMappings(1L);
        assertEquals(2, result.size());
        assertEquals("g1", result.get(0).get("group_name"));
        assertEquals(List.of(10L, 11L), result.get(0).get("room_ids"));
        assertEquals("g2", result.get(1).get("group_name"));
        assertEquals(List.of(20L), result.get(1).get("room_ids"));
    }

    @Test
    void getGroupMappingsContestNotFoundThrows() {
        when(contests.findById(99L)).thenReturn(Optional.empty());
        assertThrows(ApiException.class, () -> service.getGroupMappings(99L));
    }

    // ─── M1: JPA flush() + clear() 行为保护 ─────────────────────
    // 这些用例防止未来重构静默删除 entityManager.flush()/clear() 而所有用例仍绿。

    @Test
    void updateContestRoomsSuccessFlushesAndClears() {
        Contest c = newContest(1L, "preparing");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(rooms.existsById(10L)).thenReturn(true);
        when(contests.save(any(Contest.class))).thenAnswer(inv -> inv.getArgument(0));

        service.updateContestRooms(1L, List.of(10L));
        verify(entityManager, times(1)).flush();
        verify(entityManager, times(1)).clear();
    }

    @Test
    void updateContestRoomsValidationFailureSkipsFlush() {
        // badRequest 在 deleteByContestId 之前抛出 → 不应触发 flush/clear
        Contest c = newContest(1L, "finished");  // 触发 ApiException.badRequest
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        assertThrows(ApiException.class, () -> service.updateContestRooms(1L, List.of(10L)));
        verify(entityManager, never()).flush();
        verify(entityManager, never()).clear();
    }

    @Test
    void updateGroupMappingsSuccessFlushesAndClears() {
        Contest c = newContest(1L, "preparing");
        c.setFormId(7L);
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(rooms.existsById(20L)).thenReturn(true);
        ContestRoom cr20 = new ContestRoom();
        cr20.setRoomId(20L);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of(cr20));
        when(contests.save(any(Contest.class))).thenAnswer(inv -> inv.getArgument(0));
        // form source_groups 为空时 cleanup 不做事
        when(forms.findById(7L)).thenReturn(Optional.empty());

        GroupRoomMappingItem item = new GroupRoomMappingItem();
        item.setGroupName("g1");
        item.setRoomIds(List.of(20L));
        GroupRoomMappingUpdate payload = new GroupRoomMappingUpdate();
        payload.setMappings(List.of(item));

        service.updateGroupMappings(1L, payload);
        verify(entityManager, times(1)).flush();
        verify(entityManager, times(1)).clear();
    }

    @Test
    void updateGroupMappingsValidationFailureSkipsFlush() {
        Contest c = newContest(1L, "finished");  // 触发 ApiException
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        GroupRoomMappingUpdate payload = new GroupRoomMappingUpdate();
        payload.setMappings(List.of());
        assertThrows(ApiException.class, () -> service.updateGroupMappings(1L, payload));
        verify(entityManager, never()).flush();
        verify(entityManager, never()).clear();
    }
}