package com.contesthelper.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RollcallDataAssembler 的语义回归测试。
 *
 * <p>这些断言锁住的是**滚榜业务规则**，不是实现细节：
 * <ol>
 *   <li>完整榜单 —— 零提交队伍也在榜上（滚榜要镜头扫过整张榜）</li>
 *   <li>pending 队列 = 冻结期内的提交，<b>含最终失败的</b>（教练要一条条念）</li>
 *   <li>无冻结期 → pending 为空，且给出可操作的告警</li>
 *   <li>罚时 = Σ(time + 20 × (attempts−1))，与 ICPC 一致</li>
 *   <li>初始名次 = 解题降序 → 罚时升序</li>
 * </ol>
 */
class RollcallDataAssemblerTest {

    private final RollcallDataAssembler assembler = new RollcallDataAssembler(new ObjectMapper());

    // ---------- NDJSON 构造助手 ----------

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
                ev("problems", "A", "{\"id\":\"A\",\"label\":\"A\",\"name\":\"Prob A\",\"ordinal\":1}"),
                ev("problems", "B", "{\"id\":\"B\",\"label\":\"B\",\"name\":\"Prob B\",\"ordinal\":2}"),
                ev("problems", "C", "{\"id\":\"C\",\"label\":\"C\",\"name\":\"Prob C\",\"ordinal\":3}"),
                ev("organizations", "org1", "{\"id\":\"org1\",\"name\":\"MIT\"}"),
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
    private static Object cellAt(Map<String, Object> data, String team, String problem) {
        Object row = ((Map<String, Object>) data.get("results")).get(team);
        return row == null ? null : ((Map<String, Object>) row).get(problem);
    }

    @SuppressWarnings("unchecked")
    private static String statusAt(Map<String, Object> data, String team, String problem) {
        Object c = cellAt(data, team, problem);
        return c == null ? null : (String) ((Map<String, Object>) c).get("status");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> pendingOf(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("pending");
    }

    // ==================== 测试 ====================

    @Test
    @DisplayName("完整榜单：从未提交的队伍也在榜上，且占一行")
    void zeroSubmissionTeamStaysOnBoard() {
        // 冻结点 4:00:00（比赛 5 小时、冻结 1 小时）
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                // T1: A 题 1 次 AC（冻结前），C 题冻结后 AC
                sub("s1", "T1", "A", "0:30:00"),
                jud("j1", "s1", "AC"),
                sub("s2", "T1", "C", "4:10:00"),
                jud("j2", "s2", "AC"),
                // T2: B 题两次（1 WA + 1 AC）都在冻结前
                sub("s3", "T2", "B", "1:00:00"),
                jud("j3", "s3", "WA"),
                sub("s4", "T2", "B", "1:20:00"),
                jud("j4", "s4", "AC"),
                // T3: 零提交
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, "Test Contest");
        Map<String, Object> d = r.data();

        assertEquals(3, ((List<?>) d.get("teams")).size(), "三支队伍都必须存在");
        @SuppressWarnings("unchecked")
        Map<String, Object> results = (Map<String, Object>) d.get("results");
        assertTrue(results.containsKey("T3"), "零提交队伍 T3 必须在 results 里");
        assertEquals(3, ((Map<?, ?>) results.get("T3")).size(), "T3 也要有全部题目格（值为 null）");
        assertNull(cellAt(d, "T3", "A"), "T3 的格子是 null（未提交）");
    }

    @Test
    @DisplayName("pending 队列 = 冻结期内的提交，且包含最终失败的")
    void pendingIncludesFailedSubmissions() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:30:00"), jud("j1", "s1", "AC"),
                // T2 冻结后提交 C，但**没通过** —— 教练仍要念它
                sub("s2", "T2", "C", "4:20:00"), jud("j2", "s2", "WA"),
                sub("s3", "T1", "C", "4:30:00"), jud("j3", "s3", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, null);
        Map<String, Object> d = r.data();
        List<Map<String, Object>> pending = pendingOf(d);

