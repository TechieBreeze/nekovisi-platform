package com.contesthelper.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 滚榜数据装配服务 —— 把 ICPC event feed（NDJSON）转成浏览器播放台要的形状。
 *
 * <p><b>为什么需要它</b>：EventFeedService 产出的是 ICPC Contest API 标准的
 * NDJSON（给官方 Resolver 用），而本地播放台内核（resolverKernel.ts）吃的是
 * 「每队每题一个最终状态 + 独立 pending 队列」的结构。两者语义相同、形状不同，
 * 这里做一次纯函数转换。
 *
 * <p><b>关键语义（不可改）</b>：
 * <ol>
 *   <li><b>完整榜单</b>：所有队伍都在 teams 里，包括从未提交的。零解题队伍占一行，
 *       只是所有格子都是 null。<b>绝不因为"没有待揭晓提交"而隐藏队伍</b> ——
 *       滚榜的重点是镜头自下而上扫过整张榜。</li>
 *   <li><b>pending 队列 = 冻结期内的提交</b>：落在 {@code [state.frozen, state.ended]}
 *       区间的原始提交，<b>含失败的</b>。播放按队伍/题目合并揭晓，原始条数单独统计。</li>
 *   <li><b>无冻结期</b>：pending 为空，滚榜只有「镜头扫过每一行」，
 *       不会有揭晓。前端据此提示"未设置冻结时长"。</li>
 * </ol>
 *
 * <p>本类不碰数据库、不发 HTTP —— 输入是 NDJSON 文本，输出是 Map。便于单测。
 */
@Service
public class RollcallDataAssembler {

    private final ObjectMapper mapper;

