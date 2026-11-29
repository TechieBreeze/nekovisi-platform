package com.contesthelper.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RollcallDataAssembler（rollboard/1 契约）的语义回归测试。
 *
 * <p>锁住核心业务规则：
 * <ol>
 *   <li>输出 canonical {@code rollboard/1}：schema / meta / problems(含 color) / teams(含 org/group) / frozen / submissions</li>
 *   <li>完整榜单 —— 零提交队伍也在 teams 与 frozen 中，每题格子完整</li>
 *   <li>submissions 队列 = 冻结期内的待揭晓提交（含失败与非罚时提交，跳过封榜前已 AC 的重复提交）</li>
 *   <li>无冻结期 → submissions 为空，给出可操作告警，所有结果直接进 frozen</li>
 *   <li>罚时与非罚时区分：WA/TLE 计 attempts；CE/PE 等计 nonPenalty 且不加罚时</li>
 *   <li>一血判定：封榜前公开的一血在 frozen 标 firstBlood=true；封榜后一血绝不剧透进 frozen</li>
 *   <li>computeFinalRanking / computeFinalScores 与 RollBoard 前端引擎同口径</li>
 * </ol>
 */
class RollcallDataAssemblerTest {

    private final RollcallDataAssembler assembler = new RollcallDataAssembler(new ObjectMapper());

    private String ev(String type, String id, String dataJson) {
        String idPart = id == null ? "\"id\":null" : "\"id\":\"" + id + "\"";
        return "{\"type\":\"" + type + "\"," + idPart + ",\"op\":\"create\",\"data\":" + dataJson + "}";
    }

    private String header(String frozen, String ended) {
        return String.join("\n",
                ev("contest", null,
                        "{\"id\":\"c1\",\"name\":\"Test Contest\",\"duration\":\"5:00:00\"," +
                        "\"scoreboard_freeze_duration\":\"1:00:00\",\"penalty_time\":20}"),
                ev("state", null,
                        "{\"started\":\"2026-10-04T10:00:00+08:00\"," +
                        "\"frozen\":" + (frozen == null ? "null" : "\"" + frozen + "\"") + "," +
                        "\"ended\":\"" + ended + "\"," +
                        "\"finalized\":\"" + ended + "\"}"),
                ev("judgement-types", "AC", "{\"id\":\"AC\",\"name\":\"Accepted\",\"correct\":true,\"penalty\":false}"),
                ev("judgement-types", "WA", "{\"id\":\"WA\",\"name\":\"Wrong Answer\",\"correct\":false,\"penalty\":true}"),
                ev("judgement-types", "CE", "{\"id\":\"CE\",\"name\":\"Compile Error\",\"correct\":false,\"penalty\":false}"),
                ev("problems", "A", "{\"id\":\"A\",\"label\":\"A\",\"name\":\"Prob A\",\"ordinal\":1,\"rgb\":\"#e11d48\"}"),
                ev("problems", "B", "{\"id\":\"B\",\"label\":\"B\",\"name\":\"Prob B\",\"ordinal\":2,\"rgb\":\"#2563eb\"}"),
                ev("problems", "C", "{\"id\":\"C\",\"label\":\"C\",\"name\":\"Prob C\",\"ordinal\":3,\"rgb\":\"#16a34a\"}"),
                ev("organizations", "org1", "{\"id\":\"org1\",\"name\":\"东华大学\"}"),
                ev("teams", "T1", "{\"id\":\"T1\",\"name\":\"Team One\",\"display_name\":\"Team One\",\"organization_id\":\"org1\"}"),
                ev("teams", "T2", "{\"id\":\"T2\",\"name\":\"Team Two\",\"display_name\":\"Team Two\",\"organization_id\":\"org1\"}"),
                ev("teams", "T3", "{\"id\":\"T3\",\"name\":\"Team Zero\",\"display_name\":\"Team Zero\",\"organization_id\":\"org1\"}"));
    }

    private String sub(String id, String team, String problem, String time) {
        return ev("submissions", id, "{\"id\":\"" + id + "\",\"team_id\":\"" + team +
                "\",\"problem_id\":\"" + problem + "\",\"contest_time\":\"" + time + "\"}");
    }

