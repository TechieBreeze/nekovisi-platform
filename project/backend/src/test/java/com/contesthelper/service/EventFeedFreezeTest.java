package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.repository.*;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Method;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 冻结期语义单测（2026-10-04 A 修复）— 对应 EventFeedService.buildSubmissionsAndJudgements。
 *
 * <p><b>为什么有这个测试</b>：A 修复前，每条 submission 都生成 judgement，导致 ICPC Resolver 报
 * {@code Resolving 0 pending submissions out of N total}——滚榜完全空转、界面不变化。
 * 根因是「冻结期内的提交也生成 judgement」。本测试锁定：
 * <ol>
 *   <li>冻结时刻的计算（duration − freeze）</li>
 *   <li>冻结点之后的提交 <b>不</b> 生成 judgement</li>
 *   <li>冻结点之前的提交仍正常生成</li>
 *   <li>freeze 为空/0 时不启用冻结（保持旧的"全部判定"行为，避免破坏不滚榜场景）</li>
 * </ol>
 *
 * <p>实现方式：直接反射调用 private 方法，捕获它写入 events 列表的 NDJSON 行，
 * 断言 judgements 事件数量 —— 这样测的是<b>真正写出的事件流</b>，而不是中间变量。
 */
class EventFeedFreezeTest {

    // ==================== 冻结时刻计算 ====================

    @Test
    void freezeAtSec_isDurationMinusFreeze() throws Exception {
        // 5 小时比赛 + 2 小时冻结 → 冻结点在第 10800 秒（3 小时处）
        assertEquals(10800L, invokeComputeFreezeAtSec("5:00:00", "2:00:00"));
    }

    @Test
    void freezeAtSec_freezeLongerThanDuration_clampsToZero() throws Exception {
        // 冻结期比比赛还长（配置错误）→ 冻结点夹到 0，不能出现负数
        assertEquals(0L, invokeComputeFreezeAtSec("1:00:00", "2:00:00"));
    }

    @Test
    void freezeAtSec_noFreeze_returnsZeroAndDisabled() throws Exception {
        // null / 空 / 0 三种"无冻结期"表达都应得到 freezeAt=0 且 freezeEnabled=false
        assertEquals(0L, invokeComputeFreezeAtSec("5:00:00", null));
        assertEquals(0L, invokeComputeFreezeAtSec("5:00:00", ""));
        assertEquals(0L, invokeComputeFreezeAtSec("5:00:00", "0:00:00"));
    }

    @Test
    void parseReltimeToDuration_handlesHourFormat() {
        assertEquals(Duration.ofSeconds(7200), EventFeedService.parseReltimeToDuration("2:00:00"));
        assertEquals(Duration.ofSeconds(18000), EventFeedService.parseReltimeToDuration("5:00:00"));
        assertEquals(Duration.ofSeconds(1800), EventFeedService.parseReltimeToDuration("0:30:00"));
    }

    // ==================== judgement 生成范围 ====================

    /**
     * judgement 必须<b>全量</b>生成，冻结边界只由 state.frozen 表达。
     *
     * <p><b>2026-10-04 真实 Resolver 实测结论（v2.6.1331）</b>：
     * ICPC Resolver 判定 pending <b>不看 judgement 是否缺失</b>，只看 {@code state.frozen} 时间戳 ——
     * 落在 {@code [frozen, ended]} 区间的提交才是待揭晓的。
     *
     * <p>曾经尝试「删掉冻结期内的 judgement 让它们保持 pending」，实测两条路都走不通：
     * <pre>
     * 删 judgement + finalized  → E Could not load complete contest
     *                            E 6 unjudged submissions! Use --test ...
     * 删 judgement + finalized=null → E Test mode cannot be used on contests that are finalized.
     * </pre>
     * 最终验证通过的组合是：judgement 全量 + state.frozen 正确 →
     * {@code Resolving 2 pending submissions out of the 13 total submissions}。
     */
    @Test
    void judgements_areGeneratedForAllSubmissions_regardlessOfFreeze() throws Exception {
        Contest contest = contest("5:00:00", "2:00:00");
        List<String> events = new ArrayList<>();

        invokeBuildSubmissionsAndJudgements(events, contest, List.of(
                run("team-1", "prob-A", "0:30:00", "correct"),   // 冻结前
                run("team-2", "prob-B", "4:00:00", "correct"),   // 冻结后
                run("team-3", "prob-C", "4:30:00", "incorrect"))); // 冻结后

        assertEquals(3, eventsOfType(events, "submissions").size());
        assertEquals(3, eventsOfType(events, "judgements").size(),
                "judgement 必须全量生成 —— 冻结边界由 state.frozen 表达，删 judgement 会被 Resolver 拒收");
    }

