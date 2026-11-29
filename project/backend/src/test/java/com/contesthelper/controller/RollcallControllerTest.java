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
}
