package com.contesthelper.controller;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.repository.*;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 机房配置导入/导出（单个与多个机房、同名冲突策略、活跃比赛覆盖拦截）单元测试。
 */
class RoomsExportImportTest {

    @Test
    @DisplayName("导出单个与多个机房：保留完整 2D 坐标、编号与故障占位格（seat_no=null）")
    @SuppressWarnings("unchecked")
    void exportSingleAndMultipleRoomsPreservesLayoutAndFaultySeats() {
        var ctx = fixture();
        Room r1 = room(1L, "信息楼 401");
        Room r2 = room(2L, "信息楼 402");
        when(ctx.rooms.findAllById(List.of(1L))).thenReturn(List.of(r1));
        when(ctx.rooms.findAllByOrderByIdAsc()).thenReturn(List.of(r1, r2));
        when(ctx.seats.findByRoomIdOrderBySortOrder(1L)).thenReturn(List.of(
                seat(11L, 1L, 2, 1, null, "B1"),
                seat(10L, 1L, 1, 1, 1, "A1")));
        when(ctx.seats.findByRoomIdOrderBySortOrder(2L)).thenReturn(List.of(
                seat(20L, 2L, 1, 1, 1, "A1")));

        Map<String, Object> single = ctx.controller.exportRooms("1");
        assertEquals("nekovisi-rooms/1", single.get("schema"));
        List<Map<String, Object>> singleRooms = (List<Map<String, Object>>) single.get("rooms");
        assertEquals(1, singleRooms.size());
        assertEquals("信息楼 401", singleRooms.get(0).get("name"));
        List<Map<String, Object>> exportedSeats = (List<Map<String, Object>>) singleRooms.get(0).get("seats");
        assertEquals(2, exportedSeats.size());
        assertEquals(1, exportedSeats.get(0).get("x"));
        assertEquals(1, exportedSeats.get(0).get("seat_no"));
        assertEquals(2, exportedSeats.get(1).get("x"));
        assertNull(exportedSeats.get(1).get("seat_no"), "故障占位座需保留 seat_no=null");

        Map<String, Object> all = ctx.controller.exportRooms(null);
        assertEquals(2, ((List<?>) all.get("rooms")).size());
    }

    @Test
    @DisplayName("导入多机房：rename 自动重命名，skip 跳过同名，overwrite 在活跃比赛占用时拒绝覆盖")
    @SuppressWarnings("unchecked")
    void importSupportsRenameSkipAndProtectedOverwrite() {
        var ctx = fixture();
        Room existing = room(1L, "信息楼 401");
        when(ctx.rooms.findByName("信息楼 401")).thenReturn(Optional.of(existing));
        when(ctx.rooms.findByName("信息楼 401 (2)")).thenReturn(Optional.empty());
        when(ctx.rooms.findByName("新建机房")).thenReturn(Optional.empty());
        when(ctx.rooms.saveAndFlush(any(Room.class))).thenAnswer(inv -> {
            Room r = inv.getArgument(0);
            if (r.getId() == null) r.setId(99L);
            return r;
        });
        when(ctx.seats.findByRoomIdOrderBySortOrder(anyLong())).thenReturn(List.of());

        List<Map<String, Object>> roomsPayload = List.of(
                Map.of("name", "信息楼 401", "seats", List.of(Map.of("x", 1, "y", 1, "seat_no", 1))),
                Map.of("name", "新建机房", "seats", List.of(Map.of("x", 1, "y", 1, "seat_no", 1), Map.of("x", 2, "y", 1))));

        // 1. rename 策略：同名自动改名为 "信息楼 401 (2)"
        Map<String, Object> renamedRes = ctx.controller.importRooms(Map.of(
                "conflict_strategy", "rename",
                "rooms", roomsPayload));
        assertEquals(2, renamedRes.get("created_count"));
        assertEquals(0, ((List<?>) renamedRes.get("errors")).size());

        // 2. skip 策略：跳过同名
        Map<String, Object> skipRes = ctx.controller.importRooms(Map.of(
                "conflict_strategy", "skip",
                "rooms", roomsPayload));
        assertEquals(1, skipRes.get("created_count"));
        assertEquals(1, skipRes.get("skipped_count"));

        // 3. overwrite 策略：若同名机房被活跃比赛占用，拒绝覆盖并记录错误
        when(ctx.seats.findIdsByRoomId(1L)).thenReturn(List.of(10L));
        when(ctx.seatAssignments.countActiveBySeatIds(List.of(10L))).thenReturn(3L);
        Map<String, Object> overwriteBlocked = ctx.controller.importRooms(Map.of(
                "conflict_strategy", "overwrite",
                "rooms", List.of(Map.of("name", "信息楼 401", "seats", List.of(Map.of("x", 1, "y", 1, "seat_no", 1))))));
        assertEquals(0, overwriteBlocked.get("overwritten_count"));
        List<String> errs = (List<String>) overwriteBlocked.get("errors");
        assertEquals(1, errs.size());
        assertTrue(errs.get(0).contains("活跃比赛"));
    }