    public RollcallDataAssembler(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** 组装结果：数据本体 + 诊断信息（供设置页显示告警）。 */
    public record AssembleResult(Map<String, Object> data, List<String> warnings,
                                 boolean freezeEnabled, int pendingCount) {
    }

    /**
     * 从 event feed NDJSON 组装播放台数据。
     *
     * @param ndjson      EventFeedService 产出的 NDJSON 全文
     * @param contestName 比赛名（splash 页显示；feed 里也有，缺省时用它兜底）
     */
    public AssembleResult assemble(String ndjson, String contestName) {
        List<String> warnings = new ArrayList<>();
        if (ndjson == null || ndjson.isBlank()) {
            throw new IllegalArgumentException("event feed 为空，无法组装滚榜数据");
        }

        // ── 1. 解析 NDJSON ──
        List<Map<String, Object>> events = new ArrayList<>();
        for (String line : ndjson.split("\n")) {
            String s = line.strip();
            if (s.isEmpty()) {
                continue;
            }
            try {
                events.add(mapper.readValue(s, new TypeReference<>() { }));
            } catch (Exception e) {
                warnings.add("跳过无法解析的事件行: " + preview(s));
            }
        }
        if (events.isEmpty()) {
            throw new IllegalArgumentException("event feed 解析后为空");
        }

        // ── 2. 按类型归集 ──
        Map<String, Object> contest = null;
        Map<String, Object> state = null;
        Map<String, Integer> penaltyJudgementTypes = new LinkedHashMap<>();
        List<String> problemOrder = new ArrayList<>();
        Map<String, Map<String, Object>> problems = new LinkedHashMap<>();
        Map<String, Map<String, Object>> teams = new LinkedHashMap<>();
        Map<String, Map<String, Object>> orgs = new LinkedHashMap<>();
        Map<String, String> groups = new LinkedHashMap<>();
        Map<String, List<Map<String, Object>>> judgementsBySubmission = new LinkedHashMap<>();
        Map<String, Map<String, Object>> submissions = new LinkedHashMap<>();

        for (Map<String, Object> ev : events) {
            String type = str(ev.get("type"));
            String id = str(ev.get("id"));
            @SuppressWarnings("unchecked")
            Map<String, Object> data = ev.get("data") instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();
            switch (type) {
                case "contest" -> contest = data;
                case "state" -> state = data;
                case "judgement-types" -> {
                    if (Boolean.TRUE.equals(data.get("penalty"))) {
                        penaltyJudgementTypes.put(id, 1);
                    }
                }
                case "problems" -> {
                    problems.put(id, data);
                    // 按 ordinal 排序后再赋 label 顺序
                }
                case "teams" -> teams.put(id, data);
                case "organizations" -> orgs.put(id, data);
                case "groups" -> groups.put(id, firstNonBlank(str(data.get("name")), id));
                case "submissions" -> submissions.put(id, data);
                case "judgements" -> judgementsBySubmission
                        .computeIfAbsent(str(data.get("submission_id")), k -> new ArrayList<>())
                        .add(data);
                default -> { /* languages / groups / awards 等滚榜不用 */ }
            }
        }

        if (contest == null) {
            throw new IllegalArgumentException("event feed 缺少 contest 事件");
        }
        if (teams.isEmpty()) {
            throw new IllegalArgumentException("event feed 缺少 teams 事件");
        }

        // ── 3. 题目顺序：按 ordinal 升序 ──
        problems.values().stream()
                .sorted(Comparator.comparingInt(p -> intOf(p.get("ordinal"))))
                .forEach(p -> problemOrder.add(str(p.get("label"))));
        if (problemOrder.isEmpty()) {
            warnings.add("event feed 没有 problems 事件，滚榜将只有队伍没有题目格");
        }

        // ── 4. 冻结边界 ──
        // pending 的判定和 ICPC Resolver 完全一致：只看 state.frozen 时间戳，
        // 不看 judgement 是否缺失。
        //
        // ⚠️ 时间基准：state.frozen 是**绝对时间**（ISO-8601），而 submission 的
        // contest_time 是**比赛相对秒数**。两者不能直接比 —— 必须先算出
        // started，再把 frozen/ended 换算到同一基准。早先版本把 epoch 秒
        // 直接和 contest_time 比，冻结期内的提交一条都判不出来
        // （实测 pending=0），且 cell.time 存成了 2100（秒）而非 35（分钟）。
        String startedAt = state == null ? null : str(state.get("started"));
        String frozenAt = state == null ? null : str(state.get("frozen"));
        String endedAt = state == null ? null : str(state.get("ended"));
        long startedMs = parseIsoMs(startedAt);
        long frozenMs = parseIsoMs(frozenAt);
        long endedMs = parseIsoMs(endedAt);

        // 换算成比赛相对秒
        long frozenAtSec = startedMs > 0 && frozenMs > 0 ? (frozenMs - startedMs) / 1000 : -1;
        long endedAtSec = startedMs > 0 && endedMs > 0 ? (endedMs - startedMs) / 1000 : -1;
        boolean freezeEnabled = frozenAtSec >= 0 && endedAtSec > frozenAtSec;
        if (!freezeEnabled) {
            // 这是**最常见的误配**：Contest.freeze_duration 没填 → state.frozen=null
            // → Resolver 会报 "Resolving 0 pending submissions"（滚榜空转）。
            // 必须提示操作者去设冻结时长，而不是让他对着不动的榜单猜原因。
            warnings.add("本次滚榜没有可揭晓的提交：state.frozen 未设置或不在 (frozen, ended) 区间内"
                    + "（started=" + startedAt + ", frozen=" + frozenAt + ", ended=" + endedAt
                    + "）。若要滚榜，请在比赛设置里填写冻结时长（freeze_duration），"
                    + "或确认这场比赛确实没有封榜期。");
        }

        // Frozen visible cells and final cells are separate snapshots. A later submission
        // must never hide a known AC or replace the time/penalty of the first accepted run.
        Map<String, Object> results = new LinkedHashMap<>();
        Map<String, Object> finalResults = new LinkedHashMap<>();
        List<Map<String, Object>> pending = new ArrayList<>();
        Map<String, long[]> firstSolve = new LinkedHashMap<>();
        List<String> teamIds = new ArrayList<>(teams.keySet());
        teamIds.sort(Comparator.naturalOrder());
        int penaltyTime = contest.containsKey("penalty_time") ? Math.max(0, intOf(contest.get("penalty_time"))) : 20;
        for (String tid : teamIds) {
            Map<String, Object> frozenRow = new LinkedHashMap<>();
            Map<String, Object> finalRow = new LinkedHashMap<>();
            for (String pid : problemOrder) { frozenRow.put(pid, null); finalRow.put(pid, null); }
            results.put(tid, frozenRow);
            finalResults.put(tid, finalRow);
        }
        Map<String, Integer> attemptsByCell = new LinkedHashMap<>();
        Map<String, Integer> penaltiesByCell = new LinkedHashMap<>();
        List<Map.Entry<String, Map<String, Object>>> orderedSubmissions = new ArrayList<>(submissions.entrySet());
        orderedSubmissions.sort(Comparator.comparingLong(e -> contestTimeSeconds(str(e.getValue().get("contest_time")))));
        for (Map.Entry<String, Map<String, Object>> entry : orderedSubmissions) {
            String subId = entry.getKey();
            Map<String, Object> sub = entry.getValue();
            String tid = str(sub.get("team_id"));
            String pid = problemIdToLabel(str(sub.get("problem_id")), problems);
            if (!results.containsKey(tid) || !problemOrder.contains(pid)) {
                warnings.add("提交 " + subId + " 引用了不存在的队伍或题目（team_id=" + tid + ", problem_id=" + pid + "），已忽略");
                continue;
            }
            long timeSec = contestTimeSeconds(str(sub.get("contest_time")));
            if (endedAtSec >= 0 && timeSec > endedAtSec) continue;
            boolean inFreeze = freezeEnabled && timeSec >= frozenAtSec;
            @SuppressWarnings("unchecked")
            Map<String, Object> frozenRow = (Map<String, Object>) results.get(tid);
            @SuppressWarnings("unchecked")
            Map<String, Object> finalRow = (Map<String, Object>) finalResults.get(tid);
            String key = tid + "\u0000" + pid;
            int attempts = attemptsByCell.merge(key, 1, Integer::sum);
            List<Map<String, Object>> js = judgementsBySubmission.getOrDefault(subId, List.of());
            // The last completed judgement wins; an unfinished update is not a WA.
            Map<String, Object> judgement = null;
            for (Map<String, Object> j : js) if (str(j.get("judgement_type_id")) != null) judgement = j;
            String jt = judgement == null ? null : str(judgement.get("judgement_type_id"));
            boolean ac = "AC".equals(jt) || "correct".equalsIgnoreCase(jt)
                    || (judgement != null && Boolean.TRUE.equals(judgement.get("correct")));
            Object previous = finalRow.get(pid);
            boolean alreadySolved = previous instanceof Map<?, ?> m && "SOLVED".equals(m.get("status"));
            if (!alreadySolved) {
                int wrong = penaltiesByCell.getOrDefault(key, 0);
                Map<String, Object> finalCell = newCell(attempts, timeSec, ac ? "SOLVED" : "FAILED", false);
                if (ac) {
                    finalCell.put("penalty", timeSec / 60 + (long) penaltyTime * wrong);
                    long[] first = firstSolve.get(pid);
                    if (first == null || timeSec < first[0]) firstSolve.put(pid, new long[]{timeSec, teamIds.indexOf(tid)});
                } else if (penaltyJudgementTypes.containsKey(jt)) {
                    penaltiesByCell.put(key, wrong + 1);
                }
                finalRow.put(pid, finalCell);
            }
            if (inFreeze) {
                pending.add(pendingItem(tid, pid, attempts, timeSec, ac));
                Object visible = frozenRow.get(pid);
                if (!(visible instanceof Map<?, ?> m && "SOLVED".equals(m.get("status")))) {
                    frozenRow.put(pid, newCell(attempts, timeSec, "PENDING", false));
                }
            } else {
                @SuppressWarnings("unchecked")
                Map<String, Object> finalCell = (Map<String, Object>) finalRow.get(pid);
                frozenRow.put(pid, new LinkedHashMap<>(finalCell));
            }
        }

        Map<String, Object> ftsOut = new LinkedHashMap<>();
        firstSolve.forEach((pid, v) -> {
            String tid = teamIds.get((int) v[1]);
            @SuppressWarnings("unchecked")
            Map<String, Object> frozenRow = (Map<String, Object>) results.get(tid);
            @SuppressWarnings("unchecked")
            Map<String, Object> finalRow = (Map<String, Object>) finalResults.get(tid);
            if (frozenRow.get(pid) instanceof Map<?, ?> cell && "SOLVED".equals(cell.get("status"))) {
                @SuppressWarnings("unchecked")
                Map<String, Object> visible = (Map<String, Object>) cell;
                visible.put("fts", true);
            }
            if (finalRow.get(pid) instanceof Map<?, ?> cell) {
                @SuppressWarnings("unchecked")
                Map<String, Object> finalCell = (Map<String, Object>) cell;
                finalCell.put("fts", true);
            }
            ftsOut.put(pid, Map.of("team", tid, "time", v[0] / 60));
        });
        // ── 7. 组装 teams / problems / initialOrder ──
        List<Map<String, Object>> teamOut = new ArrayList<>();
        for (String tid : teamIds) {
            Map<String, Object> t = teams.get(tid);
            String orgId = str(t.get("organization_id"));
            teamOut.add(linkedMap(
                    "id", tid,
                    "name", firstNonBlank(str(t.get("display_name")), str(t.get("name")), tid),
                    "org", orgId == null ? "" : (orgs.containsKey(orgId) ? str(orgs.get(orgId).get("name")) : orgId),
                    "label", shortLabel(firstNonBlank(str(t.get("name")), str(t.get("display_name")), tid)),
                    "group", t.get("group_ids") instanceof List<?> groupIds && !groupIds.isEmpty()
                            ? groups.getOrDefault(str(groupIds.get(0)), str(groupIds.get(0))) : "",
                    /* 队员名单：始终为空，这是**数据源的限制**而不是待补的 TODO。
                       ICPC Contest API 的 `person` 是顶层事件，由 Contest Data
                       导入（报名 CSV / 队伍管理）产生；本项目的 event feed 是
                       EventFeedService 从 OJ scoreboard 反推的（见该类
                       "EVENT 7: teams"，只取 name / display_name /
                       organization_id），OJ 侧根本不导出队员名单。实测所有
                       缓存 feed 的 person 事件数均为 0。

                       本地库里也没有可映射的来源：contest_accounts 是 OJ
                       **登录账号**（username/password），registrations 是
                       报名表且没有 team_id 字段，group_room_mappings 只按
                       group 映射房间。

                       所以颁奖卡的 #awPeople 会是空的。要显示队员名，需要先
                       有一条 person 事件的来源（导入 Contest Data，或在
                       EventFeedService 里接 OJ 的队伍详情接口）。届时把它
                       解析成字符串数组塞这里即可 —— 内核已按「每人一条、
                       教练名以 (coach) 结尾」消费（见 resolverKernel.ts
                       的 awPeople 渲染）。 */
                    "members", List.of()));
        }

        // Same comparison chain as the frontend: solved, penalty, last AC, frozen tie order.
        List<String> initialOrder = new ArrayList<>(teamIds);
        initialOrder.sort((a, b) -> {
            long[] sa = scoreOf(results, a, problemOrder);
            long[] sb = scoreOf(results, b, problemOrder);
            int c = Long.compare(sb[0], sa[0]);
            if (c != 0) {
                return c;
            }
            c = Long.compare(sa[1], sb[1]);
            if (c != 0) {
                return c;
            }
            c = Long.compare(sa[2], sb[2]);
            if (c != 0) return c;
            return teamName(teams, a).compareTo(teamName(teams, b));
        });
        List<String> finalOrder = new ArrayList<>(initialOrder);
        finalOrder.sort((a, b) -> {
            long[] sa = scoreOf(finalResults, a, problemOrder), sb = scoreOf(finalResults, b, problemOrder);
            int c = Long.compare(sb[0], sa[0]);
            if (c == 0) c = Long.compare(sa[1], sb[1]);
            if (c == 0) c = Long.compare(sa[2], sb[2]);
            return c != 0 ? c : Integer.compare(initialOrder.indexOf(a), initialOrder.indexOf(b));
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contest", linkedMap(
                "name", firstNonBlank(str(contest.get("name")), contestName, "Contest"),
                "subtitle", contestName == null ? "" : contestName,
                // duration 是 "H:MM:SS" 字符串，转成分钟供内核计算
                "duration", reltimeMinutes(str(contest.get("duration"))), "penaltyTime", penaltyTime));
        out.put("problems", problemOrder);
        out.put("teams", teamOut);
        out.put("initialOrder", initialOrder);
        out.put("results", results);
        out.put("finalResults", finalResults);
        out.put("finalOrder", finalOrder);
        out.put("pending", pending);
        out.put("firstToSolve", ftsOut);

        if (freezeEnabled && pending.isEmpty()) {
            warnings.add("已设置冻结期，但冻结期内没有任何提交 —— 滚榜只有镜头扫榜，没有揭晓步骤");
        }
        return new AssembleResult(out, warnings, freezeEnabled, pending.size());
    }

    // ==================== 辅助 ====================

    /**
     * 每队每题的结果格。fts 由首杀回填阶段统一设置。
     *
     * <p><b>time 用分钟</b>（内核 resolverKernel.ts 的罚时公式
     * {@code time + 20*(attempts-1)} 期望分钟；ICPC 榜单也按分钟显示）。
     * event feed 里的 contest_time 是「H:MM:SS」字符串，这里已在调用前
     * 换算成秒，所以再除 60。
     */
    private static Map<String, Object> newCell(int attempts, long timeSec,
                                               String status, boolean fts) {
        return linkedMap("status", status, "attempts", attempts,
                "time", timeSec / 60, "fts", fts);
    }

    private static Map<String, Object> pendingItem(String team, String problem,
                                                   int attempts, long timeSec, boolean solved) {
        return linkedMap("team", team, "problem", problem,
                "attempts", attempts, "time", timeSec / 60, "solved", solved);
    }

    /** 队伍得分：{解题数, 总罚时}。罚时与 ICPC 一致：每题 time + 20×(attempts−1)。 */
    @SuppressWarnings("unchecked")
    private static long[] scoreOf(Map<String, Object> results, String teamId, List<String> problems) {
        long solved = 0, penalty = 0, lastSolve = -1;
        Map<String, Object> row = results.get(teamId) instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        for (String p : problems) {
            Object c = row.get(p);
            if (!(c instanceof Map<?, ?> cm)) {
                continue;
            }
            Map<String, Object> cell = (Map<String, Object>) cm;
            if ("SOLVED".equals(str(cell.get("status")))) {
                solved++;
                // cell.time 已是分钟（newCell 里换算过）
                penalty += cell.containsKey("penalty") ? longOf(cell.get("penalty"))
                        : longOf(cell.get("time")) + 20L * (longOf(cell.get("attempts")) - 1);
                lastSolve = Math.max(lastSolve, longOf(cell.get("time")));
            }
        }
        return new long[]{ solved, penalty, lastSolve };
    }

    private static String problemIdToLabel(String pid, Map<String, Map<String, Object>> problems) {
        if (problems.containsKey(pid)) {
            return str(problems.get(pid).get("label"));
        }
        return pid;
    }

    private static String teamName(Map<String, Map<String, Object>> teams, String tid) {
        Map<String, Object> t = teams.get(tid);
        return t == null ? tid : firstNonBlank(str(t.get("name")), str(t.get("display_name")), tid);
    }

    /** 队名简称：取首个空格前的部分（颁奖屏的 monogram 用） */
    private static String shortLabel(String full) {
        if (full == null || full.isBlank()) {
            return "?";
        }
        String s = full.strip();
        int sp = s.indexOf(' ');
        String head = sp > 0 ? s.substring(0, sp) : s;
        return head.length() > 6 ? head.substring(0, 4) : head;
    }

    /** "H:MM:SS(.sss)" → 秒 */
    private static long contestTimeSeconds(String rel) {
        if (rel == null || rel.isBlank()) {
            return 0L;
        }
        String s = rel.strip();
        String[] parts = s.split(":");
        try {
            if (parts.length == 3) {
                return (long) (Double.parseDouble(parts[0]) * 3600
                        + Double.parseDouble(parts[1]) * 60
                        + Double.parseDouble(parts[2]));
            }
            if (parts.length == 2) {
                return (long) (Double.parseDouble(parts[0]) * 60 + Double.parseDouble(parts[1]));
            }
            return (long) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** "H:MM:SS(.sss)" → 分钟（内核的 contest.duration 用） */
    private static int reltimeMinutes(String rel) {
        return (int) (contestTimeSeconds(rel) / 60);
    }

    /** ISO-8601 → epoch 毫秒；无法解析返回 0 */
    private static long parseIsoMs(String iso) {
        if (iso == null || iso.isBlank() || "null".equals(iso)) {
            return 0L;
        }
        try {
            return java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli();
        } catch (Exception e) {
            try {
                return java.time.LocalDateTime.parse(iso)
                        .atZone(java.time.ZoneOffset.ofHours(8)).toInstant().toEpochMilli();
            } catch (Exception e2) {
                return 0L;
            }
        }
    }

    private static String preview(String s) {
        return s.length() <= 60 ? s : s.substring(0, 60) + "…";
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static int intOf(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return o == null ? 0 : Integer.parseInt(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static long longOf(Object o) {
        if (o instanceof Number n) {
            return n.longValue();
        }
        try {
            return o == null ? 0 : (long) Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String firstNonBlank(String... vals) {
        for (String v : vals) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return vals.length > 0 ? vals[vals.length - 1] : null;
    }

    private static Map<String, Object> linkedMap(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }
}
