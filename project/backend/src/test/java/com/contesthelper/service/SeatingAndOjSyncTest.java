package com.contesthelper.service;

import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 不规则分段排座 + DOMjudge 队伍座位 location 维护 + 比赛状态派生单测。
 */
class SeatingAndOjSyncTest {

    @Test
    void pushOneWritesLocalAssignedSeatLocationToDomjudge() throws Exception {
        ContestOjEntityRepository entities = mock(ContestOjEntityRepository.class);
        DomjudgeClient dj = mock(DomjudgeClient.class);
        DomjudgeWebClientFactory factory = mock(DomjudgeWebClientFactory.class);
        DomjudgeWebClient web = mock(DomjudgeWebClient.class);
        when(factory.get(any(), any(), any(), any())).thenReturn(web);

        ContestPushService service = new ContestPushService(
                mock(ContestRepository.class), mock(OjConfigRepository.class),
                mock(RegistrationFormRepository.class), mock(RegistrationRepository.class),
                mock(ContestAccountRepository.class), entities,
                mock(GroupRoomMappingRepository.class), dj, factory,
                mock(SeatAssignmentRepository.class), mock(SeatRepository.class), mock(RoomRepository.class));

        Map<String, Object> task = new HashMap<>();
        task.put("contest_id", 1L);
        task.put("team_id", "EC001");
        task.put("name", "东华大学-锦绣松江");
        task.put("org_id", "EC东华大学");
        task.put("group_id", "EC-contest-regular");
        task.put("location", "图文信息中心 301 #12");
        task.put("password", "secret1234");
        task.put("config_id", 2L);
        task.put("remote_team_id", 9);
        task.put("remote_user_id", 45);
        task.put("owned_team", true);
        task.put("owned_user", true);

        var existingTeamResp = LifecycleRegressionTest.response(200,
                "{\"teamid\":9,\"location\":{\"description\":\"Old Room #1\"}}");
        var postTeamResp = LifecycleRegressionTest.response(200, "EC001");
        when(dj.getRaw(any(), any(), any(), eq("/api/v4/teams/EC001"), anyInt())).thenReturn(existingTeamResp);
        when(dj.postFormRaw(any(), any(), any(), eq("/api/v4/teams"), any(), anyInt())).thenReturn(postTeamResp);
        when(web.updateUserPresentation(45, "东华大学-锦绣松江", 9)).thenReturn(Map.of("ok", true));

        Map<?, ?> res = org.springframework.test.util.ReflectionTestUtils.invokeMethod(
                service, "pushOne", "https://dj.invalid", "admin", "pwd", task);
        assertEquals(true, res.get("ok"));
        verify(dj).postFormRaw(any(), any(), any(), eq("/api/v4/teams"),
                argThat(data -> "图文信息中心 301 #12".equals(data.get("location[description]"))), anyInt());
    }