    private String jud(String id, String subId, String type) {
        return ev("judgements", id, "{\"id\":\"" + id + "\",\"submission_id\":\"" + subId +
                "\",\"judgement_type_id\":\"" + type + "\"}");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> frozenCell(Map<String, Object> data, String team, String problem) {
        Map<String, Object> frozen = (Map<String, Object>) data.get("frozen");
        Map<String, Object> row = (Map<String, Object>) frozen.get(team);
        return row == null ? null : (Map<String, Object>) row.get(problem);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> submissionsOf(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("submissions");
    }

    @Test
    @DisplayName("完整榜单：rollboard/1 结构完整，含气球色、零提交队伍与每题格子")
    @SuppressWarnings("unchecked")
    void zeroSubmissionTeamStaysOnBoard() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:30:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "C", "4:10:00"), jud("j2", "s2", "AC"),
                sub("s3", "T2", "B", "1:00:00"), jud("j3", "s3", "WA"),
                sub("s4", "T2", "B", "1:20:00"), jud("j4", "s4", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, "Test Contest");
        Map<String, Object> d = r.data();

        assertEquals("rollboard/1", d.get("schema"));
        List<Map<String, Object>> probs = (List<Map<String, Object>>) d.get("problems");
        assertEquals(3, probs.size());
        assertEquals("#e11d48", probs.get(0).get("color"));
        assertEquals(3, ((List<?>) d.get("teams")).size(), "三支队伍都必须存在");

        Map<String, Object> frozen = (Map<String, Object>) d.get("frozen");
        assertTrue(frozen.containsKey("T3"), "零提交队伍 T3 必须在 frozen 里");
        assertEquals(3, ((Map<?, ?>) frozen.get("T3")).size(), "T3 也要有全部题目格");
        Map<String, Object> t3a = frozenCell(d, "T3", "A");
        assertEquals(false, t3a.get("solved"));
        assertEquals(0, t3a.get("attempts"));
        assertEquals(0, t3a.get("pending"));
    }

    @Test
    @DisplayName("submissions 队列 = 冻结期内的提交，含失败与非罚时提交")
    void pendingIncludesFailedAndNonPenaltySubmissions() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:30:00"), jud("j1", "s1", "AC"),
                sub("s2", "T2", "C", "4:20:00"), jud("j2", "s2", "WA"),
                sub("s3", "T2", "C", "4:25:00"), jud("j3", "s3", "CE"),
                sub("s4", "T1", "C", "4:30:00"), jud("j4", "s4", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, null);
        Map<String, Object> d = r.data();
        List<Map<String, Object>> subs = submissionsOf(d);

        assertEquals(3, subs.size(), "三条冻结期提交都应进待揭晓队列");
        assertEquals(3, r.pendingCount());
        assertTrue(subs.stream().anyMatch(s -> "T2".equals(s.get("teamId")) && "WA".equals(s.get("verdict")) && Boolean.TRUE.equals(s.get("penalty"))));
        assertTrue(subs.stream().anyMatch(s -> "T2".equals(s.get("teamId")) && "CE".equals(s.get("verdict")) && Boolean.FALSE.equals(s.get("penalty"))));
        assertTrue(subs.stream().anyMatch(s -> "T1".equals(s.get("teamId")) && "AC".equals(s.get("verdict"))));

