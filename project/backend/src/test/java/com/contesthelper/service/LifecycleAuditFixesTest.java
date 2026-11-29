package com.contesthelper.service;

import com.contesthelper.controller.AccountsController;
import com.contesthelper.controller.RegistrationController;
import com.contesthelper.controller.RoomsController;
import com.contesthelper.dto.BulkDeleteRequest;
import com.contesthelper.dto.BulkImportRequest;
import com.contesthelper.dto.SeatBatchCreate;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import jakarta.persistence.EntityManager;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 比赛全生命周期审计修复回归单测。
 */
class LifecycleAuditFixesTest {

    @Test
    void deleteOjConfigRejectsActiveReferenceAndAllowsDetachedArchived() {
        var ojRepo = mock(OjConfigRepository.class);
        var contestRepo = mock(ContestRepository.class);
        var cfg = new OjConfig();
        cfg.setId(7L);
        cfg.setName("DJ");
        when(ojRepo.findById(7L)).thenReturn(Optional.of(cfg));

        var active = new Contest();
        active.setId(1L);
        active.setName("校赛2026");
        active.setStatus("preparing");
        active.setOjConfigId(7L);
        when(contestRepo.findByOjConfigId(7L)).thenReturn(List.of(active));

        var ctrl = new AccountsController(
                ojRepo, mock(AccountBatchRepository.class), mock(AccountRepository.class),
                mock(RegistrationFormRepository.class), mock(AccountGenerator.class),
                mock(DomjudgeClient.class), mock(DomjudgeWebClientFactory.class),
                mock(RegistrationFormGuard.class), contestRepo);

        ApiException ex = assertThrows(ApiException.class, () -> ctrl.deleteOjConfig(7L));
        assertEquals(409, ex.getStatusCode());
        verify(ojRepo, never()).delete(any());

        // 已归档且已解绑 OJ ID 的比赛不阻塞删除
        active.setStatus("archived");
        active.setOjContestId(null);
        active.setOjWarmupId(null);
        assertEquals(Map.of("ok", true), ctrl.deleteOjConfig(7L));
        verify(ojRepo).delete(cfg);
    }

    @Test
    void deleteRoomCleansUpArchivedContestLinksAndAddSeatsAvoidsSeatNoCollision() {
        var rooms = mock(RoomRepository.class);
        var seats = mock(SeatRepository.class);
        var contestRooms = mock(ContestRoomRepository.class);
        var groupMappings = mock(GroupRoomMappingRepository.class);
        var room = new Room();
        room.setId(5L);
        room.setName("A101");
        when(rooms.findById(5L)).thenReturn(Optional.of(room));
        when(contestRooms.findActiveContestsByRoomId(5L)).thenReturn(List.of());

        var ctrl = new RoomsController(rooms, seats, contestRooms,
                mock(ContestRepository.class), mock(SeatAssignmentRepository.class), groupMappings);
        ctrl.deleteRoom(5L);
        verify(contestRooms).deleteByRoomId(5L);
        verify(groupMappings).deleteByRoomId(5L);
        verify(seats).deleteByRoomId(5L);
        verify(rooms).delete(room);

        // addSeats 在已有大 seatNo（如画布编排 25 号，但 maxSortOrder=2）时不撞号
        Seat existingSeat = new Seat();
        existingSeat.setId(1L);
        existingSeat.setLabel("A01");
        existingSeat.setSeatNo(25);
        when(seats.findMaxSortOrder(5L)).thenReturn(2);
        when(seats.findByRoomIdOrderBySortOrder(5L)).thenReturn(List.of(existingSeat));
        when(seats.findLabelsByRoomId(5L)).thenReturn(List.of("A01"));
        when(seats.saveAll(anyList())).thenAnswer(inv -> inv.getArgument(0));

        SeatBatchCreate req = new SeatBatchCreate();
        req.setMode("manual");
        req.setLabels(List.of("B1", "B2"));
        var added = ctrl.addSeats(5L, req);
        assertEquals(26, added.get(0).getSeatNo());
        assertEquals(27, added.get(1).getSeatNo());
    }

