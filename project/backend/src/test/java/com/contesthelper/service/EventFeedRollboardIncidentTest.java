package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.model.Contest;
import com.contesthelper.model.OjConfig;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 滚榜数据拉取事故回归测试：
 * 覆盖「比赛结束附近大量提交（含 too-late / 赛前测试 / 隐藏队未判提交）+ 赛后未手动 Finalize / 本地时间未同步」场景。
 */
class EventFeedRollboardIncidentTest {

    @Test
    @DisplayName("DOMjudge 赛后迟交（too-late）、赛前负时间、隐藏队未判提交不阻断正式拉取")
    void ignoresTooLatePreContestAndHiddenPendingSubmissions() {
        Contest contest = endedContest(null, "5:00:00", "1:00:00");
        OjConfig oj = ojConfig();

        OjScoreboardBase.OjScoreboardAdapter adapter = mock(OjScoreboardBase.OjScoreboardAdapter.class);
        Map<String, OjScoreboardBase.ScoreboardTeam> teams = new LinkedHashMap<>();
        teams.put("t1", new OjScoreboardBase.ScoreboardTeam("t1", "Team 1", "Team 1", "Org", false, List.of()));
        teams.put("jury", new OjScoreboardBase.ScoreboardTeam("jury", "Jury", "Jury", "Org", true, List.of()));
        List<OjScoreboardBase.ScoreboardProblem> probs = List.of(
                new OjScoreboardBase.ScoreboardProblem("pA", "A", "Problem A", "#ff0000"));
        OjScoreboardBase.RawScoreboardData raw = new OjScoreboardBase.RawScoreboardData(
                List.of(), teams, probs,
                new OjScoreboardBase.ScoreboardState(
                        "2026-10-04T10:00:00+08:00",
                        "2026-10-04T14:00:00+08:00",
                        "2026-10-04T15:00:00+08:00",
                        null,
                        null),
                "5:00:00");

        when(adapter.fetchSubmissions(any(), any(), any(), any())).thenReturn(List.of(
                // 赛前测试未判提交（负相对时间）
                new OjScoreboardBase.SubmissionRun("t1", "pA", "-0:05:10.000", "pending", "sub-pre", null, null),
                // 隐藏裁判队未判提交
                new OjScoreboardBase.SubmissionRun("jury", "pA", "1:00:00.000", "pending", "sub-jury", null, null),
                // 不在队伍列表中的未判提交
                new OjScoreboardBase.SubmissionRun("ghost", "pA", "1:10:00.000", "pending", "sub-ghost", null, null),
                // 正常赛内冻结前提交
                new OjScoreboardBase.SubmissionRun("t1", "pA", "0:30:00.000", "incorrect", "sub-1", "WA", "j-1"),
                // 正常赛内冻结期压哨提交
                new OjScoreboardBase.SubmissionRun("t1", "pA", "4:59:59.500", "correct", "sub-2", "AC", "j-2"),
                // DOMjudge admin 视角可见的 too-late 提交（/judgements 永远不返回其判定 → status=pending）
                new OjScoreboardBase.SubmissionRun("t1", "pA", "5:00:00.000", "pending", "sub-late-exact", null, null),
                new OjScoreboardBase.SubmissionRun("t1", "pA", "5:00:01.250", "pending", "sub-late-over", null, null)
        ));
        when(adapter.fetchOrganizations(any(), any(), any(), any())).thenReturn(List.of());
        when(adapter.fetchJudgementTypes(any(), any(), any(), any())).thenReturn(OjScoreboardBase.DEFAULT_JUDGEMENT_TYPES);
        // OJ 已结束但未手动 Finalize，且本地 contest.startTime 为 null
        when(adapter.fetchState(any(), any(), any(), any())).thenReturn(Map.of(
                "started", "2026-10-04T10:00:00+08:00",
                "frozen", "2026-10-04T14:00:00+08:00",
                "ended", "2026-10-04T15:00:00+08:00"));

        EventFeedService svc = serviceWith(contest, oj, adapter);
        EventFeedService.RenderResult res = svc.renderEventFeed(1L, false, null, null, null, null, raw);

        assertFalse(res.finalizedSnapshot());
        assertEquals("oj_ended_unfinalized", res.finalizedSource());
        assertEquals(0, res.discardedUnjudgedCount());
        assertEquals(1, res.hiddenForResolveCount());
        assertTrue(res.content().contains("\"id\":\"sub-1\""));
        assertTrue(res.content().contains("\"id\":\"sub-2\""));
        assertFalse(res.content().contains("sub-late-exact"));
        assertFalse(res.content().contains("sub-late-over"));
        assertFalse(res.content().contains("sub-pre"));
        assertFalse(res.content().contains("sub-jury"));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("too-late")));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("赛前测试")));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("隐藏队伍")));
        assertTrue(res.warnings().stream().anyMatch(w -> w.contains("Finalize")));

        // 产出的 event feed 可被 RollcallDataAssembler 无错组装且有 1 条待揭晓
        RollcallDataAssembler assembler = new RollcallDataAssembler(new ObjectMapper());
        RollcallDataAssembler.AssembleResult assembled = assembler.assemble(res.content(), "Incident");
        assertTrue(assembled.freezeEnabled());
        assertEquals(1, assembled.pendingCount());
    }

    @Test
    @DisplayName("赛内可见队伍仍有未判提交：默认严格报错，allowPending=true 时应急跳过并告警")
    void genuineInContestPendingBlocksByDefaultAndSkipsWhenAllowed() {
        Contest contest = endedContest("2026-10-04T10:00:00+08:00", "5:00:00", "1:00:00");
        OjConfig oj = ojConfig();
        OjScoreboardBase.OjScoreboardAdapter adapter = mock(OjScoreboardBase.OjScoreboardAdapter.class);
        Map<String, OjScoreboardBase.ScoreboardTeam> teams = Map.of(
                "t1", new OjScoreboardBase.ScoreboardTeam("t1", "Team 1", "Team 1", "Org", false, List.of()));
        List<OjScoreboardBase.ScoreboardProblem> probs = List.of(
                new OjScoreboardBase.ScoreboardProblem("pA", "A", "Problem A", "#ff0000"));
        OjScoreboardBase.RawScoreboardData raw = new OjScoreboardBase.RawScoreboardData(
                List.of(), teams, probs,
                new OjScoreboardBase.ScoreboardState(
                        "2026-10-04T10:00:00+08:00", "2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00", null, null),
                "5:00:00");

        when(adapter.fetchSubmissions(any(), any(), any(), any())).thenReturn(List.of(
                new OjScoreboardBase.SubmissionRun("t1", "pA", "4:50:00.000", "correct", "sub-ok", "AC", "j-ok"),
                new OjScoreboardBase.SubmissionRun("t1", "pA", "4:59:50.000", "pending", "sub-still-judging", null, null)));
        when(adapter.fetchOrganizations(any(), any(), any(), any())).thenReturn(List.of());
        when(adapter.fetchJudgementTypes(any(), any(), any(), any())).thenReturn(OjScoreboardBase.DEFAULT_JUDGEMENT_TYPES);
        when(adapter.fetchState(any(), any(), any(), any())).thenReturn(Map.of(
                "started", "2026-10-04T10:00:00+08:00",
                "frozen", "2026-10-04T14:00:00+08:00",
                "ended", "2026-10-04T15:00:00+08:00"));

        EventFeedService svc = serviceWith(contest, oj, adapter);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> svc.renderEventFeed(1L, false, null, null, null, null, raw, false));
        assertTrue(ex.getMessage().contains("1 个赛内有效提交尚未判题完成"));

        EventFeedService.RenderResult emergency = svc.renderEventFeed(1L, false, null, null, null, null, raw, true);
        assertEquals(1, emergency.discardedUnjudgedCount());
        assertTrue(emergency.content().contains("\"id\":\"sub-ok\""));
        assertFalse(emergency.content().contains("sub-still-judging"));
        assertTrue(emergency.warnings().stream().anyMatch(w -> w.contains("应急模式")));
    }

    @Test
    @DisplayName("负相对时间规范化与解析保持负值，不误判为赛内正时间")
    void negativeReltimePreservesSign() {
        assertEquals("-0:05:10.000", EventFeedService.normalizeReltime("-0:05:10"));
        assertEquals("-1:02:03.400", EventFeedService.normalizeReltime("-1:02:03.4"));
        assertEquals(Duration.ofSeconds(-310), EventFeedService.parseReltimeToDuration("-0:05:10.000"));
        assertEquals(Duration.ofSeconds(-3723).minusMillis(400), EventFeedService.parseReltimeToDuration("-1:02:03.4"));
        assertEquals("0:00:00.000", EventFeedService.normalizeReltime("-0:00:00.000"));
    }

    @Test
    @DisplayName("OjScoreboardDomjudge 先拉 submissions 再拉 judgements，避免请求间隙误判 pending")
    void domjudgeFetchesSubmissionsBeforeJudgementsWithExtendedTimeout() throws Exception {
        DomjudgeClient client = mock(DomjudgeClient.class);
        when(client.getJson(anyString(), anyString(), anyString(), contains("/submissions"), eq(90)))
                .thenReturn(List.of(Map.of("id", "10", "team_id", "t1", "problem_id", "p1", "contest_time", "4:59:58.000")));
        when(client.getJson(anyString(), anyString(), anyString(), contains("/judgements"), eq(90)))
                .thenReturn(List.of(Map.of("id", "20", "submission_id", "10", "judgement_type_id", "AC", "valid", true)));

        OjScoreboardDomjudge adapter = new OjScoreboardDomjudge(client);
        List<OjScoreboardBase.SubmissionRun> runs = adapter.fetchSubmissions("http://oj", "admin", "pw", "c1");

        assertEquals(1, runs.size());
        assertEquals("correct", runs.get(0).status());

        InOrder order = inOrder(client);
        order.verify(client).getJson(anyString(), anyString(), anyString(), contains("/submissions"), eq(90));
        order.verify(client).getJson(anyString(), anyString(), anyString(), contains("/judgements"), eq(90));
    }

    @Test
    @DisplayName("RollcallDataAssembler 正确过滤赛前负时间与结束边界的 pending 提交")
    void assemblerIgnoresNegativeAndBoundaryPendingSubmissions() {
        RollcallDataAssembler assembler = new RollcallDataAssembler(new ObjectMapper());
        String ndjson = String.join("\n",
                "{\"type\":\"contest\",\"id\":null,\"op\":\"create\",\"data\":{\"id\":\"c1\",\"name\":\"X\",\"duration\":\"5:00:00\",\"scoreboard_freeze_duration\":\"1:00:00\",\"penalty_time\":20}}",
                "{\"type\":\"state\",\"id\":null,\"op\":\"create\",\"data\":{\"started\":\"2026-10-04T10:00:00+08:00\",\"frozen\":\"2026-10-04T14:00:00+08:00\",\"ended\":\"2026-10-04T15:00:00+08:00\",\"finalized\":null}}",
                "{\"type\":\"problems\",\"id\":\"A\",\"op\":\"create\",\"data\":{\"id\":\"A\",\"label\":\"A\",\"name\":\"A\",\"ordinal\":1}}",
                "{\"type\":\"teams\",\"id\":\"T1\",\"op\":\"create\",\"data\":{\"id\":\"T1\",\"name\":\"T1\",\"display_name\":\"T1\"}}",
                "{\"type\":\"submissions\",\"id\":\"s-pre\",\"op\":\"create\",\"data\":{\"id\":\"s-pre\",\"team_id\":\"T1\",\"problem_id\":\"A\",\"contest_time\":\"-0:05:10.000\"}}",
                "{\"type\":\"judgements\",\"id\":\"j-pre\",\"op\":\"create\",\"data\":{\"id\":\"j-pre\",\"submission_id\":\"s-pre\",\"judgement_type_id\":\"AC\"}}",
                "{\"type\":\"submissions\",\"id\":\"s-late\",\"op\":\"create\",\"data\":{\"id\":\"s-late\",\"team_id\":\"T1\",\"problem_id\":\"A\",\"contest_time\":\"5:00:00.000\"}}",
                "{\"type\":\"submissions\",\"id\":\"s-real\",\"op\":\"create\",\"data\":{\"id\":\"s-real\",\"team_id\":\"T1\",\"problem_id\":\"A\",\"contest_time\":\"4:59:59.000\"}}",
                "{\"type\":\"judgements\",\"id\":\"j-real\",\"op\":\"create\",\"data\":{\"id\":\"j-real\",\"submission_id\":\"s-real\",\"judgement_type_id\":\"AC\"}}"
        );

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, "X");
        assertEquals(1, r.pendingCount(), "仅保留赛内有效冻结提交 s-real");
        @SuppressWarnings("unchecked")
        Map<String, Object> frozen = (Map<String, Object>) r.data().get("frozen");
        @SuppressWarnings("unchecked")
        Map<String, Object> t1a = (Map<String, Object>) ((Map<String, Object>) frozen.get("T1")).get("A");
        assertEquals(false, t1a.get("solved"), "赛前负时间 AC 不能混入封榜前成绩");
        assertEquals(1, t1a.get("pending"));
    }

    private static Contest endedContest(String startTime, String duration, String freeze) {
        Contest c = new Contest();
        c.setId(1L);
        c.setName("Incident Contest");
        c.setOjConfigId(10L);
        c.setOjContestId("cid-1");
        c.setStartTime(startTime);
        c.setDuration(duration);
        c.setFreezeDuration(freeze);
        c.setPenaltyTime(20);
        c.setStatus("running");
        c.setCreatedAt(LocalDateTime.now());
        c.setUpdatedAt(LocalDateTime.now());
        return c;
    }

    private static OjConfig ojConfig() {
        OjConfig cfg = new OjConfig();
        cfg.setId(10L);
        cfg.setOjType("domjudge");
        cfg.setBaseUrl("http://oj");
        cfg.setUsername("admin");
        cfg.setPassword("secret");
        return cfg;
    }

    private static EventFeedService serviceWith(Contest contest, OjConfig oj,
                                                OjScoreboardBase.OjScoreboardAdapter adapter) {
        ContestRepository contestRepo = mock(ContestRepository.class);
        when(contestRepo.findById(contest.getId())).thenReturn(Optional.of(contest));
        OjConfigRepository ojRepo = mock(OjConfigRepository.class);
        when(ojRepo.findById(oj.getId())).thenReturn(Optional.of(oj));
        OjScoreboardFactory factory = mock(OjScoreboardFactory.class);
        when(factory.getScoreboardAdapter("domjudge")).thenReturn(adapter);
        return new EventFeedService(mock(AppProperties.class), contestRepo, ojRepo, factory);
    }
}