        assertEquals(2, frozenCell(d, "T2", "C").get("pending"));
        assertEquals(false, frozenCell(d, "T2", "C").get("solved"));
        assertEquals(1, frozenCell(d, "T1", "C").get("pending"));
        assertEquals(true, frozenCell(d, "T1", "A").get("solved"));
    }

    @Test
    @DisplayName("无冻结期：submissions 为空，并给出可操作的告警")
    void noFreezeWindowYieldsEmptyPendingAndWarning() {
        String ndjson = String.join("\n", header(null, "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:30:00"), jud("j1", "s1", "AC"),
                sub("s2", "T2", "B", "4:30:00"), jud("j2", "s2", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, null);
        assertFalse(r.freezeEnabled(), "state.frozen 为 null → 无冻结期");
        assertEquals(0, r.pendingCount(), "无冻结期就没有可揭晓的提交");
        assertTrue(submissionsOf(r.data()).isEmpty(), "submissions 必须为空");
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("state.frozen")),
                "应该提示 state.frozen 无效：" + r.warnings());
        assertEquals(true, frozenCell(r.data(), "T1", "A").get("solved"));
        assertEquals(true, frozenCell(r.data(), "T2", "B").get("solved"));
    }

    @Test
    @DisplayName("罚时 = solveSec/60 + 20×wrongAttempts，终榜排序正确")
    void penaltyAndRanking() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:10:00"), jud("j1", "s1", "WA"),
                sub("s2", "T1", "A", "0:20:00"), jud("j2", "s2", "WA"),
                sub("s3", "T1", "A", "0:35:00"), jud("j3", "s3", "AC"),
                sub("s4", "T2", "A", "1:00:00"), jud("j4", "s4", "AC"),
                "");

        Map<String, Object> d = assembler.assemble(ndjson, null).data();
        Map<String, Object> t1a = frozenCell(d, "T1", "A");
        assertEquals(2, t1a.get("attempts"), "rollboard/1 中 attempts 是 AC 前的计罚失败次数");
        assertEquals(2100L, ((Number) t1a.get("solveSec")).longValue(), "solveSec 以秒为单位（0:35:00 = 2100s）");

        var ranking = RollcallDataAssembler.computeFinalRanking(d);
        assertEquals("T2", ranking.get(0).teamId(), "T2 罚时 60 < T1 罚时 75，应排第一");
        assertEquals(60L, ranking.get(0).penaltyMin());
        assertEquals("T1", ranking.get(1).teamId());
        assertEquals(75L, ranking.get(1).penaltyMin());
    }

    @Test
    @DisplayName("首杀：同题最早 AC 者在 frozen 获得 firstBlood，封榜后一血绝不剧透")
    void firstBloodPreAndPostFreeze() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T2", "A", "0:50:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "A", "0:20:00"), jud("j2", "s2", "AC"),
                sub("s3", "T1", "B", "4:10:00"), jud("j3", "s3", "AC"),
                "");

        Map<String, Object> d = assembler.assemble(ndjson, null).data();
        assertEquals(true, frozenCell(d, "T1", "A").get("firstBlood"), "T1 封榜前最快过 A → firstBlood=true");
        assertEquals(false, frozenCell(d, "T2", "A").get("firstBlood"), "T2 不是 A 一血");
        assertEquals(false, frozenCell(d, "T1", "B").get("solved"), "B 是封榜后提交，frozen 尚未揭晓");
        assertEquals(false, frozenCell(d, "T1", "B").get("firstBlood"), "封榜后一血绝不能在 frozen 剧透");
        assertEquals(1, frozenCell(d, "T1", "B").get("pending"));
    }

    @Test
    @DisplayName("封榜前已 AC 的题不因封榜后重复提交覆盖成绩或制造多余待揭晓")
    void solvedBeforeFreezeRemainsVisible() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:20:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "B", "0:30:00"), jud("j2", "s2", "AC"),
                sub("s3", "T1", "B", "4:10:00"), jud("j3", "s3", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, null);
        Map<String, Object> t1b = frozenCell(r.data(), "T1", "B");
        assertEquals(true, t1b.get("solved"));
        assertEquals(true, t1b.get("firstBlood"));
        assertEquals(1800L, ((Number) t1b.get("solveSec")).longValue());
        assertEquals(0, t1b.get("pending"), "封榜前已 AC 不产生多余 pending");
        assertEquals(0, r.pendingCount());
    }

    @Test
    @DisplayName("题目顺序按 ordinal 升序，不依赖 event 出现次序")
    @SuppressWarnings("unchecked")
    void problemOrderByOrdinal() {
        String ndjson = String.join("\n",
                ev("contest", null, "{\"id\":\"c1\",\"name\":\"X\",\"duration\":\"5:00:00\"}"),
                ev("state", null, "{\"started\":\"2026-10-04T10:00:00+08:00\",\"frozen\":null," +
                        "\"ended\":\"2026-10-04T15:00:00+08:00\",\"finalized\":\"2026-10-04T15:00:00+08:00\"}"),
                ev("problems", "C", "{\"id\":\"C\",\"label\":\"C\",\"ordinal\":1}"),
                ev("problems", "A", "{\"id\":\"A\",\"label\":\"A\",\"ordinal\":3}"),
                ev("problems", "B", "{\"id\":\"B\",\"label\":\"B\",\"ordinal\":2}"),
                ev("teams", "T1", "{\"id\":\"T1\",\"name\":\"T1\",\"display_name\":\"T1\"}"));

        List<Map<String, Object>> probs = (List<Map<String, Object>>) assembler.assemble(ndjson, null).data().get("problems");
        assertEquals(List.of("C", "B", "A"), probs.stream().map(p -> p.get("label")).toList());
    }

    @Test
    @DisplayName("引用不存在的队伍/题目的提交被跳过并告警")
    void danglingSubmissionsAreWarned() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "GHOST", "A", "0:30:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "Z", "0:40:00"), jud("j2", "s2", "AC"),
                sub("s3", "T1", "A", "0:50:00"), jud("j3", "s3", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, null);
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("GHOST")));
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("problem_id=Z")));
        assertEquals(true, frozenCell(r.data(), "T1", "A").get("solved"));
    }

    @Test
    @DisplayName("空输入给出明确错误")
    void emptyInputThrows() {
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble("", "x"));
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble(null, "x"));
        String noTeams = ev("contest", null, "{\"id\":\"c1\",\"name\":\"X\"}");
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble(noTeams, "x"));
    }

    @Test
    @DisplayName("冻结期多次提交重算以首个 AC 的时间与计罚次数为准，忽略 AC 后失败")
    void frozenFinalScoreKeepsFirstAcAndIgnoresLaterFailures() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "4:10:00"), jud("j1", "s1", "WA"),
                sub("s2", "T1", "A", "4:20:00"), jud("j2", "s2", "AC"),
                sub("s3", "T1", "A", "4:30:00"), jud("j3", "s3", "WA"));
        Map<String, Object> data = assembler.assemble(ndjson, null).data();
        assertEquals(3, frozenCell(data, "T1", "A").get("pending"));
        assertEquals(false, frozenCell(data, "T1", "A").get("solved"));

        var scores = RollcallDataAssembler.computeFinalScores(data);
        var t1 = scores.get("T1");
        assertEquals(1, t1.solved());
        assertEquals(280L, t1.penaltyMin(), "260 分 + 1 次 WA(20 分) = 280 分，忽略 AC 后 WA");
    }

    @Test
    @DisplayName("同分同罚时按最后 AC 秒数排序")
    void finalRankingIncludesLastSolveTiebreak() {
        String ndjson = String.join("\n", header(null, "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:10:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "B", "1:30:00"), jud("j2", "s2", "AC"),
                sub("s3", "T2", "A", "0:40:00"), jud("j3", "s3", "AC"),
                sub("s4", "T2", "B", "1:00:00"), jud("j4", "s4", "AC"));
        var ranking = RollcallDataAssembler.computeFinalRanking(assembler.assemble(ndjson, null).data());
        assertEquals(List.of("T2", "T1", "T3"), ranking.stream().map(RollcallDataAssembler.TeamFinalScore::teamId).toList());
    }

    @Test
    @DisplayName("CE 计入 nonPenalty 且不增加罚时，重判仅取最后一条有效判定")
    void chronologicalResultsUseOnlyPenalizedFailuresAndLatestValidJudgement() {
        String ndjson = String.join("\n", header(null, "2026-10-04T15:00:00+08:00"),
                sub("s3", "T1", "A", "0:30:00"), jud("j3a", "s3", "WA"),
                ev("judgements", "j3b", "{\"id\":\"j3b\",\"submission_id\":\"s3\",\"judgement_type_id\":\"AC\",\"valid\":true}"),
                ev("judgements", "j3old", "{\"id\":\"j3old\",\"submission_id\":\"s3\",\"judgement_type_id\":\"WA\",\"valid\":false}"),
                sub("s1", "T1", "A", "0:10:00"), jud("j1", "s1", "CE"),
                sub("s2", "T1", "A", "0:20:00"), jud("j2", "s2", "WA"));
        Map<String, Object> data = assembler.assemble(ndjson, null).data();
        Map<String, Object> cell = frozenCell(data, "T1", "A");
        assertEquals(true, cell.get("solved"));
        assertEquals(1, cell.get("attempts"), "仅 WA 计入 attempts");
        assertEquals(1, cell.get("nonPenalty"), "CE 计入 nonPenalty");
        assertEquals("CE", cell.get("lastFailVerdict"));

        var t1 = RollcallDataAssembler.computeFinalScores(data).get("T1");
        assertEquals(50L, t1.penaltyMin(), "30 + 20*1 = 50（CE 不加罚时）");
    }
}