    @Test
    void verifyPushDetectsTeamLocationMismatch() throws Exception {
        ContestRepository contestRepo = mock(ContestRepository.class);
        OjConfigRepository ojRepo = mock(OjConfigRepository.class);
        RegistrationFormRepository formRepo = mock(RegistrationFormRepository.class);
        RegistrationRepository regRepo = mock(RegistrationRepository.class);
        ContestAccountRepository accRepo = mock(ContestAccountRepository.class);
        ContestOjEntityRepository entityRepo = mock(ContestOjEntityRepository.class);
        ContestPushService pushSvc = mock(ContestPushService.class);
        DomjudgeClient dj = mock(DomjudgeClient.class);
        DomjudgeWebClientFactory factory = mock(DomjudgeWebClientFactory.class);
        SeatAssignmentRepository saRepo = mock(SeatAssignmentRepository.class);
        SeatRepository seatRepo = mock(SeatRepository.class);
        RoomRepository roomRepo = mock(RoomRepository.class);

        Contest c = new Contest();
        c.setId(1L); c.setPrefix("ec"); c.setOjConfigId(10L); c.setFormId(20L);
        when(contestRepo.findById(1L)).thenReturn(Optional.of(c));

        OjConfig oj = new OjConfig();
        oj.setId(10L); oj.setBaseUrl("http://dj.invalid"); oj.setUsername("admin"); oj.setPassword("pw");
        when(ojRepo.findById(10L)).thenReturn(Optional.of(oj));

        ContestAccount acc = ContestAccount.builder()
                .id(100L).contestId(1L).username("ec001").displayName("东华大学-锦绣松江")
                .accountType("contest").pushStatus("pushed").seatAssignmentId(500L).build();
        when(accRepo.findByContestIdAndPushStatusAndAccountType(1L, "pushed", "contest")).thenReturn(List.of(acc));
        when(accRepo.findUsernamesByContestId(1L)).thenReturn(List.of("ec001"));
        when(entityRepo.findByContestIdAndEntityType(1L, "group")).thenReturn(List.of());
        when(pushSvc.computeExpectedOrgs(any(), any())).thenReturn(Map.of());

        SeatAssignment sa = SeatAssignment.builder().id(500L).contestId(1L).seatId(600L).build();
        when(saRepo.findAllById(Set.of(500L))).thenReturn(List.of(sa));
        Seat seat = Seat.builder().id(600L).roomId(700L).x(2).y(1).seatNo(15).label("B1").build();
        when(seatRepo.findAllById(Set.of(600L))).thenReturn(List.of(seat));
        Room room = new Room(); room.setId(700L); room.setName("图文 301");
        when(roomRepo.findAllById(Set.of(700L))).thenReturn(List.of(room));

        var teamsResp = LifecycleRegressionTest.response(200,
                "[{\"id\":\"ec001\",\"teamid\":1,\"name\":\"东华大学-锦绣松江\",\"location\":{\"description\":\"图文 301 #3\"}}]");
        var usersResp = LifecycleRegressionTest.response(200,
                "[{\"userid\":1,\"username\":\"ec001\",\"name\":\"东华大学-锦绣松江\",\"team_id\":\"ec001\"}]");
        var orgsResp = LifecycleRegressionTest.response(200, "[]");
        when(dj.getRaw(any(), any(), any(), eq("/api/v4/teams"), anyInt())).thenReturn(teamsResp);
        when(dj.getRaw(any(), any(), any(), eq("/api/v4/users"), anyInt())).thenReturn(usersResp);
        when(dj.getRaw(any(), any(), any(), eq("/api/v4/organizations"), anyInt())).thenReturn(orgsResp);

        PushVerifyService verifySvc = new PushVerifyService(
                contestRepo, ojRepo, formRepo, regRepo, accRepo, entityRepo, pushSvc, dj, factory,
                saRepo, seatRepo, roomRepo);
        Map<String, Object> result = verifySvc.verifyPushStatus(1L, "contest");
        assertEquals(0, result.get("consistent"));
        List<?> issues = (List<?>) result.get("issues");
        assertEquals(1, issues.size());
        assertTrue(String.valueOf(((Map<?, ?>) issues.get(0)).get("issue")).contains("图文 301 #15"));
    }

    @Test
    void deriveRecommendedStatusMapsDomjudgeStateAccurately() {
        assertEquals("preparing", DomjudgeContestService.deriveRecommendedStatus(Map.of()));
        assertEquals("running", DomjudgeContestService.deriveRecommendedStatus(
                Map.of("started", "2026-05-16T09:00:00+08:00")));
        assertEquals("running", DomjudgeContestService.deriveRecommendedStatus(
                Map.of("started", "2026-05-16T09:00:00+08:00", "frozen", "2026-05-16T13:00:00+08:00")));
        assertEquals("finished", DomjudgeContestService.deriveRecommendedStatus(
                Map.of("started", "2026-05-16T09:00:00+08:00", "ended", "2026-05-16T14:00:00+08:00")));
    }
}