    @Test
    void deleteRecordsBlocksPushedOrRunningAndOverwriteAllowsUnusedSource() {
        var forms = mock(RegistrationFormRepository.class);
        var records = mock(RegistrationRepository.class);
        var contests = mock(ContestRepository.class);
        var seatAssignments = mock(SeatAssignmentRepository.class);
        var accounts = mock(ContestAccountRepository.class);
        var guard = mock(RegistrationFormGuard.class);
        var pushTasks = mock(PushTaskService.class);

        var form = new RegistrationForm();
        form.setId(10L);
        form.setFields(List.of(Map.of("key", "name", "label", "姓名", "required", true)));
        when(guard.requireWritable(10L)).thenReturn(form);

        var contest = new Contest();
        contest.setId(1L);
        contest.setName("实测赛");
        when(contests.findByFormId(10L)).thenReturn(List.of(contest));
        when(contests.findLockedById(1L)).thenReturn(Optional.of(contest));

        var ctrl = new RegistrationController(forms, records, mock(FieldTemplateRepository.class),
                contests, seatAssignments, accounts, mock(GroupRoomMappingRepository.class), guard, pushTasks);

        // 1. 推送中禁止删除记录
        when(pushTasks.hasRunningPush(1L)).thenReturn(true);
        BulkDeleteRequest delReq = new BulkDeleteRequest();
        delReq.setIds(List.of(100L));
        ApiException runningEx = assertThrows(ApiException.class, () -> ctrl.deleteRecords(10L, delReq));
        assertEquals(409, runningEx.getStatusCode());

        // 2. 已推送账号禁止直接删除记录
        when(pushTasks.hasRunningPush(1L)).thenReturn(false);
        ContestAccount pushedAcc = new ContestAccount();
        pushedAcc.setRegistrationId(100L);
        pushedAcc.setPushStatus("pushed");
        when(accounts.findByContestIdAndRegistrationIdIn(1L, List.of(100L))).thenReturn(List.of(pushedAcc));
        ApiException pushedEx = assertThrows(ApiException.class, () -> ctrl.deleteRecords(10L, delReq));
        assertEquals(409, pushedEx.getStatusCode());

        // 3. 覆盖未排座未建号的来源 B 时，不应被来源 A 的排座阻塞
        when(records.findIdsByFormIdAndSource(10L, "B")).thenReturn(List.of(200L));
        SeatAssignment seatOfA = new SeatAssignment();
        seatOfA.setRegistrationId(100L);
        when(seatAssignments.findByContestId(1L)).thenReturn(List.of(seatOfA));
        when(accounts.findByContestId(1L)).thenReturn(List.of(pushedAcc));

        BulkImportRequest importReq = new BulkImportRequest();
        importReq.setSource("B");
        importReq.setRecords(List.of(Map.of("name", "新选手")));
        var resp = ctrl.importRecords(10L, importReq);
        assertEquals(1, resp.getSuccessCount());
        assertTrue(resp.isReplaced());
        verify(records).deleteByFormIdAndSource(10L, "B");
    }