        assertEquals(2, pending.size(), "两条冻结期提交都应进队列（含失败的那条）");
        assertTrue(pending.stream().anyMatch(p -> "T2".equals(p.get("team")) && Boolean.FALSE.equals(p.get("solved"))),
                "封榜后最终失败的提交必须占一个步数");
        assertTrue(pending.stream().anyMatch(p -> "T1".equals(p.get("team")) && Boolean.TRUE.equals(p.get("solved"))),
                "封榜后成功的提交也要在队列里");
        // 冻结期内的格子状态是 PENDING，等揭晓时再定
        assertEquals("PENDING", statusAt(d, "T2", "C"));
        assertEquals("PENDING", statusAt(d, "T1", "C"));
        // 冻结前的照常判定
        assertEquals("SOLVED", statusAt(d, "T1", "A"));
    }

    @Test
    @DisplayName("无冻结期：pending 为空，并给出可操作的告警")
    void noFreezeWindowYieldsEmptyPendingAndWarning() {
        String ndjson = String.join("\n", header(null, "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:30:00"), jud("j1", "s1", "AC"),
                sub("s2", "T2", "B", "4:30:00"), jud("j2", "s2", "AC"),
                "");

        RollcallDataAssembler.AssembleResult r = assembler.assemble(ndjson, null);
        assertFalse(r.freezeEnabled(), "state.frozen 为 null → 无冻结期");
        assertEquals(0, r.pendingCount(), "无冻结期就没有可揭晓的提交");
        assertTrue(pendingOf(r.data()).isEmpty(), "pending 必须为空");
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("state.frozen")),
                "应该提示 state.frozen 无效：" + r.warnings());
        // 但最终榜单数据是完整的
        assertEquals("SOLVED", statusAt(r.data(), "T1", "A"));
        assertEquals("SOLVED", statusAt(r.data(), "T2", "B"));
    }

    @Test
    @DisplayName("罚时 = time + 20×(attempts−1)，尝试次数逐次累加")
    void penaltyAndAttempts() {
        // T1 对 A 提交 3 次（前 2 次 WA）：罚时应含 2 次 20 分罚时
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:10:00"), jud("j1", "s1", "WA"),
                sub("s2", "T1", "A", "0:20:00"), jud("j2", "s2", "WA"),
                sub("s3", "T1", "A", "0:35:00"), jud("j3", "s3", "AC"),
                // T2 对 A 一次 AC，但用时更晚
                sub("s4", "T2", "A", "1:00:00"), jud("j4", "s4", "AC"),
                "");

        Map<String, Object> d = assembler.assemble(ndjson, null).data();

        @SuppressWarnings("unchecked")
        Map<String, Object> t1a = (Map<String, Object>) cellAt(d, "T1", "A");
        assertEquals(3L, ((Number) t1a.get("attempts")).longValue(), "尝试次数 = 3");
        assertEquals(35L, ((Number) t1a.get("time")).longValue(),
                "time 是 AC 那次的**分钟**数（contest_time 0:35:00 → 35 分钟）");
        // T1 罚时 = 35 + 20×2 = 75；T2 = 60 + 0 = 60 → T2 应该在前面
        @SuppressWarnings("unchecked")
        List<String> order = (List<String>) d.get("initialOrder");
        assertEquals("T2", order.get(0), "1 次 AC 的 T2 罚时更低，应排第一");
        assertEquals("T1", order.get(1));
    }

    @Test
    @DisplayName("首杀：同题最早 AC 者获得 fts 标记")
    void firstToSolveAssigned() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T2", "A", "0:50:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "A", "0:20:00"), jud("j2", "s2", "AC"),
                "");

        Map<String, Object> d = assembler.assemble(ndjson, null).data();
        @SuppressWarnings("unchecked")
        Map<String, Object> t1a = (Map<String, Object>) cellAt(d, "T1", "A");
        @SuppressWarnings("unchecked")
        Map<String, Object> t2a = (Map<String, Object>) cellAt(d, "T2", "A");
        assertEquals(Boolean.TRUE, t1a.get("fts"), "T1（20 分）应拿到 A 的首杀");
        assertEquals(Boolean.FALSE, t2a.get("fts"), "T2 不是首杀");

        @SuppressWarnings("unchecked")
        Map<String, Object> fts = (Map<String, Object>) d.get("firstToSolve");
        assertEquals("T1", fts.get("A") instanceof Map<?, ?> m ? ((Map<?, ?>) m).get("team") : null);
    }

    @Test
    @DisplayName("封榜后的 AC：不提前标 ★，但首杀事实要留给内核判停顿")
    void postFreezeSolveDoesNotLeakFirstToSolve() {
        // T1 在封榜后 4:10 解出 B —— 此刻还没揭晓，不能标 fts（那是剧透）。
        // 但「B 的首杀是 T1」这个**事实**必须保留在 firstToSolve 里：
        // 内核要在揭晓那一格为 SOLVED 且 firstToSolve[B].team == T1 时
        // 弹一血停顿。少了它 → 该题滚榜全程零一血停顿。
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:30:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "B", "4:10:00"), jud("j2", "s2", "AC"),
                "");

        Map<String, Object> d = assembler.assemble(ndjson, null).data();
        @SuppressWarnings("unchecked")
        Map<String, Object> t1b = (Map<String, Object>) cellAt(d, "T1", "B");
        assertEquals("PENDING", t1b.get("status"), "封榜后的格子还没揭晓");
        assertEquals(Boolean.FALSE, t1b.get("fts"),
                "封榜后的 AC 不能提前标首杀（榜面此刻还是蓝的，标 ★ 等于剧透）");

        @SuppressWarnings("unchecked")
        Map<String, Object> fts = (Map<String, Object>) d.get("firstToSolve");
        assertTrue(fts.containsKey("A"), "A 是封榜前的首杀");
        assertTrue(fts.containsKey("B"), "B 的首杀事实要保留 —— 内核在揭晓时用它判一血停顿");
        assertEquals("T1", ((Map<?, ?>) fts.get("B")).get("team"));
    }

    @Test
    @DisplayName("封榜前已 AC 的题不因后续提交丢失已知成绩和一血")
    void solvedBeforeFreezeRemainsVisible() {
        // T1 在封榜前 0:30 解出 B（→ firstToSolve[B] = T1）；
        // 封榜后重复提交不应抹掉已经公开的 AC、用时和一血标记。
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:20:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "B", "0:30:00"), jud("j2", "s2", "AC"),
                sub("s3", "T1", "B", "4:10:00"), jud("j3", "s3", "AC"),
                "");

        Map<String, Object> d = assembler.assemble(ndjson, null).data();
        @SuppressWarnings("unchecked")
        Map<String, Object> t1b = (Map<String, Object>) cellAt(d, "T1", "B");
        assertEquals("SOLVED", t1b.get("status"));
        assertEquals(Boolean.TRUE, t1b.get("fts"));
        assertEquals(30L, ((Number) t1b.get("time")).longValue());

        // The known first solve remains visible and does not become a new rolling announcement.
        @SuppressWarnings("unchecked")
        Map<String, Object> fts = (Map<String, Object>) d.get("firstToSolve");
        assertTrue(fts.containsKey("A"), "A 的首杀照常");
        assertTrue(fts.containsKey("B"),
                "B 的首杀事实要保留");
        assertEquals("T1", ((Map<?, ?>) fts.get("B")).get("team"));
    }

    @Test
    @DisplayName("题目顺序按 ordinal 升序，不依赖 event 出现次序")
    void problemOrderByOrdinal() {
        String ndjson = String.join("\n",
                ev("contest", null, "{\"id\":\"c1\",\"name\":\"X\",\"duration\":\"5:00:00\"}"),
                ev("state", null, "{\"started\":\"2026-10-04T10:00:00+08:00\",\"frozen\":null," +
                        "\"ended\":\"2026-10-04T15:00:00+08:00\",\"finalized\":\"2026-10-04T15:00:00+08:00\"}"),
                // 故意乱序：C 的 ordinal 是 1，A 的是 3
                ev("problems", "C", "{\"id\":\"C\",\"label\":\"C\",\"ordinal\":1}"),
                ev("problems", "A", "{\"id\":\"A\",\"label\":\"A\",\"ordinal\":3}"),
                ev("problems", "B", "{\"id\":\"B\",\"label\":\"B\",\"ordinal\":2}"),
                ev("teams", "T1", "{\"id\":\"T1\",\"name\":\"T1\",\"display_name\":\"T1\"}"));

        @SuppressWarnings("unchecked")
        List<String> probs = (List<String>) assembler.assemble(ndjson, null).data().get("problems");
        assertEquals(List.of("C", "B", "A"), probs, "必须按 ordinal 排，不能按 event 顺序");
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
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("GHOST") && w.contains("T3") == false),
                "应该告警未知队伍 GHOST: " + r.warnings());
        assertTrue(r.warnings().stream().anyMatch(w -> w.contains("problem_id=Z")),
                "应该告警未知题目 Z: " + r.warnings());
        // 合法的提交仍然生效
        assertEquals("SOLVED", statusAt(r.data(), "T1", "A"));
    }

    @Test
    @DisplayName("空输入给出明确错误，不静默返回空数据")
    void emptyInputThrows() {
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble("", "x"));
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble(null, "x"));
        // 没有 teams 事件
        String noTeams = ev("contest", null, "{\"id\":\"c1\",\"name\":\"X\"}");
        assertThrows(IllegalArgumentException.class, () -> assembler.assemble(noTeams, "x"));
    }

    @Test
    @DisplayName("冻结期多次提交以首个 AC 的时间与计罚次数生成最终格")
    @SuppressWarnings("unchecked")
    void frozenFinalCellKeepsFirstAcAndIgnoresLaterFailures() {
        String ndjson = String.join("\n", header("2026-10-04T14:00:00+08:00", "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "4:10:00"), jud("j1", "s1", "WA"),
                sub("s2", "T1", "A", "4:20:00"), jud("j2", "s2", "AC"),
                sub("s3", "T1", "A", "4:30:00"), jud("j3", "s3", "WA"));
        Map<String, Object> data = assembler.assemble(ndjson, null).data();
        assertEquals("PENDING", statusAt(data, "T1", "A"));
        Map<String, Object> finals = (Map<String, Object>) data.get("finalResults");
        assertNotNull(finals, "快照必须保存独立最终成绩");
        Map<String, Object> a = (Map<String, Object>) ((Map<?, ?>) finals.get("T1")).get("A");
        assertEquals("SOLVED", a.get("status"));
        assertEquals(260L, ((Number) a.get("time")).longValue());
        assertEquals(2L, ((Number) a.get("attempts")).longValue());
        assertEquals(280L, ((Number) a.get("penalty")).longValue());
    }

    @Test
    @DisplayName("初始名次同分同罚时按最后 AC 时间排序")
    @SuppressWarnings("unchecked")
    void initialOrderIncludesLastSolveTiebreak() {
        String ndjson = String.join("\n", header(null, "2026-10-04T15:00:00+08:00"),
                sub("s1", "T1", "A", "0:10:00"), jud("j1", "s1", "AC"),
                sub("s2", "T1", "B", "1:30:00"), jud("j2", "s2", "AC"),
                sub("s3", "T2", "A", "0:40:00"), jud("j3", "s3", "AC"),
                sub("s4", "T2", "B", "1:00:00"), jud("j4", "s4", "AC"));
        List<String> order = (List<String>) assembler.assemble(ndjson, null).data().get("initialOrder");
        assertEquals(List.of("T2", "T1", "T3"), order);
    }

    @Test
    @DisplayName("按比赛时间累积成绩，CE 不增加罚时，重复判题更新只处理最终判定")
    @SuppressWarnings("unchecked")
    void chronologicalResultsUseOnlyPenalizedFailuresAndLatestJudgement() {
        String ndjson = String.join("\n", header(null, "2026-10-04T15:00:00+08:00"),
                ev("judgement-types", "CE", "{\"id\":\"CE\",\"penalty\":false}"),
                sub("s3", "T1", "A", "0:30:00"), jud("j3", "s3", "WA"),
                jud("j3", "s3", "AC"),
                sub("s1", "T1", "A", "0:10:00"), jud("j1", "s1", "CE"),
                sub("s2", "T1", "A", "0:20:00"), jud("j2", "s2", "WA"));
        Map<String, Object> a = (Map<String, Object>) cellAt(assembler.assemble(ndjson, null).data(), "T1", "A");
        assertEquals("SOLVED", a.get("status"));
        assertEquals(30L, ((Number) a.get("time")).longValue());
        assertEquals(50L, ((Number) a.get("penalty")).longValue());
    }
}
