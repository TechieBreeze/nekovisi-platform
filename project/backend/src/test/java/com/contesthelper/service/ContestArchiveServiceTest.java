package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.repository.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

class ContestArchiveServiceTest {
    @TempDir Path root;
    ContestRepository contests = mock(ContestRepository.class);
    ScoreboardService scoreboard = mock(ScoreboardService.class);
    EventFeedService feeds = mock(EventFeedService.class);
    ContestArchiveService service;
    Contest contest;

    @BeforeEach void setup() {
        contest = LifecycleRegressionTest.contest();
        contest.setStatus("archiving");
        when(contests.findById(1L)).thenReturn(Optional.of(contest));
        var props = new AppProperties(); props.setDataDir(root.toString());
        var mapper = new ObjectMapper().findAndRegisterModules();
        service = new ContestArchiveService(contests, mock(RegistrationFormRepository.class), mock(RegistrationRepository.class),
                mock(ContestAccountRepository.class), mock(SeatAssignmentRepository.class), mock(ContestRoomRepository.class),
                mock(RoomRepository.class), mock(SeatRepository.class), mock(GroupRoomMappingRepository.class),
                scoreboard, feeds, new RollcallDataAssembler(mapper), props, mapper);
    }

    @Test void localArchiveIsImmutableAndCorruptionIsRejected() throws Exception {
        contest.setOjContestId(null);
        service.ensureArchive(1L);
        Path file = root.resolve("1/archive/final.json");
        byte[] first = Files.readAllBytes(file);
        contest.setStatus("finished");
        service.ensureArchive(1L);
        assertArrayEquals(first, Files.readAllBytes(file));
        assertEquals(1, service.read(1L).get("version"));
        Files.writeString(file, "{\"json\":\"{}\",\"sha256\":\"bad\"}");
        assertThrows(IllegalStateException.class, () -> service.ensureArchive(1L));
    }

    @Test void unfinalizedOjCannotProduceAnArchive() {
        when(feeds.renderEventFeed(eq(1L), any())).thenReturn(Map.of("finalized_snapshot", false));
        assertThrows(ApiException.class, () -> service.ensureArchive(1L));
        assertFalse(Files.exists(root.resolve("1/archive/final.json")));
    }

    @Test void inconsistentScoresAbortArchival() {
        var raw = new OjScoreboardBase.RawScoreboardData(List.of(new OjScoreboardBase.ScoreboardRow(1,"X",2,250,List.of())), Map.of(), List.of(), null, "");
        when(scoreboard.fetchScoreboardFromOj(1L, false)).thenReturn(raw);
        when(feeds.renderEventFeed(1L, raw)).thenReturn(Map.of("finalized_snapshot", true, "content", feed()));
        when(scoreboard.calculateMedals(any(),any())).thenAnswer(i -> MedalPolicy.calculate(i.getArgument(0), i.getArgument(1)));
        assertThrows(ApiException.class, () -> service.ensureArchive(1L));
        assertFalse(Files.exists(root.resolve("1/archive/final.json")));
    }

    @Test void archiveReplaysOfflineAfterOjWasDeleted() {
        var raw = new OjScoreboardBase.RawScoreboardData(List.of(new OjScoreboardBase.ScoreboardRow(1,"X",1,250,List.of())), Map.of(), List.of(), null, "");
        when(scoreboard.fetchScoreboardFromOj(1L, false)).thenReturn(raw);
        when(feeds.renderEventFeed(1L, raw)).thenReturn(Map.of("finalized_snapshot", true, "content", feed()));
        when(scoreboard.calculateMedals(any(),any())).thenAnswer(i -> MedalPolicy.calculate(i.getArgument(0), i.getArgument(1)));
        service.ensureArchive(1L);
        contest.setOjContestId(null);
        clearInvocations(feeds,scoreboard);
        service.ensureArchive(1L);
        assertNotNull(service.read(1L).get("rollcall"));
        verifyNoInteractions(feeds,scoreboard);
    }

    static String feed() {
        return """
            {"type":"contest","data":{"name":"Audit","duration":"5:00:00","penalty_time":20}}
            {"type":"state","data":{"started":"2020-01-01T09:00:00+08:00","frozen":"2020-01-01T13:00:00+08:00","ended":"2020-01-01T14:00:00+08:00"}}
            {"type":"problems","id":"A","data":{"label":"A","ordinal":1}}
            {"type":"teams","id":"X","data":{"name":"X"}}
            {"type":"submissions","id":"s1","data":{"team_id":"X","problem_id":"A","contest_time":"4:10:00"}}
            {"type":"judgements","id":"j1","data":{"submission_id":"s1","judgement_type_id":"AC"}}
            """;
    }
}