    @Test
    void updateContestRoomsAllowsRemovingUnusedRoomWhenAnotherRoomHasSeats() {
        var contests = mock(ContestRepository.class);
        var contestRooms = mock(ContestRoomRepository.class);
        var rooms = mock(RoomRepository.class);
        var groupMappings = mock(GroupRoomMappingRepository.class);
        var seatAssignments = mock(SeatAssignmentRepository.class);
        var seats = mock(SeatRepository.class);

        Contest c = new Contest();
        c.setId(1L);
        c.setStatus("preparing");
        ContestRoom cr1 = new ContestRoom(); cr1.setRoomId(10L);
        ContestRoom cr2 = new ContestRoom(); cr2.setRoomId(20L);
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(contestRooms.findByContestId(1L)).thenReturn(List.of(cr1, cr2));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(rooms.existsById(10L)).thenReturn(true);
        when(contests.save(any())).thenAnswer(inv -> inv.getArgument(0));

        // 20 号机房有座位 201，但无分配；10 号机房有分配
        when(seats.findIdsByRoomIdIn(Set.of(20L))).thenReturn(List.of(201L));
        when(seatAssignments.countByContestIdAndSeatIdIn(1L, List.of(201L))).thenReturn(0L);

        var svc = new ContestRoomMappingService(contests, contestRooms, rooms, groupMappings,
                mock(RegistrationFormRepository.class), mock(RegistrationRepository.class),
                seatAssignments, mock(ContestAccountRepository.class), seats);
        svc.setEntityManager(mock(EntityManager.class));

        assertDoesNotThrow(() -> svc.updateContestRooms(1L, List.of(10L)));

        // 若 20 号机房本身有分配，则拒绝移除
        when(seatAssignments.countByContestIdAndSeatIdIn(1L, List.of(201L))).thenReturn(1L);
        assertThrows(ApiException.class, () -> svc.updateContestRooms(1L, List.of(10L)));
    }

