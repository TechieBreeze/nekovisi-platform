package com.contesthelper.service;

import com.contesthelper.repository.*;
import com.contesthelper.model.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ContestAccountSyncTest {
    ContestOjEntityRepository entities = mock(ContestOjEntityRepository.class);
    DomjudgeClient dj = mock(DomjudgeClient.class);
    DomjudgeWebClientFactory factory = mock(DomjudgeWebClientFactory.class);
    DomjudgeWebClient web = mock(DomjudgeWebClient.class);
    ContestPushService service = new ContestPushService(mock(ContestRepository.class), mock(OjConfigRepository.class),
            mock(RegistrationFormRepository.class), mock(RegistrationRepository.class), mock(ContestAccountRepository.class),
            entities, mock(GroupRoomMappingRepository.class), dj, factory);

    Map<String, Object> task() {
        var task = new HashMap<String, Object>();
        task.put("contest_id", 1L);task.put("team_id", "C001");task.put("name", "School-Alice Updated");
        task.put("password", "unchanged");task.put("config_id", 2L);task.put("remote_team_id", 7);task.put("remote_user_id", 42);
        task.put("owned_team", true);task.put("owned_user", true);
        return task;
    }

    Map<?, ?> sync(Map<String, Object> task) throws Exception {
        when(factory.get(any(), any(), any(), any())).thenReturn(web);
        var originalTeam = LifecycleRegressionTest.response(200, "{\"teamid\":7,\"label\":\"42\",\"location\":{\"description\":\"Room A\"},\"public_description\":\"Coach\"}");
        when(dj.getRaw(any(), any(), any(), eq("/api/v4/teams/C001"), anyInt()))
                .thenReturn(originalTeam);
        return org.springframework.test.util.ReflectionTestUtils.invokeMethod(service, "pushOne", "https://fixture.invalid", "u", "p", task);
    }

    @Test void updatesOwnedIdentityWithoutDeletingOrResettingPassword() throws Exception {
        var response = LifecycleRegressionTest.response(201, "C001");
        when(dj.postFormRaw(any(), any(), any(), eq("/api/v4/teams"), any(), anyInt())).thenReturn(response);
        when(web.updateUserPresentation(42, "School-Alice Updated", 7)).thenReturn(Map.of("ok", true));
        assertEquals(true, sync(task()).get("ok"));
        verify(web).updateUserPresentation(42, "School-Alice Updated", 7);
        verify(dj, never()).postFormRaw(any(), any(), any(), eq("/api/v4/users"), any(), anyInt());
        verify(web, never()).deleteTeam(anyInt());verify(web, never()).deleteUser(anyInt());
        verify(dj).postFormRaw(any(), any(), any(), eq("/api/v4/teams"), argThat(data ->
                "42".equals(data.get("label")) && "Room A".equals(data.get("location[description]"))
                        && "Coach".equals(data.get("public_description"))), anyInt());
    }

    @Test void unknownExistingUserStopsBeforeUpdatingTeam() throws Exception {
        var task = task();task.put("owned_user", false);
        assertEquals(false, sync(task).get("ok"));
        verify(dj, never()).postFormRaw(any(), any(), any(), any(), any(), anyInt());
        verifyNoInteractions(web);
    }

    @Test void partialTeamSuccessCanResumeByCreatingOnlyMissingUser() throws Exception {
        var task = task();task.remove("remote_user_id");
        var response = LifecycleRegressionTest.response(201, "created");
        when(dj.postFormRaw(any(), any(), any(), any(), any(), anyInt())).thenReturn(response);
        assertEquals(true, sync(task).get("ok"));
        verify(dj).postFormRaw(any(), any(), any(), eq("/api/v4/users"), any(), anyInt());
        verify(web, never()).deleteTeam(anyInt());verify(web, never()).deleteUser(anyInt());
    }
}