    @Test
    @DisplayName("导入校验：拦截重复坐标与重复座位编号")
    @SuppressWarnings("unchecked")
    void importRejectsDuplicateCoordsAndDuplicateSeatNumbers() {
        var ctx = fixture();
        Map<String, Object> res = ctx.controller.importRooms(Map.of(
                "conflict_strategy", "rename",
                "rooms", List.of(
                        Map.of("name", "重复坐标机房", "seats", List.of(
                                Map.of("x", 1, "y", 1, "seat_no", 1),
                                Map.of("x", 1, "y", 1, "seat_no", 2))),
                        Map.of("name", "重号机房", "seats", List.of(
                                Map.of("x", 1, "y", 1, "seat_no", 5),
                                Map.of("x", 2, "y", 1, "seat_no", 5))))));
        assertEquals(0, res.get("created_count"));
        List<String> errors = (List<String>) res.get("errors");
        assertEquals(2, errors.size());
        assertTrue(errors.get(0).contains("重复坐标"));
        assertTrue(errors.get(1).contains("重复座位编号"));
    }

    @Test
    @DisplayName("导出不存在的机房 ID 返回 404")
    void exportMissingRoomThrowsNotFound() {
        var ctx = fixture();
        when(ctx.rooms.findAllById(List.of(404L))).thenReturn(List.of());
        ApiException ex = assertThrows(ApiException.class, () -> ctx.controller.exportRooms("404"));
        assertEquals(404, ex.getStatusCode());
    }

    private record Fixture(RoomsController controller, RoomRepository rooms, SeatRepository seats,
                           SeatAssignmentRepository seatAssignments) {}

    private static Fixture fixture() {
        RoomRepository rooms = mock(RoomRepository.class);
        SeatRepository seats = mock(SeatRepository.class);
        ContestRoomRepository contestRooms = mock(ContestRoomRepository.class);
        ContestRepository contests = mock(ContestRepository.class);
        SeatAssignmentRepository seatAssignments = mock(SeatAssignmentRepository.class);
        GroupRoomMappingRepository groupMappings = mock(GroupRoomMappingRepository.class);
        return new Fixture(
                new RoomsController(rooms, seats, contestRooms, contests, seatAssignments, groupMappings),
                rooms, seats, seatAssignments);
    }

    private static Room room(Long id, String name) {
        Room r = new Room();
        r.setId(id);
        r.setName(name);
        r.setCreatedAt(LocalDateTime.now());
        r.setUpdatedAt(LocalDateTime.now());
        return r;
    }

    private static Seat seat(Long id, Long roomId, int x, int y, Integer no, String label) {
        return Seat.builder().id(id).roomId(roomId).x(x).y(y).seatNo(no).label(label)
                .sortOrder(1).createdAt(LocalDateTime.now()).build();
    }
}
