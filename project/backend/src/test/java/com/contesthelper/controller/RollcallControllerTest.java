package com.contesthelper.controller;

import com.contesthelper.model.Contest;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RollcallControllerTest {
    @TempDir Path temp;

    @Test
    @SuppressWarnings("unchecked")
    void cachedSnapshotIncludesConfiguredMedalsForTheFinalOrder() throws Exception {
        ContestRepository contests = mock(ContestRepository.class);
        Contest contest = new Contest();
        contest.setName("Configured");
        contest.setMedalConfig(Map.of("mode", "count", "gold", 0, "silver", 0, "bronze", 1));
        when(contests.findById(1L)).thenReturn(Optional.of(contest));
        ScoreboardCacheService cache = mock(ScoreboardCacheService.class);
        when(cache.getCacheDir(1L)).thenReturn(temp);
        String feed = """
                {"type":"contest","data":{"name":"Configured","duration":"5:00:00"}}
                {"type":"state","data":{"started":"2026-10-25T10:00:00+08:00","frozen":"2026-10-25T14:00:00+08:00","ended":"2026-10-25T15:00:00+08:00"}}
                {"type":"problems","id":"A","data":{"label":"A","ordinal":1}}
                {"type":"teams","id":"X","data":{"name":"X"}}
                {"type":"teams","id":"Y","data":{"name":"Y"}}
                {"type":"submissions","id":"s1","data":{"team_id":"Y","problem_id":"A","contest_time":"4:10:00"}}
                {"type":"judgements","id":"j1","data":{"submission_id":"s1","judgement_type_id":"AC"}}
                """;
        Files.writeString(temp.resolve(ScoreboardCacheService.LAST_GOOD_EVENT_FEED), feed);
        ScoreboardService scoreboard = mock(ScoreboardService.class, CALLS_REAL_METHODS);
        RollcallSlotService slots = mock(RollcallSlotService.class);
        RollcallController controller = new RollcallController(contests, scoreboard, mock(EventFeedService.class),
                cache, new RollcallDataAssembler(new ObjectMapper()), slots, mock(ContestArchiveService.class));
        controller.snapshotFromCache(1L, 1, "last_good", false);
        var data = org.mockito.ArgumentCaptor.forClass(Map.class);
        verify(slots).writeSlot(eq(1), eq(1L), eq("Configured"), data.capture(), eq(false), eq(true), eq(1));
        assertEquals("rollboard/1", data.getValue().get("schema"));
        Map<String, Object> meta = (Map<String, Object>) data.getValue().get("meta");
        Map<String, Object> medalsByTeam = (Map<String, Object>) meta.get("medalsByTeam");
        assertNotNull(medalsByTeam);
        assertEquals("bronze", medalsByTeam.get("Y"));
        assertNull(medalsByTeam.get("X"));
        Map<String, Object> medalsSummary = (Map<String, Object>) meta.get("medals");
        assertEquals(0, medalsSummary.get("gold"));
        assertEquals(0, medalsSummary.get("silver"));
        assertEquals(1, medalsSummary.get("bronze"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void liveSnapshotReusesSingleOjFetchAndMergesEventFeedWarnings() {
        ContestRepository contests = mock(ContestRepository.class);
        Contest contest = new Contest();
        contest.setId(2L);
        contest.setName("LiveContest");
        contest.setStatus("running");
        when(contests.findById(2L)).thenReturn(Optional.of(contest));

        OjScoreboardBase.RawScoreboardData raw = new OjScoreboardBase.RawScoreboardData(
                java.util.List.of(),
                Map.of("X", new OjScoreboardBase.ScoreboardTeam("X", "X", "X", "Org")),
                java.util.List.of(new OjScoreboardBase.ScoreboardProblem("A", "A", "A")),
                new OjScoreboardBase.ScoreboardState(
                        "2026-10-25T10:00:00+08:00", "2026-10-25T14:00:00+08:00", "2026-10-25T15:00:00+08:00", null, null),
                "5:00:00");
        ScoreboardService scoreboard = mock(ScoreboardService.class);
        when(scoreboard.fetchScoreboardFromOj(2L, false)).thenReturn(raw);
        when(scoreboard.buildScoreboardData(2L, false, raw)).thenReturn(Map.of("rows", java.util.List.of()));
        when(scoreboard.calculateMedals(anyList(), any())).thenReturn(java.util.List.of());

        String feed = """
                {"type":"contest","data":{"name":"LiveContest","duration":"5:00:00"}}
                {"type":"state","data":{"started":"2026-10-25T10:00:00+08:00","frozen":"2026-10-25T14:00:00+08:00","ended":"2026-10-25T15:00:00+08:00"}}
                {"type":"problems","id":"A","data":{"label":"A","ordinal":1}}
                {"type":"teams","id":"X","data":{"name":"X"}}
                {"type":"submissions","id":"s1","data":{"team_id":"X","problem_id":"A","contest_time":"4:10:00"}}
                {"type":"judgements","id":"j1","data":{"submission_id":"s1","judgement_type_id":"AC"}}
                """;
        EventFeedService eventFeed = mock(EventFeedService.class);
        when(eventFeed.renderEventFeed(2L, raw, true)).thenReturn(Map.of(
                "content", feed,
                "warnings", java.util.List.of("已自动忽略 2 条赛后迟交（too-late）提交")
        ));

        ScoreboardCacheService cache = mock(ScoreboardCacheService.class);
        RollcallSlotService slots = mock(RollcallSlotService.class);
        RollcallController controller = new RollcallController(contests, scoreboard, eventFeed,
                cache, new RollcallDataAssembler(new ObjectMapper()), slots, mock(ContestArchiveService.class));

        Map<String, Object> out = controller.snapshot(2L, 1, false, true);

        verify(scoreboard, times(1)).fetchScoreboardFromOj(2L, false);
        verify(eventFeed, times(1)).renderEventFeed(2L, raw, true);
        java.util.List<String> warnings = (java.util.List<String>) out.get("warnings");
        assertTrue(warnings.contains("已自动忽略 2 条赛后迟交（too-late）提交"));
    }
}