    @Test
    void excelExportSanitizesSpecialCharsAndDeduplicatesLongSheetNames() throws Exception {
        var contests = mock(ContestRepository.class);
        var accounts = mock(ContestAccountRepository.class);
        var seatAssignments = mock(SeatAssignmentRepository.class);
        var seats = mock(SeatRepository.class);
        var rooms = mock(RoomRepository.class);
        var regs = mock(RegistrationRepository.class);
        var forms = mock(RegistrationFormRepository.class);

        Contest c = new Contest(); c.setId(1L); c.setFormId(10L); c.setName("导出测试");
        when(contests.findById(1L)).thenReturn(Optional.of(c));
        when(forms.findById(10L)).thenReturn(Optional.empty());

        Room r1 = new Room(); r1.setId(1L); r1.setName("301/东区:机房A*?[1]超长机房名称测试一二三四五六七八九十A");
        Room r2 = new Room(); r2.setId(2L); r2.setName("301/东区:机房A*?[1]超长机房名称测试一二三四五六七八九十B");
        Seat s1 = new Seat(); s1.setId(11L); s1.setRoomId(1L); s1.setSeatNo(1);
        Seat s2 = new Seat(); s2.setId(12L); s2.setRoomId(2L); s2.setSeatNo(1);
        SeatAssignment sa1 = new SeatAssignment(); sa1.setId(21L); sa1.setSeatId(11L);
        SeatAssignment sa2 = new SeatAssignment(); sa2.setId(22L); sa2.setSeatId(12L);
        ContestAccount a1 = new ContestAccount(); a1.setId(1L); a1.setAccountType("contest"); a1.setUsername("C001"); a1.setPassword("p1"); a1.setSeatAssignmentId(21L);
        ContestAccount a2 = new ContestAccount(); a2.setId(2L); a2.setAccountType("contest"); a2.setUsername("C002"); a2.setPassword("p2"); a2.setSeatAssignmentId(22L);

        when(accounts.findByContestIdOrderByIdAsc(1L)).thenReturn(List.of(a1, a2));
        when(seatAssignments.findByContestId(1L)).thenReturn(List.of(sa1, sa2));
        when(seats.findAllById(any())).thenReturn(List.of(s1, s2));
        when(rooms.findAllById(any())).thenReturn(List.of(r1, r2));

        var svc = new ContestExportService(contests, accounts, seatAssignments, seats, rooms, regs, forms, new com.contesthelper.config.AppProperties());
        byte[] xlsx = svc.exportPrintTableExcel(1L, List.of("座位号", "账号", "密码"), null);
        assertTrue(xlsx.length > 0);
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertEquals(2, wb.getNumberOfSheets());
            assertNotEquals(wb.getSheetName(0), wb.getSheetName(1));
            assertTrue(wb.getSheetName(0).length() <= 31);
            assertTrue(wb.getSheetName(1).length() <= 31);
        }
    }

    @Test
    void buildContestJsonOmitsZeroFreezeDuration() {
        var svc = new DomjudgeContestService(mock(DomjudgeClient.class), mock(DomjudgeWebClientFactory.class),
                mock(ContestRepository.class), mock(OjConfigRepository.class));
        Contest c = new Contest();
        c.setName("零封榜"); c.setPrefix("Z"); c.setStartTime("2026-10-01T09:00:00+08:00");
        c.setDuration("5:00:00"); c.setFreezeDuration("0:00:00"); c.setPenaltyTime(0); c.setIsPublic(true);
        Map<String, Object> json = svc.buildContestJson(c, "contest");
        assertFalse(json.containsKey("scoreboard_freeze_duration"));
        assertEquals(0, json.get("penalty_time"));
    }

    @Test
    void computeExpectedGroupsIncludesDefaultWhenSomeRegistrationsAreUngrouped() {
        var forms = mock(RegistrationFormRepository.class);
        var regs = mock(RegistrationRepository.class);
        var accs = mock(ContestAccountRepository.class);
        var gm = mock(GroupRoomMappingRepository.class);

        Contest c = Contest.builder().id(1L).prefix("P").formId(10L).build();
        RegistrationForm form = new RegistrationForm();
        form.setSourceGroups(Map.of("东华", "正式组"));
        when(gm.findDistinctGroupNamesByContestId(1L)).thenReturn(List.of("正式组"));
        when(forms.findById(10L)).thenReturn(Optional.of(form));

        ContestAccount a1 = new ContestAccount(); a1.setRegistrationId(1L);
        ContestAccount a2 = new ContestAccount(); a2.setRegistrationId(2L);
        when(accs.findByContestId(1L)).thenReturn(List.of(a1, a2));
        Registration r1 = new Registration(); r1.setId(1L); r1.setSource("东华");
        Registration r2 = new Registration(); r2.setId(2L); r2.setSource("未分组来源");
        when(regs.findAllByIds(any())).thenReturn(List.of(r1, r2));

        var svc = new ContestPushService(mock(ContestRepository.class), mock(OjConfigRepository.class),
                forms, regs, accs, mock(ContestOjEntityRepository.class), gm,
                mock(DomjudgeClient.class), mock(DomjudgeWebClientFactory.class));
        Map<String, String> groups = svc.computeExpectedGroups(c);
        assertTrue(groups.containsValue("正式组"));
        assertTrue(groups.containsValue("__default__"));
    }

    @Test
    void ojScoreboardDomjudgeIgnoresInvalidRejudgementsAndPicksLatestValid() throws Exception {
        var client = mock(DomjudgeClient.class);
        List<Map<String, Object>> judgements = List.of(
                Map.of("id", "10", "submission_id", "s1", "judgement_type_id", "AC", "valid", true, "end_time", "2026-10-01T10:05:00+08:00"),
                Map.of("id", "9", "submission_id", "s1", "judgement_type_id", "WA", "valid", false, "end_time", "2026-10-01T10:06:00+08:00")
        );
        List<Map<String, Object>> submissions = List.of(
                Map.of("id", "s1", "team_id", "t1", "problem_id", "p1", "contest_time", "0:05:00")
        );
        when(client.getJson(any(), any(), any(), contains("/judgements"), anyInt())).thenReturn(judgements);
        when(client.getJson(any(), any(), any(), contains("/submissions"), anyInt())).thenReturn(submissions);

        var adapter = new OjScoreboardDomjudge(client);
        var runs = adapter.fetchSubmissions("http://dj", "u", "p", "c1");
        assertEquals(1, runs.size());
        assertEquals("AC", runs.get(0).judgementTypeId());
        assertEquals("correct", runs.get(0).status());
    }
}
