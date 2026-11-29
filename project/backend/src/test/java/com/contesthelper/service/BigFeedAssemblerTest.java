package com.contesthelper.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 40 队 × 13 题大规模 event feed 装配验证（自包含，不依赖 /tmp 外部临时文件；
 * 如需拿外部 feed 实测，可传 {@code -DbigFeedPath=/path/to/feed.ndjson}）。
 */
class BigFeedAssemblerTest {

    private static final String[] COLORS = {
            "#e11d48", "#2563eb", "#16a34a", "#eab308", "#9333ea", "#ea580c",
            "#06b6d4", "#ec4899", "#84cc16", "#6366f1", "#14b8a6", "#f43f5e", "#8b5cf6"
    };

    private static String buildDeterministicBigFeed() {
        List<String> lines = new ArrayList<>();
        lines.add("{\"type\":\"contest\",\"id\":null,\"op\":\"create\",\"data\":{\"id\":\"big40\",\"name\":\"2026 秋季集训队选拔赛\",\"duration\":\"5:00:00\",\"scoreboard_freeze_duration\":\"1:00:00\",\"penalty_time\":20}}");
        lines.add("{\"type\":\"state\",\"id\":null,\"op\":\"create\",\"data\":{\"started\":\"2026-10-04T10:00:00+08:00\",\"frozen\":\"2026-10-04T14:00:00+08:00\",\"ended\":\"2026-10-04T15:00:00+08:00\",\"finalized\":\"2026-10-04T15:00:00+08:00\"}}");
        lines.add("{\"type\":\"judgement-types\",\"id\":\"AC\",\"op\":\"create\",\"data\":{\"id\":\"AC\",\"name\":\"Accepted\",\"correct\":true,\"penalty\":false}}");
        lines.add("{\"type\":\"judgement-types\",\"id\":\"WA\",\"op\":\"create\",\"data\":{\"id\":\"WA\",\"name\":\"Wrong Answer\",\"correct\":false,\"penalty\":true}}");
        lines.add("{\"type\":\"judgement-types\",\"id\":\"CE\",\"op\":\"create\",\"data\":{\"id\":\"CE\",\"name\":\"Compile Error\",\"correct\":false,\"penalty\":false}}");
        lines.add("{\"type\":\"organizations\",\"id\":\"org1\",\"op\":\"create\",\"data\":{\"id\":\"org1\",\"name\":\"东华大学\"}}");
        lines.add("{\"type\":\"organizations\",\"id\":\"org2\",\"op\":\"create\",\"data\":{\"id\":\"org2\",\"name\":\"复旦大学\"}}");
        lines.add("{\"type\":\"groups\",\"id\":\"g1\",\"op\":\"create\",\"data\":{\"id\":\"g1\",\"name\":\"正式组\"}}");
        lines.add("{\"type\":\"groups\",\"id\":\"g2\",\"op\":\"create\",\"data\":{\"id\":\"g2\",\"name\":\"新生组\"}}");

        for (int i = 0; i < 13; i++) {
            String lbl = String.valueOf((char) ('A' + i));
            lines.add(String.format(
                    "{\"type\":\"problems\",\"id\":\"%s\",\"op\":\"create\",\"data\":{\"id\":\"%s\",\"label\":\"%s\",\"name\":\"Problem %s\",\"ordinal\":%d,\"rgb\":\"%s\"}}",
                    lbl, lbl, lbl, lbl, i + 1, COLORS[i]));
        }
        for (int t = 1; t <= 40; t++) {
            String tid = String.format("T%02d", t);
            String org = (t % 2 == 0) ? "org1" : "org2";
            String grp = (t <= 25) ? "g1" : "g2";
            lines.add(String.format(
                    "{\"type\":\"teams\",\"id\":\"%s\",\"op\":\"create\",\"data\":{\"id\":\"%s\",\"name\":\"Team %02d\",\"display_name\":\"Team %02d\",\"organization_id\":\"%s\",\"group_ids\":[\"%s\"]}}",
                    tid, tid, t, t, org, grp));
        }

        int subSeq = 1;
        // 前 37 队有提交，T38..T40 保持零提交
        for (int t = 1; t <= 37; t++) {
            String tid = String.format("T%02d", t);
            int preCount = Math.max(1, (38 - t) / 4);
            for (int p = 0; p < preCount && p < 10; p++) {
                String lbl = String.valueOf((char) ('A' + p));
                int mins = 12 + p * 18 + (t % 7) * 3;
                if ((t + p) % 3 == 0) {
                    String sid = "s" + (subSeq++);
                    lines.add(String.format("{\"type\":\"submissions\",\"id\":\"%s\",\"op\":\"create\",\"data\":{\"id\":\"%s\",\"team_id\":\"%s\",\"problem_id\":\"%s\",\"contest_time\":\"%d:%02d:00\"}}",
                            sid, sid, tid, lbl, (mins - 4) / 60, (mins - 4) % 60));
                    lines.add(String.format("{\"type\":\"judgements\",\"id\":\"j%s\",\"op\":\"create\",\"data\":{\"id\":\"j%s\",\"submission_id\":\"%s\",\"judgement_type_id\":\"WA\"}}",
                            sid, sid, sid));
                }
                String sid = "s" + (subSeq++);
                lines.add(String.format("{\"type\":\"submissions\",\"id\":\"%s\",\"op\":\"create\",\"data\":{\"id\":\"%s\",\"team_id\":\"%s\",\"problem_id\":\"%s\",\"contest_time\":\"%d:%02d:00\"}}",
                        sid, sid, tid, lbl, mins / 60, mins % 60));
                lines.add(String.format("{\"type\":\"judgements\",\"id\":\"j%s\",\"op\":\"create\",\"data\":{\"id\":\"j%s\",\"submission_id\":\"%s\",\"judgement_type_id\":\"AC\"}}",
                        sid, sid, sid));
            }
            // 封榜后提交（245..295 分）：部分 AC，部分 WA，部分 CE
            if (t <= 32) {
                String lbl = String.valueOf((char) ('A' + Math.min(12, preCount)));
                int mins = 244 + (t % 45);
                String verdict = (t % 4 == 0) ? "WA" : ((t % 5 == 0) ? "CE" : "AC");
                String sid = "s" + (subSeq++);
                lines.add(String.format("{\"type\":\"submissions\",\"id\":\"%s\",\"op\":\"create\",\"data\":{\"id\":\"%s\",\"team_id\":\"%s\",\"problem_id\":\"%s\",\"contest_time\":\"%d:%02d:00\"}}",
                        sid, sid, tid, lbl, mins / 60, mins % 60));
                lines.add(String.format("{\"type\":\"judgements\",\"id\":\"j%s\",\"op\":\"create\",\"data\":{\"id\":\"j%s\",\"submission_id\":\"%s\",\"judgement_type_id\":\"%s\"}}",
                        sid, sid, sid, verdict));
            }
        }
        return String.join("\n", lines) + "\n";
    }