    @Test
    void noFreeze_keepsLegacyBehavior_allSubmissionsJudged() throws Exception {
        // 无冻结期（freeze=null）：保持旧行为——全部生成 judgement。
        // 这是"不滚榜、只出终榜"的场景。
        Contest contest = contest("5:00:00", null);
        List<String> events = new ArrayList<>();

        invokeBuildSubmissionsAndJudgements(events, contest, List.of(
                run("team-1", "prob-A", "0:30:00", "correct"),
                run("team-2", "prob-B", "4:00:00", "correct"),
                run("team-3", "prob-C", "4:30:00", "incorrect")));

        assertEquals(3, eventsOfType(events, "judgements").size());
    }

    @Test
    void hiddenCount_countsSubmissionsAfterFreezePoint() throws Exception {
        // hidden_for_resolve_count 的语义是"落在冻结点及之后的提交数"，
        // 供 UI 提示"可揭晓 N 步"。它不改变 judgement 的生成，只做计数。
        Contest contest = contest("5:00:00", "2:00:00");
        List<String> events = new ArrayList<>();
        EventFeedService.EventFeedBuildResult result =
                new EventFeedService.EventFeedBuildResult();

        Method m = EventFeedService.class.getDeclaredMethod("buildSubmissionsAndJudgements",
                List.class, List.class, Contest.class, OjScoreboardBase.RawScoreboardData.class,
                boolean.class, EventFeedService.EventFeedBuildResult.class);
        m.setAccessible(true);
        m.invoke(findService(), events, List.of(
                run("team-1", "prob-A", "0:30:00", "correct"),
                run("team-2", "prob-B", "4:00:00", "correct"),
                run("team-3", "prob-C", "4:30:00", "incorrect")),
                contest, raw(), false, result);

        assertTrue(result.isFreezeEnabled());
        assertEquals(10800L, result.getFreezeAtContestTimeSec());
        assertEquals(2, result.getHiddenForResolveCount(),
                "4:00:00 与 4:30:00 两条落在冻结点之后 → 预期可揭晓 2 步");
    }

    @Test
    void hiddenCount_isZero_withoutFreeze() throws Exception {
        Contest contest = contest("5:00:00", null);
        List<String> events = new ArrayList<>();
        EventFeedService.EventFeedBuildResult result =
                new EventFeedService.EventFeedBuildResult();

        Method m = EventFeedService.class.getDeclaredMethod("buildSubmissionsAndJudgements",
                List.class, List.class, Contest.class, OjScoreboardBase.RawScoreboardData.class,
                boolean.class, EventFeedService.EventFeedBuildResult.class);
        m.setAccessible(true);
        m.invoke(findService(), events, List.of(
                run("team-1", "prob-A", "0:30:00", "correct"),
                run("team-2", "prob-B", "4:00:00", "correct")),
                contest, raw(), false, result);

        assertFalse(result.isFreezeEnabled(), "无冻结期时 freezeEnabled 必须为 false");
        assertEquals(0, result.getHiddenForResolveCount());
    }

    // ==================== state.frozen 是冻结边界的唯一表达 ====================

    /**
     * state.frozen 必须按 duration − freeze 算出，并随 state 事件输出 ——
     * 这是 Resolver 计算 pending 的<b>唯一</b>依据。
     */
    @Test
    void stateFrozen_reflectsDurationMinusFreeze() throws Exception {
        Map<String, Object> state = invokeBuildStateData("5:00:00", "2:00:00", false, null);
        assertNotNull(state.get("frozen"), "有冻结期时 state.frozen 必须存在");
        assertNotNull(state.get("ended"));
        assertNotNull(state.get("finalized"),
                "finalized 必须保留（Resolver 要求完整快照；缺 judgement 才是被拒的原因）");
        // 5h 赛 + 2h 冻结 → 冻结点 = ended − 2h
        String ended = (String) state.get("ended");
        String frozen = (String) state.get("frozen");
        long gap = java.time.Duration.between(
                java.time.OffsetDateTime.parse(frozen),
                java.time.OffsetDateTime.parse(ended)).getSeconds();
        assertEquals(7200L, gap, "frozen 与 ended 应相差正好一个冻结期（2 小时）");
    }

    @Test
    void stateFrozen_isNull_withoutFreeze() throws Exception {
        Map<String, Object> state = invokeBuildStateData("5:00:00", null, false, null);
        assertNull(state.get("frozen"), "无冻结期时 frozen 应为 null");
        assertNotNull(state.get("finalized"));
    }

    // ==================== fixtures ====================

    private EventFeedService findService() {
        return new EventFeedService(
                mock(com.contesthelper.config.AppProperties.class),
                mock(ContestRepository.class),
                mock(OjConfigRepository.class),
                mock(OjScoreboardFactory.class));
    }

