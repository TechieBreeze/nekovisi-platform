package com.contesthelper.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 滚榜数据装配服务 —— 把 ICPC event feed（NDJSON）转为 RollBoard 标准格式（rollboard/1）。
 *
 * <p><b>核心契约（rollboard/1）</b>：
 * <ul>
 *   <li>{@code schema}: {@code "rollboard/1"}</li>
 *   <li>{@code meta}: 比赛标题、起止/封榜时间、时长与封榜相对秒数、罚时分钟、奖项配置等</li>
 *   <li>{@code problems}: {@code [{id, label, name, color}]}（按 ordinal 升序，保留题目气球色）</li>
 *   <li>{@code teams}: {@code [{id, name, org, orgShort, logo, group, starred, hidden}]}（完整榜单，含零提交队伍）</li>
 *   <li>{@code frozen}: 封榜瞬间可见的各队各题状态（含封榜前已公开的一血，绝不剧透封榜后结果）</li>
 *   <li>{@code submissions}: 封榜期内待揭晓的原始提交列表（按时间与提交号排序，含失败与非罚时提交，跳过封榜前已 AC 的重复提交）</li>
 * </ul>
 *
 * <p>纯函数式组装，不访问数据库、不发网络请求；同时提供 {@link #computeFinalRanking(Map)}
 * 和 {@link #computeFinalScores(Map)} 供奖牌计算与归档终榜一致性校验共用。
 */
@Service
public class RollcallDataAssembler {

    public static final String SCHEMA = "rollboard/1";

    private static final Set<String> DEFAULT_NO_PENALTY_VERDICTS = Set.of(
            "AC", "CE", "PE", "SE", "IR", "SV", "DQ", "PENDING", "JE", "NO"
    );

    private final ObjectMapper mapper;

    public RollcallDataAssembler(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** 组装结果：rollboard/1 数据本体 + 诊断告警 + 封榜状态 + 待揭晓提交数。 */
    public record AssembleResult(Map<String, Object> data, List<String> warnings,
                                 boolean freezeEnabled, int pendingCount) {
    }

    /** 终榜重算后的单队成绩，与 RollBoard 引擎 {@code rankTeams} 完全同口径。 */
    public record TeamFinalScore(String teamId, String name, String org, String group,
                                 boolean starred, int solved, long penaltyMin, long lastSolveSec) {
    }

    /**
     * 从 event feed NDJSON 组装 rollboard/1 播放台数据。
     *
     * @param ndjson      EventFeedService 产出的 NDJSON 全文
     * @param contestName 比赛名（feed 缺省时兜底）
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

        // ── 2. 按事件类型归集 ──
        Map<String, Object> contest = null;
        Map<String, Object> state = null;
        Map<String, Boolean> judgementPenaltyMap = new LinkedHashMap<>();
        Map<String, Map<String, Object>> problems = new LinkedHashMap<>();
        Map<String, Map<String, Object>> teams = new LinkedHashMap<>();
        Map<String, Map<String, Object>> orgs = new LinkedHashMap<>();
        Map<String, String> groups = new LinkedHashMap<>();
        Set<String> starredGroupIds = new java.util.LinkedHashSet<>();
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
                    if (id != null && data.containsKey("penalty")) {
                        judgementPenaltyMap.put(id.toUpperCase(Locale.ROOT), Boolean.TRUE.equals(data.get("penalty")));
                    }
                }
                case "problems" -> problems.put(id, data);
                case "teams" -> teams.put(id, data);
                case "organizations" -> orgs.put(id, data);
                case "groups" -> {
                    groups.put(id, firstNonBlank(str(data.get("name")), id));
                    if (Boolean.TRUE.equals(data.get("starred"))) {
                        starredGroupIds.add(id);
                    }
                }
                case "submissions" -> submissions.put(id, data);
                case "judgements" -> judgementsBySubmission
                        .computeIfAbsent(str(data.get("submission_id")), k -> new ArrayList<>())
                        .add(data);
                default -> { /* languages / awards 等按需忽略 */ }
            }
        }

        if (contest == null) {
            throw new IllegalArgumentException("event feed 缺少 contest 事件");
        }
        if (teams.isEmpty()) {
            throw new IllegalArgumentException("event feed 缺少 teams 事件");
        }

        // ── 3. 题目列表：按 ordinal 升序，保留气球色 ──
        List<Map<String, Object>> problemOut = new ArrayList<>();
        List<String> problemLabels = new ArrayList<>();
        problems.values().stream()
                .sorted(Comparator.comparingInt(p -> intOf(p.get("ordinal"))))
                .forEach(p -> {
                    String label = firstNonBlank(str(p.get("label")), str(p.get("id")));
                    String name = firstNonBlank(str(p.get("name")), label);
                    String color = firstNonBlank(str(p.get("rgb")), str(p.get("color")), "");
                    problemLabels.add(label);
                    problemOut.add(linkedMap(
                            "id", label,
                            "label", label,
                            "name", name,
                            "color", color));
                });
        if (problemOut.isEmpty()) {
            warnings.add("event feed 没有 problems 事件，滚榜将只有队伍没有题目格");
        }

        // ── 4. 冻结边界（换算为相对开赛秒数） ──
        String startedAt = state == null ? null : str(state.get("started"));
        String frozenAt = state == null ? null : str(state.get("frozen"));
        String endedAt = state == null ? null : str(state.get("ended"));
        long startedMs = parseIsoMs(startedAt);
        long frozenMs = parseIsoMs(frozenAt);
        long endedMs = parseIsoMs(endedAt);

        long durationSec = contestTimeSeconds(str(contest.get("duration")));
        if (durationSec <= 0 && startedMs > 0 && endedMs > startedMs) {
            durationSec = (endedMs - startedMs) / 1000;
        }
        if (durationSec <= 0) {
            durationSec = 18000L;
        }
        long frozenAtSec = startedMs > 0 && frozenMs > 0 ? (frozenMs - startedMs) / 1000 : -1;
        long endedAtSec = startedMs > 0 && endedMs > 0 ? (endedMs - startedMs) / 1000 : -1;
        boolean freezeEnabled = frozenAtSec >= 0 && endedAtSec > frozenAtSec;
        if (!freezeEnabled) {
            warnings.add("本次滚榜没有可揭晓的提交：state.frozen 未设置或不在 (frozen, ended) 区间内"
                    + "（started=" + startedAt + ", frozen=" + frozenAt + ", ended=" + endedAt
                    + "）。若要滚榜，请在比赛设置里填写冻结时长（freeze_duration），"
                    + "或确认这场比赛确实没有封榜期。");
        }

        int penaltyMin = contest.containsKey("penalty_time")
                ? Math.max(0, intOf(contest.get("penalty_time"))) : 20;

        // ── 5. 队伍列表（完整榜单，含零提交队伍） ──
        List<String> teamIds = new ArrayList<>(teams.keySet());
        teamIds.sort(Comparator.naturalOrder());

        List<Map<String, Object>> teamOut = new ArrayList<>();
        for (String tid : teamIds) {
            Map<String, Object> t = teams.get(tid);
            String orgId = str(t.get("organization_id"));
            String orgName = "";
            String orgShort = "";
            if (orgId != null && !orgId.isBlank()) {
                Map<String, Object> orgData = orgs.get(orgId);
                if (orgData != null) {
                    orgName = firstNonBlank(str(orgData.get("formal_name")), str(orgData.get("name")), orgId);
                    orgShort = firstNonBlank(str(orgData.get("shortname")), str(orgData.get("name")), "");
                } else {
                    orgName = orgId;
                }
            }
            String group = "";
            boolean starredByGroup = false;
            if (t.get("group_ids") instanceof List<?> groupIds && !groupIds.isEmpty()) {
                String gid = str(groupIds.get(0));
                group = groups.getOrDefault(gid, gid == null ? "" : gid);
                for (Object rawGid : groupIds) {
                    if (starredGroupIds.contains(str(rawGid))) {
                        starredByGroup = true;
                        break;
                    }
                }
            }
            boolean hidden = Boolean.TRUE.equals(t.get("hidden"));
            boolean starred = Boolean.TRUE.equals(t.get("starred")) || starredByGroup;
            teamOut.add(linkedMap(
                    "id", tid,
                    "name", firstNonBlank(str(t.get("display_name")), str(t.get("name")), tid),
                    "org", orgName,
                    "orgShort", orgShort,
                    "logo", firstNonBlank(str(t.get("logo")), ""),
                    "group", group,
                    "starred", starred,
                    "hidden", hidden));
        }

        // ── 6. 构建封榜瞬间 frozen 与封榜后待揭晓 submissions ──
        Map<String, Map<String, Map<String, Object>>> frozen = new LinkedHashMap<>();
        for (String tid : teamIds) {
            Map<String, Map<String, Object>> row = new LinkedHashMap<>();
            for (String pid : problemLabels) {
                row.put(pid, blankCell());
            }
            frozen.put(tid, row);
        }

        List<Map<String, Object>> pendingSubmissions = new ArrayList<>();
        Map<String, Long> fastestAcSec = new LinkedHashMap<>();

        List<Map.Entry<String, Map<String, Object>>> orderedSubs = new ArrayList<>(submissions.entrySet());
        orderedSubs.sort((a, b) -> {
            long ta = contestTimeSeconds(str(a.getValue().get("contest_time")));
            long tb = contestTimeSeconds(str(b.getValue().get("contest_time")));
            int c = Long.compare(ta, tb);
            return c != 0 ? c : naturalCompare(a.getKey(), b.getKey());
        });

        for (Map.Entry<String, Map<String, Object>> entry : orderedSubs) {
            String subId = entry.getKey();
            Map<String, Object> sub = entry.getValue();
            String tid = str(sub.get("team_id"));
            String pid = problemIdToLabel(str(sub.get("problem_id")), problems);
            if (!frozen.containsKey(tid) || !problemLabels.contains(pid)) {
                warnings.add("提交 " + subId + " 引用了不存在的队伍或题目（team_id=" + tid + ", problem_id=" + pid + "），已忽略");
                continue;
            }
            long timeSec = contestTimeSeconds(str(sub.get("contest_time")));
            if (timeSec < 0) {
                continue;
            }
            if (endedAtSec >= 0 && timeSec > endedAtSec) {
                continue;
            }

            List<Map<String, Object>> js = judgementsBySubmission.getOrDefault(subId, List.of());
            // 最后一条有效且有结果的判定胜出
            Map<String, Object> judgement = null;
            for (Map<String, Object> j : js) {
                if (Boolean.FALSE.equals(j.get("valid"))) {
                    continue;
                }
                if (str(j.get("judgement_type_id")) != null) {
                    judgement = j;
                }
            }
            String rawJt = judgement == null ? null : str(judgement.get("judgement_type_id"));
            boolean ac = "AC".equalsIgnoreCase(rawJt) || "correct".equalsIgnoreCase(rawJt)
                    || (judgement != null && Boolean.TRUE.equals(judgement.get("correct")));
            String verdict = ac ? "AC" : normalizeVerdict(rawJt);
            if (endedAtSec >= 0 && timeSec == endedAtSec && "PENDING".equals(verdict)) {
                continue;
            }
            boolean penalty = !ac && isPenalized(rawJt, verdict, judgementPenaltyMap);

            if (ac) {
                fastestAcSec.merge(pid, timeSec, Math::min);
            }

            Map<String, Object> frozenCell = frozen.get(tid).get(pid);
            boolean solvedBeforeFreeze = Boolean.TRUE.equals(frozenCell.get("solved"));
            boolean inFreeze = freezeEnabled && timeSec >= frozenAtSec;

            if (inFreeze) {
                // 封榜前已 AC 的题目不再进入待揭晓队列，不抹掉已知成绩与首杀
                if (solvedBeforeFreeze) {
                    continue;
                }
                frozenCell.put("pending", intOf(frozenCell.get("pending")) + 1);
                pendingSubmissions.add(linkedMap(
                        "id", subId,
                        "teamId", tid,
                        "problemId", pid,
                        "timeSec", timeSec,
                        "verdict", verdict,
                        "penalty", penalty,
                        "pendingAtFreeze", true));
            } else if (!solvedBeforeFreeze) {
                if (ac) {
                    frozenCell.put("solved", true);
                    frozenCell.put("solveSec", timeSec);
                } else if (!"PENDING".equals(verdict)) {
                    if (penalty) {
                        frozenCell.put("attempts", intOf(frozenCell.get("attempts")) + 1);
                    } else {
                        frozenCell.put("nonPenalty", intOf(frozenCell.get("nonPenalty")) + 1);
                        frozenCell.put("lastFailVerdict", verdict);
                    }
                }
            }
        }

        // 只给封榜前已公开且确实是全场最快 AC 的格子标 firstBlood（绝不剧透封榜后一血）
        for (String tid : teamIds) {
            Map<String, Map<String, Object>> row = frozen.get(tid);
            for (String pid : problemLabels) {
                Map<String, Object> cell = row.get(pid);
                if (Boolean.TRUE.equals(cell.get("solved")) && cell.get("solveSec") != null) {
                    Long fastest = fastestAcSec.get(pid);
                    if (fastest != null && longOf(cell.get("solveSec")) <= fastest) {
                        cell.put("firstBlood", true);
                    }
                }
            }
        }

        // ── 7. 组装 meta 与顶层 rollboard/1 对象 ──
        String title = firstNonBlank(str(contest.get("name")), contestName, "Contest");
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("id", firstNonBlank(str(contest.get("id")), "contest"));
        meta.put("title", title);
        meta.put("subtitle", contestName == null || contestName.equals(title) ? "" : contestName);
        meta.put("sourceType", "nekovisi");
        meta.put("sourceName", "ContestHelper");
        meta.put("contestId", firstNonBlank(str(contest.get("id")), ""));
        meta.put("startTime", startedAt == null ? "" : startedAt);
        meta.put("endTime", endedAt == null ? "" : endedAt);
        meta.put("freezeTime", frozenAt == null ? "" : frozenAt);
        meta.put("durationSec", durationSec);
        meta.put("freezeSec", freezeEnabled ? frozenAtSec : durationSec);
        meta.put("freezeEnabled", freezeEnabled);
        meta.put("penaltyMin", penaltyMin);
        meta.put("medals", linkedMap("gold", 0, "silver", 0, "bronze", 0));
        meta.put("awardPolicyVersion", 2);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schema", SCHEMA);
        out.put("meta", meta);
        out.put("problems", problemOut);
        out.put("teams", teamOut);
        out.put("frozen", frozen);
        out.put("submissions", pendingSubmissions);

        if (freezeEnabled && pendingSubmissions.isEmpty()) {
            warnings.add("已设置冻结期，但冻结期内没有任何提交 —— 滚榜只有镜头扫榜，没有揭晓步骤");
        }
        return new AssembleResult(out, warnings, freezeEnabled, pendingSubmissions.size());
    }

    // ==================== 终榜重算（与 RollBoard 前端引擎同口径） ====================

    /**
     * 按 rollboard/1 规则重放全部待揭晓提交，返回排序后的终榜队伍列表。
     * 同时兼容旧版 Resolver 快照（含 {@code finalResults}）以便平滑迁移。
     */
    @SuppressWarnings("unchecked")
    public static List<TeamFinalScore> computeFinalRanking(Map<String, Object> data) {
        if (data == null) {
            return List.of();
        }
        if (!SCHEMA.equals(data.get("schema")) && data.get("finalResults") instanceof Map<?, ?>) {
            return computeLegacyFinalRanking(data);
        }

        Map<String, Object> meta = data.get("meta") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        int penaltyMin = meta.containsKey("penaltyMin") ? Math.max(0, intOf(meta.get("penaltyMin"))) : 20;
        List<Map<String, Object>> problems = data.get("problems") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        List<Map<String, Object>> teams = data.get("teams") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        Map<String, Object> frozen = data.get("frozen") instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        List<Map<String, Object>> subs = data.get("submissions") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();

        // 复制初始态
        Map<String, Map<String, Map<String, Object>>> state = new LinkedHashMap<>();
        for (Map<String, Object> t : teams) {
            String tid = str(t.get("id"));
            Map<String, Object> fRow = frozen.get(tid) instanceof Map<?, ?> fm ? (Map<String, Object>) fm : Map.of();
            Map<String, Map<String, Object>> row = new LinkedHashMap<>();
            for (Map<String, Object> p : problems) {
                String pid = str(p.get("id"));
                Map<String, Object> c = fRow.get(pid) instanceof Map<?, ?> cm ? (Map<String, Object>) cm : Map.of();
                Map<String, Object> copy = blankCell();
                copy.put("attempts", intOf(c.get("attempts")));
                copy.put("nonPenalty", intOf(c.get("nonPenalty")));
                copy.put("solved", Boolean.TRUE.equals(c.get("solved")));
                copy.put("solveSec", c.get("solveSec") == null ? null : longOf(c.get("solveSec")));
                row.put(pid, copy);
            }
            state.put(tid, row);
        }

        // 按 (timeSec, naturalCompare(id)) 升序重放待揭晓提交
        List<Map<String, Object>> sortedSubs = new ArrayList<>(subs);
        sortedSubs.sort((a, b) -> {
            int c = Long.compare(longOf(a.get("timeSec")), longOf(b.get("timeSec")));
            return c != 0 ? c : naturalCompare(str(a.get("id")), str(b.get("id")));
        });
        for (Map<String, Object> s : sortedSubs) {
            String tid = str(s.get("teamId"));
            String pid = str(s.get("problemId"));
            Map<String, Map<String, Object>> row = state.get(tid);
            if (row == null) continue;
            Map<String, Object> cell = row.get(pid);
            if (cell == null || Boolean.TRUE.equals(cell.get("solved"))) continue;
            String verdict = str(s.get("verdict"));
            if ("AC".equalsIgnoreCase(verdict)) {
                cell.put("solved", true);
                cell.put("solveSec", longOf(s.get("timeSec")));
            } else if (!"PENDING".equalsIgnoreCase(verdict)) {
                if (!Boolean.FALSE.equals(s.get("penalty"))) {
                    cell.put("attempts", intOf(cell.get("attempts")) + 1);
                } else {
                    cell.put("nonPenalty", intOf(cell.get("nonPenalty")) + 1);
                }
            }
        }

        List<TeamFinalScore> ranking = new ArrayList<>(teams.size());
        for (Map<String, Object> t : teams) {
            String tid = str(t.get("id"));
            Map<String, Map<String, Object>> row = state.getOrDefault(tid, Map.of());
            int solved = 0;
            long totalPenalty = 0;
            long lastSolveSec = 0;
            for (Map<String, Object> p : problems) {
                String pid = str(p.get("id"));
                Map<String, Object> c = row.get(pid);
                if (c == null || !Boolean.TRUE.equals(c.get("solved"))) continue;
                long solveSec = longOf(c.get("solveSec"));
                int wrongAttempts = intOf(c.get("attempts"));
                solved++;
                totalPenalty += (solveSec / 60L) + (long) penaltyMin * wrongAttempts;
                lastSolveSec = Math.max(lastSolveSec, solveSec);
            }
            ranking.add(new TeamFinalScore(
                    tid,
                    firstNonBlank(str(t.get("name")), tid),
                    firstNonBlank(str(t.get("org")), ""),
                    firstNonBlank(str(t.get("group")), ""),
                    Boolean.TRUE.equals(t.get("starred")),
                    solved,
                    totalPenalty,
                    lastSolveSec));
        }

        ranking.sort((a, b) -> {
            int c = Integer.compare(b.solved(), a.solved());
            if (c != 0) return c;
            c = Long.compare(a.penaltyMin(), b.penaltyMin());
            if (c != 0) return c;
            c = Long.compare(a.lastSolveSec(), b.lastSolveSec());
            if (c != 0) return c;
            c = Boolean.compare(a.starred(), b.starred());
            if (c != 0) return c;
            return naturalCompare(a.teamId(), b.teamId());
        });
        return ranking;
    }

    /** 按 teamId 索引的终榜成绩映射。 */
    public static Map<String, TeamFinalScore> computeFinalScores(Map<String, Object> data) {
        Map<String, TeamFinalScore> map = new LinkedHashMap<>();
        for (TeamFinalScore score : computeFinalRanking(data)) {
            map.put(score.teamId(), score);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static List<TeamFinalScore> computeLegacyFinalRanking(Map<String, Object> data) {
        Map<String, Object> finals = (Map<String, Object>) data.get("finalResults");
        List<Map<String, Object>> teams = data.get("teams") instanceof List<?> l
                ? (List<Map<String, Object>>) l : List.of();
        Map<String, Object> contest = data.get("contest") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        int penaltyMin = contest.containsKey("penaltyTime") ? Math.max(0, intOf(contest.get("penaltyTime"))) : 20;
        List<TeamFinalScore> out = new ArrayList<>();
        for (Map<String, Object> t : teams) {
            String tid = str(t.get("id"));
            Map<String, Object> cells = finals.get(tid) instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
            int solved = 0;
            long penalty = 0;
            long lastSolveSec = 0;
            for (Object v : cells.values()) {
                if (v instanceof Map<?, ?> c && "SOLVED".equals(c.get("status"))) {
                    solved++;
                    long timeMin = longOf(c.get("time"));
                    long p = c.containsKey("penalty")
                            ? longOf(c.get("penalty"))
                            : timeMin + (long) penaltyMin * Math.max(0L, longOf(c.get("attempts")) - 1L);
                    penalty += p;
                    lastSolveSec = Math.max(lastSolveSec, timeMin * 60L);
                }
            }
            out.add(new TeamFinalScore(
                    tid,
                    firstNonBlank(str(t.get("name")), tid),
                    firstNonBlank(str(t.get("org")), ""),
                    firstNonBlank(str(t.get("group")), ""),
                    false,
                    solved,
                    penalty,
                    lastSolveSec));
        }
        out.sort((a, b) -> {
            int c = Integer.compare(b.solved(), a.solved());
            if (c != 0) return c;
            c = Long.compare(a.penaltyMin(), b.penaltyMin());
            if (c != 0) return c;
            c = Long.compare(a.lastSolveSec(), b.lastSolveSec());
            if (c != 0) return c;
            return naturalCompare(a.teamId(), b.teamId());
        });
        return out;
    }

    // ==================== 辅助 ====================

    private static Map<String, Object> blankCell() {
        Map<String, Object> cell = new LinkedHashMap<>();
        cell.put("attempts", 0);
        cell.put("nonPenalty", 0);
        cell.put("lastFailVerdict", "");
        cell.put("pending", 0);
        cell.put("solved", false);
        cell.put("solveSec", null);
        cell.put("firstBlood", false);
        return cell;
    }

    private static String normalizeVerdict(String rawJt) {
        if (rawJt == null || rawJt.isBlank()) {
            return "PENDING";
        }
        String s = rawJt.strip().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (s) {
            case "AC", "ACCEPTED", "CORRECT", "OK" -> "AC";
            case "WA", "WRONG_ANSWER" -> "WA";
            case "TLE", "TIMELIMIT", "TIME_LIMIT", "TIME_LIMIT_EXCEEDED" -> "TLE";
            case "MLE", "MEMORY_LIMIT", "MEMORY_LIMIT_EXCEEDED" -> "MLE";
            case "RE", "RTE", "RUN_ERROR", "RUNTIME_ERROR" -> "RE";
            case "OLE", "OUTPUT_LIMIT", "OUTPUT_LIMIT_EXCEEDED" -> "OLE";
            case "CE", "COMPILER_ERROR", "COMPILE_ERROR" -> "CE";
            case "PE", "PRESENTATION_ERROR" -> "PE";
            case "NO", "NO_OUTPUT" -> "NO";
            case "SE", "SYSTEM_ERROR" -> "SE";
            case "PENDING", "WAITING", "JUDGING" -> "PENDING";
            default -> s.length() > 12 ? s.substring(0, 12) : s;
        };
    }

    private static boolean isPenalized(String rawJt, String normalizedVerdict, Map<String, Boolean> jtPenaltyMap) {
        if (rawJt != null) {
            Boolean explicit = jtPenaltyMap.get(rawJt.strip().toUpperCase(Locale.ROOT));
            if (explicit != null) {
                return explicit;
            }
        }
        Boolean explicitNorm = jtPenaltyMap.get(normalizedVerdict);
        if (explicitNorm != null) {
            return explicitNorm;
        }
        return !DEFAULT_NO_PENALTY_VERDICTS.contains(normalizedVerdict);
    }

    private static String problemIdToLabel(String pid, Map<String, Map<String, Object>> problems) {
        if (pid != null && problems.containsKey(pid)) {
            return firstNonBlank(str(problems.get(pid).get("label")), pid);
        }
        return pid;
    }

    /** 与 JS localeCompare(en, numeric:true, sensitivity:'base') 对齐的自然比较 */
    public static int naturalCompare(String a, String b) {
        String sa = a == null ? "" : a;
        String sb = b == null ? "" : b;
        int ia = 0, ib = 0, la = sa.length(), lb = sb.length();
        while (ia < la && ib < lb) {
            char ca = sa.charAt(ia);
            char cb = sb.charAt(ib);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int ja = ia, jb = ib;
                while (ja < la && Character.isDigit(sa.charAt(ja))) ja++;
                while (jb < lb && Character.isDigit(sb.charAt(jb))) jb++;
                String na = sa.substring(ia, ja).replaceFirst("^0+(?!$)", "");
                String nb = sb.substring(ib, jb).replaceFirst("^0+(?!$)", "");
                if (na.length() != nb.length()) return Integer.compare(na.length(), nb.length());
                int cmp = na.compareTo(nb);
                if (cmp != 0) return cmp;
                ia = ja;
                ib = jb;
            } else {
                char lca = Character.toLowerCase(ca);
                char lcb = Character.toLowerCase(cb);
                if (lca != lcb) return Character.compare(lca, lcb);
                ia++;
                ib++;
            }
        }
        return Integer.compare(la - ia, lb - ib);
    }

    /** "[-]H:MM:SS(.sss)" → 秒（支持负号，如赛前测试提交） */
    private static long contestTimeSeconds(String rel) {
        if (rel == null || rel.isBlank()) {
            return 0L;
        }
        String s = rel.strip();
        boolean negative = s.startsWith("-");
        if (negative) {
            s = s.substring(1).strip();
        }
        String[] parts = s.split(":");
        try {
            double secs;
            if (parts.length == 3) {
                secs = Double.parseDouble(parts[0]) * 3600
                        + Double.parseDouble(parts[1]) * 60
                        + Double.parseDouble(parts[2]);
            } else if (parts.length == 2) {
                secs = Double.parseDouble(parts[0]) * 60 + Double.parseDouble(parts[1]);
            } else {
                secs = Double.parseDouble(s);
            }
            long val = (long) Math.floor(secs);
            return negative ? -val : val;
        } catch (NumberFormatException e) {
            return 0L;
        }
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