    private static RollcallDataAssembler.AssembleResult assemble() throws Exception {
        String customPath = System.getProperty("bigFeedPath");
        String ndjson = (customPath != null && !customPath.isBlank() && Files.exists(Path.of(customPath)))
                ? Files.readString(Path.of(customPath))
                : buildDeterministicBigFeed();
        return new RollcallDataAssembler(new ObjectMapper())
                .assemble(ndjson, "2026 秋季集训队选拔赛");
    }

    @Test
    @DisplayName("40 队大 feed：rollboard/1 保留全部 40 支队与 13 道题（含零解题队与气球色）")
    @SuppressWarnings("unchecked")
    void fullBoardKeepsEveryTeam() throws Exception {
        var r = assemble();
        Map<String, Object> d = r.data();
        assertEquals("rollboard/1", d.get("schema"));

        List<Map<String, Object>> problems = (List<Map<String, Object>>) d.get("problems");
        List<Map<String, Object>> teams = (List<Map<String, Object>>) d.get("teams");
        Map<String, Map<String, Map<String, Object>>> frozen =
                (Map<String, Map<String, Map<String, Object>>>) d.get("frozen");

        assertEquals(13, problems.size());
        assertEquals(40, teams.size());
        assertEquals(40, frozen.size());
        for (Map<String, Object> p : problems) {
            assertFalse(String.valueOf(p.get("color")).isBlank(), "题目应保留气球色");
        }
        for (var e : frozen.entrySet()) {
            assertEquals(13, e.getValue().size(), "队 " + e.getKey() + " 应有全部 13 题格子");
        }

        long zeroSolve = RollcallDataAssembler.computeFinalRanking(d).stream()
                .filter(s -> s.solved() == 0).count();
        assertTrue(zeroSolve >= 3, "应保留零解题队，实际 " + zeroSolve);
        assertTrue(r.warnings().isEmpty(), "大 feed 不应有告警，实际 " + r.warnings());
    }

    @Test
    @DisplayName("40 队大 feed：submissions 全部落在封榜窗口内，不提前剧透一血")
    @SuppressWarnings("unchecked")
    void pendingStaysInsideFreezeWindow() throws Exception {
        var r = assemble();
        assertTrue(r.freezeEnabled());
        List<Map<String, Object>> subs = (List<Map<String, Object>>) r.data().get("submissions");
        Map<String, Map<String, Map<String, Object>>> frozen =
                (Map<String, Map<String, Map<String, Object>>>) r.data().get("frozen");

        assertEquals(r.pendingCount(), subs.size());
        assertTrue(subs.size() >= 25);
        for (Map<String, Object> s : subs) {
            long timeSec = ((Number) s.get("timeSec")).longValue();
            assertTrue(timeSec >= 14400 && timeSec <= 18000, "提交应在 [4h, 5h] 内，实际 " + timeSec);
            String tid = String.valueOf(s.get("teamId"));
            String pid = String.valueOf(s.get("problemId"));
            Map<String, Object> cell = frozen.get(tid).get(pid);
            assertTrue(((Number) cell.get("pending")).intValue() >= 1);
            assertEquals(false, cell.get("solved"));
            assertEquals(false, cell.get("firstBlood"), "封榜后提交不得在 frozen 提前剧透一血");
        }
    }

    @Test
    @DisplayName("40 队大 feed：终榜重算满足解题降序、罚时升序")
    void finalRankingIsMonotonic() throws Exception {
        var r = assemble();
        var ranking = RollcallDataAssembler.computeFinalRanking(r.data());
        assertEquals(40, ranking.size());
        for (int i = 1; i < ranking.size(); i++) {
            var prev = ranking.get(i - 1);
            var cur = ranking.get(i);
            assertTrue(prev.solved() > cur.solved()
                    || (prev.solved() == cur.solved() && prev.penaltyMin() <= cur.penaltyMin()),
                    "终榜排名单调性被破坏: " + prev + " vs " + cur);
        }
        assertEquals(0, ranking.get(ranking.size() - 1).solved(), "榜尾应为零解题队");
    }
}
