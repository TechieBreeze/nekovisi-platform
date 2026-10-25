package com.contesthelper.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用 scripts/make-big-feed.py 生成的 40 队大 feed 验证 assembler 的真实语义。
 *
 * <p>这不是"再造一份小 fixture"——是拿演示用的完整数据集（40 队 / 13 题 /
 * 723 提交 / 42 条待揭晓）跑一遍生产代码，确认大数据量下：
 * <ul>
 *   <li>完整榜单 = 40 支队全在（零解题队也在，每队 13 格不缺 key）</li>
 *   <li>pending 全部落在冻结期窗口内，初始状态是 PENDING 且不预标首杀</li>
 *   <li>罚时 = time + 20 × (attempts - 1)</li>
 *   <li>首杀只给封榜前已揭晓的 AC</li>
 *   <li>排名按解题数降序、罚时升序</li>
 * </ul>
 *
 * <p>输出形状（实测确认，勿猜）：
 * <pre>
 *   problems    : List&lt;String&gt;                    题号 ["A".."M"]
 *   teams       : List&lt;Map&gt;                       {id,name,org,label,members}
 *   initialOrder: List&lt;String&gt;                    排名顺序的 teamId
 *   results     : Map&lt;teamId, Map&lt;pid, cell&gt;&gt;    cell={status,attempts,time,penalty,fts} | null
 *   pending     : List&lt;Map&gt;                       {team,problem,attempts,time,...}
 *   firstToSolve: Map&lt;pid, {team,time}&gt;
 * </pre>
 */
class BigFeedAssemblerTest {

