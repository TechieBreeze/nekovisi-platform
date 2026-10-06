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
 *       区间的提交，每条占一个步数，<b>无论最终是否 AC</b>。教练要一条条念过去。</li>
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

        // ── 5. 每队每题的结果 + 待揭晓队列 ──
        Map<String, Object> results = new LinkedHashMap<>();
        List<Map<String, Object>> pending = new ArrayList<>();
        // 题号 → 首杀（队 + 用时），最后统一算
        Map<String, long[]> firstSolve = new LinkedHashMap<>();   // problem -> [contestTimeSec, teamIdx]

        // 先按 team id 稳定排序（保证 results 的 key 顺序 = 榜单初始顺序的 tiebreak）
        List<String> teamIds = new ArrayList<>(teams.keySet());
        teamIds.sort(Comparator.naturalOrder());

        for (String tid : teamIds) {
            Map<String, Object> row = new LinkedHashMap<>();
            for (String pid : problemOrder) {
                row.put(pid, null);
            }
            results.put(tid, row);
        }

        // 逐条提交累积：attempts 计数 + 首个 AC 的 contest_time
        for (Map.Entry<String, Map<String, Object>> e : submissions.entrySet()) {
            String subId = e.getKey();
            Map<String, Object> sub = e.getValue();
            String tid = str(sub.get("team_id"));
            String pid = problemIdToLabel(str(sub.get("problem_id")), problems);
            if (!results.containsKey(tid) || !problemOrder.contains(pid)) {
                warnings.add("提交 " + subId + " 引用了不存在的队伍或题目"
                        + "（team_id=" + tid + ", problem_id=" + pid + "），已忽略");
                continue;
            }
            // contest_time 是比赛相对秒数（ICPC 规范）。内核要的是**分钟**，
            // 两者在这里统一：timeSec 保持秒（与冻结边界同基准），
            // 写进 cell 时再除 60。
            long timeSec = contestTimeSeconds(str(sub.get("contest_time")));
            boolean inFreeze = freezeEnabled && timeSec >= frozenAtSec && timeSec <= endedAtSec;

            @SuppressWarnings("unchecked")
            Map<String, Object> jr = results.get(tid) instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : null;
            if (jr == null) {
                continue;
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> cell = jr.get(pid) instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : null;

            // 尝试次数：所有提交都算（ICPC 罚时 = 20 × (尝试次数 − 1)）
            int attempts = cell == null ? 1 : intOf(cell.get("attempts")) + 1;
            // 该题是否已 AC（AC 之后的失败提交不再改变状态，但 Resolver 仍会揭晓）
            boolean alreadySolved = cell != null && "SOLVED".equals(str(cell.get("status")));

            List<Map<String, Object>> js = judgementsBySubmission.get(subId);
            if (js == null || js.isEmpty()) {
                // 无 judgement = OJ 侧未判完。若在冻结期内，仍算一次待揭晓（失败）
                if (inFreeze) {
                    jr.put(pid, newCell(attempts, timeSec, "PENDING", false));
                    pending.add(pendingItem(tid, pid, attempts, timeSec, false));
                } else if (cell == null) {
                    jr.put(pid, newCell(attempts, timeSec, "FAILED", false));
                }
                continue;
            }

            for (Map<String, Object> j : js) {
                String jt = str(j.get("judgement_type_id"));
                boolean ac = "AC".equals(jt) || "correct".equalsIgnoreCase(jt)
                        || Boolean.TRUE.equals(j.get("correct"));
                boolean penalised = penaltyJudgementTypes.containsKey(jt);

                if (inFreeze) {
                    /* 冻结期内提交 = 待揭晓。状态先记 PENDING，等揭晓时再定
                       SOLVED / FAILED —— 这正是滚榜的素材。
                       注意：**失败的也要进队列**（教练要念）。

                       fts 一律留 false：这一格还没揭晓，提前标首杀等于剧透。

                       但 **firstSolve 必须记**：冻结期内的 AC 也可能是全场
                       首个 AC（即「封榜后一血」）。内核要靠 firstToSolve
                       在揭晓瞬间判一血停顿，否则这题滚榜全程一个一血都不发
                       （实测 120 队数据：K/L/M 三题封榜后零一血停顿）。
                       分工：firstSolve = 事实（谁先 AC），
                             results[].fts = 当前榜面（★ 只给已揭晓的格）。 */
                    jr.put(pid, newCell(attempts, timeSec, "PENDING", false));
                    pending.add(pendingItem(tid, pid, attempts, timeSec, ac));
                    if (ac) {
                        long[] cur = firstSolve.get(pid);
                        if (cur == null || timeSec < cur[0]) {
                            firstSolve.put(pid, new long[]{ timeSec, teamIds.indexOf(tid) });
                        }
                    }
                } else if (ac) {
                    if (!alreadySolved) {
                        jr.put(pid, newCell(attempts, timeSec, "SOLVED", false));
                        long[] cur = firstSolve.get(pid);
                        if (cur == null || timeSec < cur[0]) {
                            firstSolve.put(pid, new long[]{ timeSec, teamIds.indexOf(tid) });
                        }
                    }
                } else if (penalised) {
                    if (!alreadySolved) {
                        jr.put(pid, newCell(attempts, timeSec, "FAILED", false));
                    }
                }
                // 既非 AC 也非罚分（如 CE/ Compilation Error）→ 记一次尝试但不改状态
                else if (cell == null) {
                    jr.put(pid, newCell(attempts, timeSec, "FAILED", false));
                }
            }
        }

        // ── 6. 首杀标记回填 ──
        // 只回填**冻结前**已揭晓的首杀。封榜后的 AC 由内核在揭晓时判定 ——
        // 官方 ResolverLogic 也是这么做的（dts 的 ftsGiven 初始只含封榜前的）。
        Map<String, Object> ftsOut = new LinkedHashMap<>();
        firstSolve.forEach((pid, v) -> {
            if (v[0] < 0) {
                return;
            }
            String tid = teamIds.get((int) v[1]);
            @SuppressWarnings("unchecked")
            Map<String, Object> cell = ((Map<String, Object>) results.get(tid)).get(pid) instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : null;
            /* ★ 该题若因**冻结期内的提交**被置成 PENDING（步骤 5 的 inFreeze 分支
               会 newCell(..., "PENDING", false) 覆盖掉），榜面现在还是蓝的，
               不能预先标 ★ —— 否则剧透，且内核的 award 判定会和榜面对不上。
               但 firstToSolve 仍要保留这一条：它是「谁先 AC」的权威来源，
               内核要靠它在揭晓瞬间判一血（官方 Resolver 也是这么做的）。
               两者的分工：firstToSolve = 事实；results[].fts = 当前榜面。 */
            if (cell != null && !"PENDING".equals(str(cell.get("status")))) {
                cell.put("fts", true);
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

        // 初始名次：按 (解题数 desc, 罚时 asc, 队名) —— 与内核 standing() 一致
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
            return teamName(teams, a).compareTo(teamName(teams, b));
        });

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("contest", linkedMap(
                "name", firstNonBlank(str(contest.get("name")), contestName, "Contest"),
                "subtitle", contestName == null ? "" : contestName,
                // duration 是 "H:MM:SS" 字符串，转成分钟供内核计算
                "duration", reltimeMinutes(str(contest.get("duration")))));
        out.put("problems", problemOrder);
        out.put("teams", teamOut);
        out.put("initialOrder", initialOrder);
        out.put("results", results);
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
        long solved = 0, penalty = 0;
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
                penalty += longOf(cell.get("time")) + 20L * (longOf(cell.get("attempts")) - 1);
            }
        }
        return new long[]{ solved, penalty };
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
