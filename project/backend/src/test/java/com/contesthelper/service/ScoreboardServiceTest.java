package com.contesthelper.service;

import com.contesthelper.repository.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * ScoreboardService 纯函数单测 — 覆盖榜单时间解析与奖牌计算逻辑。
 */
class ScoreboardServiceTest {

    private final ScoreboardService service = new ScoreboardService(
            mock(ContestRepository.class), mock(OjConfigRepository.class),
            mock(ContestAccountRepository.class), mock(RegistrationRepository.class),
            mock(RegistrationFormRepository.class), mock(GroupRoomMappingRepository.class),
            mock(SeatAssignmentRepository.class), mock(SeatRepository.class),
            mock(OjScoreboardFactory.class));

    // ==================== parseDurationToSeconds ====================

    @Test
    void durationFullHHMMSS() {
        assertEquals(18000, ScoreboardService.parseDurationToSeconds("5:00:00"));
        assertEquals(5400, ScoreboardService.parseDurationToSeconds("1:30:00"));
        assertEquals(30, ScoreboardService.parseDurationToSeconds("0:00:30"));
    }

    @Test
    void durationTwoPartsTreatedAsHHMM() {
        // 两段按 "H:MM" 解析（如 "45:00" = 45 小时）
        assertEquals(162000, ScoreboardService.parseDurationToSeconds("45:00"));
    }

    @Test
    void durationNullOrBlankReturnsDefault() {
        assertEquals(18000, ScoreboardService.parseDurationToSeconds(null));
        assertEquals(18000, ScoreboardService.parseDurationToSeconds("  "));
    }

    // ==================== parseContestTimeToSeconds ====================

    @Test
    void contestTimeParsesHoursMinutesSeconds() {
        assertEquals(3600, ScoreboardService.parseContestTimeToSeconds("1:00:00"));
        assertEquals(630, ScoreboardService.parseContestTimeToSeconds("0:10:30"));
    }

    @Test
    void contestTimeWithMillisTruncated() {
        // "H:MM:SS.xxx" — 毫秒部分被截断
        assertEquals(63, ScoreboardService.parseContestTimeToSeconds("0:01:03.999"));
    }

    @Test
    void contestTimeBlankOrMalformedReturnsZero() {
        assertEquals(0, ScoreboardService.parseContestTimeToSeconds(null));
        assertEquals(0, ScoreboardService.parseContestTimeToSeconds(""));
        assertEquals(0, ScoreboardService.parseContestTimeToSeconds("10:00"));
    }

    // ==================== calculateMedals (percent) ====================

    private Map<String, Object> row(int rank, int solved) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rank", rank);
        r.put("num_solved", solved);
        return r;
    }

    @Test
    void medalsPercentModeAssignsByRank() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            rows.add(row(i, 10 - i + 1));
        }
        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("mode", "percent");
        cfg.put("gold", 10);
        cfg.put("silver", 20);
        cfg.put("bronze", 30);

        List<Map<String, Object>> out = service.calculateMedals(rows, cfg);
        assertEquals("gold", out.get(0).get("medal"));   // 前10% → 第1名
        assertEquals("silver", out.get(1).get("medal")); // 前20% → 第2名
        assertEquals("silver", out.get(2).get("medal")); // 前30% → 第3名
        assertNull(out.get(9).get("medal"));             // 第10名无牌
    }

    @Test
    void medalsDoesNotMutateInputRows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row(1, 5));
        List<Map<String, Object>> out = service.calculateMedals(rows, Map.of("mode", "count", "gold", 1));
        assertFalse(rows.get(0).containsKey("medal"), "输入行不应被修改");
        assertTrue(out.get(0).containsKey("medal"));
    }

    @Test
    void medalsZeroSolvedRowsGetNoMedal() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row(1, 3)); // 唯一解题队伍 → gold
        rows.add(row(2, 0)); // 未解题 → 无牌
        Map<String, Object> cfg = Map.of("mode", "count", "gold", 5);
        List<Map<String, Object>> out = service.calculateMedals(rows, cfg);
        assertEquals("gold", out.get(0).get("medal"));
        assertNull(out.get(1).get("medal"));
    }

    @Test
    void medalsRankZeroGetsNoMedal() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(row(0, 3));
        List<Map<String, Object>> out = service.calculateMedals(rows, Map.of("mode", "count", "gold", 5));
        assertNull(out.get(0).get("medal"));
    }

    @Test
    void medalsCountModeCapsAtCount() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            rows.add(row(i, 6 - i));
        }
        Map<String, Object> cfg = Map.of("mode", "count", "gold", 2, "silver", 4, "bronze", 5);
        List<Map<String, Object>> out = service.calculateMedals(rows, cfg);
        assertEquals("gold", out.get(0).get("medal"));
        assertEquals("gold", out.get(1).get("medal"));
        assertEquals("silver", out.get(2).get("medal"));
        assertEquals("silver", out.get(3).get("medal"));
        assertEquals("silver", out.get(4).get("medal"));
    }

    @Test
    void medalsDefaultConfigAppliesWhenNull() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            rows.add(row(i, 11 - i));
        }
        List<Map<String, Object>> out = service.calculateMedals(rows, null);
        // 默认 percent 10/20/30，10 人 → 金1 银2 铜3
        assertEquals("gold", out.get(0).get("medal"));
        assertEquals("silver", out.get(1).get("medal"));
        assertEquals("silver", out.get(2).get("medal"));
        assertEquals("bronze", out.get(3).get("medal"));
    }

    @Test
    void medalsEmptyRows() {
        List<Map<String, Object>> out = service.calculateMedals(new ArrayList<>(), null);
        assertTrue(out.isEmpty());
    }
}