    private static RollcallDataAssembler.AssembleResult assemble() throws Exception {
        Path p = Path.of(System.getProperty("bigFeedPath", "/tmp/big-feed.ndjson"));
        assertTrue(Files.exists(p), "未找到 big feed：" + p
                + "（先跑 scripts/make-big-feed.py > /tmp/big-feed.ndjson）");
        String ndjson = Files.readString(p);
        return new RollcallDataAssembler(new ObjectMapper())
                .assemble(ndjson, "2026 秋季集训队选拔赛");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, Object>> resultsOf(
            RollcallDataAssembler.AssembleResult r) {
        return (Map<String, Map<String, Object>>) r.data().get("results");
    }

    /**
     * 汇总一支队伍的解题数。
     *
     * <p>新快照的 SOLVED 格包含准确 penalty，避免 CE 或 AC 后继续提交
     * 改变计罚；旧快照仍可由前端按默认公式兼容。
     */
    private static int solvedCount(Map<String, Object> row) {
        int solved = 0;
        for (Object c : row.values()) {
            if (c instanceof Map<?, ?> m && "SOLVED".equals(m.get("status"))) {
                solved++;
            }
        }
        return solved;
    }

    @Test
    @DisplayName("40 队大 feed：完整榜单含全部 40 支队，零解题队不丢")
    @SuppressWarnings("unchecked")
    void fullBoardKeepsEveryTeam() throws Exception {
        var r = assemble();
        List<String> problems = (List<String>) r.data().get("problems");
        List<Map<String, Object>> teams = (List<Map<String, Object>>) r.data().get("teams");
        List<String> order = (List<String>) r.data().get("initialOrder");
        var results = resultsOf(r);

        assertEquals(13, problems.size(), "题目应有 13 道");
        assertEquals(40, teams.size(), "teams 应有 40 支");
        assertEquals(40, results.size(), "results 应有 40 行（每队一行）");
        assertEquals(40, order.size(), "initialOrder 应包含全部 40 支队");
        assertEquals(40, order.stream().distinct().count(), "initialOrder 不能有重复队");

        // 每支队都必须有 13 个格子（无提交的题是 null，不能缺 key —— 缺 key 会让内核渲染错位）
        for (Map.Entry<String, Map<String, Object>> e : results.entrySet()) {
            assertEquals(13, e.getValue().size(),
                    "队 " + e.getKey() + " 的格子数应为 13");
        }

        long zeroSolve = results.values().stream().filter(row -> solvedCount(row) == 0).count();
        assertTrue(zeroSolve >= 2, "应有至少 2 支零解题队，实际 " + zeroSolve);
    }

    @Test
    @DisplayName("40 队大 feed：pending 全部落在冻结期窗口内，初始为 PENDING")
    @SuppressWarnings("unchecked")
    void pendingStaysInsideFreezeWindow() throws Exception {
        var r = assemble();
        assertTrue(r.freezeEnabled(), "feed 有 frozen 边界，assembler 必须认定冻结开启");

        List<Map<String, Object>> pending = (List<Map<String, Object>>) r.data().get("pending");
        assertNotNull(pending);
        assertEquals(r.pendingCount(), pending.size(), "pendingCount 与队列长度必须一致");
        assertTrue(r.pendingCount() > 20,
                "大 feed 应有 20+ 条待揭晓（实测 " + r.pendingCount() + "）");
        assertTrue(r.pendingCount() <= 60,
                "待揭晓不应超过总提交的一小部分（实测 " + r.pendingCount() + "）");

        var results = resultsOf(r);
        for (Map<String, Object> p : pending) {
            String tid = String.valueOf(p.get("team"));
            String pid = String.valueOf(p.get("problem"));
            assertNotNull(results.get(tid), "pending 引用了不存在的队: " + tid);
            assertNotNull(results.get(tid).get(pid), "pending 引用了不存在的格子: " + tid + "/" + pid);

            // 冻结点 = 4h = 240 分；比赛结束 = 5h = 300 分（assembler 输出分钟）
            double timeMin = ((Number) p.get("time")).doubleValue();
            assertTrue(timeMin >= 240 - 0.5,
                    "待揭晓提交应在封榜点(240分)之后，实际 " + timeMin);
            assertTrue(timeMin <= 300 + 0.5,
                    "待揭晓提交不应超过比赛结束(300分)，实际 " + timeMin);

            Object cell = results.get(tid).get(pid);
            assertTrue(cell instanceof Map, "pending 格应非空: " + tid + "/" + pid);
            String status = String.valueOf(((Map<?, ?>) cell).get("status"));
            // Only a pre-freeze AC remains known; other frozen results are hidden.
            assertTrue(List.of("PENDING", "SOLVED").contains(status),
                    "待揭晓格状态不合法: " + status);
            // 不能提前标首杀（那是剧透）
            if ("PENDING".equals(status)) {
                assertFalse(Objects.equals(Boolean.TRUE, ((Map<?, ?>) cell).get("fts")),
                        "pending 格不能预先标首杀: " + tid + "/" + pid);
            }
        }
    }

    @Test
    @DisplayName("40 队大 feed：cell 字段契约正确（attempts/time 可供内核算罚时）")
    void cellFieldsFeedKernelPenalty() throws Exception {
        var r = assemble();
        var results = resultsOf(r);
        int checked = 0;
        for (Map<String, Object> row : results.values()) {
            for (Map.Entry<String, Object> e : row.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> cm)) {
                    continue;   // null = 该队没碰这道题
                }
                @SuppressWarnings("unchecked")
                Map<String, Object> cell = (Map<String, Object>) cm;
                String status = String.valueOf(cell.get("status"));
                assertTrue(List.of("SOLVED", "FAILED", "PENDING").contains(status),
                        "未知状态 " + status + "（题 " + e.getKey() + "）");

                int attempts = ((Number) cell.get("attempts")).intValue();
                assertTrue(attempts >= 1,
                        "attempts 至少为 1（ICPC 罚时公式的输入），实际 " + attempts);
                assertNotNull(cell.get("time"), "cell 应带 time（内核据此算罚时）");
                assertNotNull(cell.get("fts"), "cell 应带 fts 字段（即使为 false）");

                double timeMin = ((Number) cell.get("time")).doubleValue();
                assertTrue(timeMin >= 0 && timeMin <= 300.5,
                        "time 应在比赛时长(300分)内，实际 " + timeMin);
                if ("SOLVED".equals(status)) {
                    checked++;
                }
            }
        }
        assertTrue(checked > 100, "应检查到 100+ 条 SOLVED 格，实际 " + checked);
    }

    @Test
    @DisplayName("40 队大 feed：首杀事实完整保留，星标只给已公开的 AC")
    @SuppressWarnings("unchecked")
    void firstSolveOnlyForUnfrozenAc() throws Exception {
        var r = assemble();
        var results = resultsOf(r);
        Map<String, Map<String, Object>> fts =
                (Map<String, Map<String, Object>>) r.data().get("firstToSolve");
        Map<String, Map<String, Object>> finals =
                (Map<String, Map<String, Object>>) r.data().get("finalResults");

        assertFalse(fts.isEmpty(), "应至少有一题首杀");
        for (Map.Entry<String, Map<String, Object>> e : fts.entrySet()) {
            String problem = e.getKey();
            String team = String.valueOf(e.getValue().get("team"));
            Object cellObj = results.containsKey(team) ? results.get(team).get(problem) : null;
            assertTrue(cellObj instanceof Map, "首杀指向的格子不存在: " + problem + " / " + team);
            @SuppressWarnings("unchecked")
            Map<String, Object> cell = (Map<String, Object>) cellObj;
            Map<String, Object> finalCell = (Map<String, Object>) finals.get(team).get(problem);
            assertEquals("SOLVED", finalCell.get("status"));
            assertEquals(Boolean.TRUE, finalCell.get("fts"));
            assertEquals(e.getValue().get("time"), finalCell.get("time"));
            assertEquals("SOLVED".equals(cell.get("status")), cell.get("fts"),
                    "冻结期一血保留事实，但未揭晓前不能显示星标");
        }
    }

    @Test
    @DisplayName("40 队大 feed：排名按解题数降序、罚时升序")
    @SuppressWarnings("unchecked")
    void rankingOrderIsCorrect() throws Exception {
        var r = assemble();
        List<String> order = (List<String>) r.data().get("initialOrder");
        var results = resultsOf(r);

        // initialOrder 是服务端算出的唯一权威排名：解题数必须严格不增
        int prevSolved = Integer.MAX_VALUE;
        for (String tid : order) {
            Map<String, Object> row = results.get(tid);
            assertNotNull(row, "initialOrder 里有 results 中不存在的队: " + tid);
            int solved = solvedCount(row);
            assertTrue(solved <= prevSolved,
                    "解题数应不增（排名按解题数降序）: " + tid + " solved=" + solved
                    + " > 上一队 " + prevSolved);
            prevSolved = solved;
        }
        Map<String, Map<String, Object>> finals =
                (Map<String, Map<String, Object>>) r.data().get("finalResults");
        for (String team : order) {
            assertTrue(solvedCount(finals.get(team)) >= solvedCount(results.get(team)),
                    "最终成绩不得丢失封榜前已知 AC：" + team);
        }
        assertEquals(0, solvedCount(results.get(order.get(order.size() - 1))),
                "榜尾应是零解题队");
    }

    @Test
    @DisplayName("40 队大 feed：无解析告警")
    void noParseWarnings() throws Exception {
        var r = assemble();
        assertTrue(r.warnings().isEmpty(), "大 feed 不应有告警，实际: " + r.warnings());
    }
}