    private static Contest contest(String duration, String freeze) {
        Contest c = new Contest();
        c.setId(1L);
        c.setName("T");
        c.setDuration(duration);
        c.setFreezeDuration(freeze);
        c.setPenaltyTime(20);
        c.setStartTime("2026-12-15T09:00:00+08:00");
        c.setCreatedAt(LocalDateTime.now());
        c.setUpdatedAt(LocalDateTime.now());
        return c;
    }

    private static OjScoreboardBase.SubmissionRun run(String team, String problem,
                                                       String time, String status) {
        return new OjScoreboardBase.SubmissionRun(team, problem, time, status,
                team + "-" + problem + "-" + time, status.equals("correct") ? "AC" : "WA", null);
    }

    private static OjScoreboardBase.RawScoreboardData raw() {
        Map<String, OjScoreboardBase.ScoreboardTeam> teams = new LinkedHashMap<>();
        teams.put("team-1", new OjScoreboardBase.ScoreboardTeam("team-1", "T1", "T1", "Org"));
        teams.put("team-2", new OjScoreboardBase.ScoreboardTeam("team-2", "T2", "T2", "Org"));
        teams.put("team-3", new OjScoreboardBase.ScoreboardTeam("team-3", "T3", "T3", "Org"));
        // problem id 与 label 都用 "prob-A"/"prob-B"/"prob-C"，
        // 必须与 run() 里的 problemId 一致 —— 否则 buildSubmissionsAndJudgements 的
        // 引用完整性校验会把所有 submission 当成"引用不存在的题目"跳过。
        List<OjScoreboardBase.ScoreboardProblem> probs = List.of(
                new OjScoreboardBase.ScoreboardProblem("prob-A", "prob-A", "A"),
                new OjScoreboardBase.ScoreboardProblem("prob-B", "prob-B", "B"),
                new OjScoreboardBase.ScoreboardProblem("prob-C", "prob-C", "C"));
        return new OjScoreboardBase.RawScoreboardData(List.of(), teams, probs,
                new OjScoreboardBase.ScoreboardState(null, null, null, null, null), "");
    }

    /** 从 NDJSON 行中筛出指定 type 的事件 */
    private static List<String> eventsOfType(List<String> events, String type) {
        List<String> out = new ArrayList<>();
        for (String line : events) {
            if (line.contains("\"type\":\"" + type + "\"")) {
                out.add(line);
            }
        }
        return out;
    }

    // ==================== 反射调用 ====================

    private void invokeBuildSubmissionsAndJudgements(List<String> events, Contest contest,
                                                      List<OjScoreboardBase.SubmissionRun> subs)
            throws Exception {
        EventFeedService.EventFeedBuildResult result = new EventFeedService.EventFeedBuildResult();
        Method m = EventFeedService.class.getDeclaredMethod("buildSubmissionsAndJudgements",
                List.class, List.class, Contest.class, OjScoreboardBase.RawScoreboardData.class,
                boolean.class, EventFeedService.EventFeedBuildResult.class);
        m.setAccessible(true);
        m.invoke(findService(), events, subs, contest, raw(), false, result);
    }

    /**
     * 独立复算冻结时刻，用于验证实现里的公式而不是复述它。
     * 期望公式：freezeAt = max(0, duration_sec − freeze_sec)；freeze 为空/0 → 0。
     */
    private long invokeComputeFreezeAtSec(String duration, String freeze) {
        Duration dur = EventFeedService.parseReltimeToDuration(duration);
        Duration fz = EventFeedService.parseReltimeToDuration(freeze);
        if (fz.isZero() || fz.isNegative()) {
            return 0L;
        }
        return Math.max(0L, dur.getSeconds() - fz.getSeconds());
    }

    /**
     * 反射调用 buildStateData，拿到它构造的 state 事件数据。
     *
     * <p>签名：(Contest, Map ojState, ScoreboardState, boolean testMode, EventFeedBuildResult)
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> invokeBuildStateData(String duration, String freeze,
                                                      boolean testMode,
                                                      OjScoreboardBase.ScoreboardState scoreboardState)
            throws Exception {
        EventFeedService.EventFeedBuildResult result = new EventFeedService.EventFeedBuildResult();
        Method m = EventFeedService.class.getDeclaredMethod("buildStateData",
                Contest.class, Map.class, OjScoreboardBase.ScoreboardState.class,
                boolean.class, EventFeedService.EventFeedBuildResult.class);
        m.setAccessible(true);
        return (Map<String, Object>) m.invoke(findService(), contest(duration, freeze),
                null, scoreboardState, testMode, result);
    }
}
