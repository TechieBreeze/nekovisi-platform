package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.model.Contest;
import com.contesthelper.model.OjConfig;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Event Feed 生成服务 — 生成 ICPC Contest API 标准的 NDJSON event feed 文件。
 *
 * 从 OJ 适配器拉取数据，生成 Resolver 可读的 NDJSON event feed。
 * 输出路径：data/{contest_id}/resolver/event-feed.ndjson
 * 对应 Python services/event_feed.py。
 */
@Service
public class EventFeedService {

    /** JSON 序列化器：紧凑、UTF-8 原始输出 — 对应 json.dumps(..., ensure_ascii=False, separators=(",", ":")) */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** ISO-8601 秒级格式化（固定数值时区偏移，如 +08:00）— 对应 _format_iso_datetime */
    private static final DateTimeFormatter ISO_SECONDS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssxxx");

    /** 无时区时间默认使用的时区偏移（+08:00）— 对应 timezone(timedelta(hours=8)) */
    private static final ZoneOffset CN_OFFSET = ZoneOffset.ofHours(8);

    /** 相对时间规范化正则（支持负号，如赛前测试提交 -0:05:10.000） — 对应 _parse_reltime_to_timedelta */
    private static final Pattern RELTIME_PATTERN = Pattern.compile("(-)?(\\d+):(\\d{2}):(\\d{2})\\.(\\d{3})");

    /** 本地结束时间判定允许的轻微时钟偏差（秒），避免刚好到结束时刻因几秒钟偏差被误判为未结束 */
    private static final long END_TIME_CLOCK_SKEW_SECONDS = 5L;

    private final AppProperties props;
    private final ContestRepository contestRepository;
    private final OjConfigRepository ojConfigRepository;
    private final OjScoreboardFactory adapterFactory;
    private ScoreboardService scoreboardService;

    @org.springframework.beans.factory.annotation.Autowired
    public void setScoreboardService(ScoreboardService scoreboardService) {
        this.scoreboardService = scoreboardService;
    }

    public EventFeedService(AppProperties props, ContestRepository contestRepository,
                            OjConfigRepository ojConfigRepository, OjScoreboardFactory adapterFactory) {
        this.props = props;
        this.contestRepository = contestRepository;
        this.ojConfigRepository = ojConfigRepository;
        this.adapterFactory = adapterFactory;
    }

    // ==================== 数据结构 ====================

    /** write_event_feed 的返回结果 — 对应 EventFeedBuildResult dataclass */
    @Getter
    @Setter
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class EventFeedBuildResult {
        private Path path;
        @Builder.Default
        private String content = "";
        @Builder.Default
        private List<String> warnings = new ArrayList<>();
        private boolean testMode = false;
        private boolean finalizedSnapshot = false;
        @Builder.Default
        private String finalizedSource = ""; // "oj_state" | "user_confirmed_snapshot" | "test_only"
        private int discardedUnjudgedCount = 0;
        /** A 修复：冻结时刻（contest time 秒）。0 = 无冻结期。 */
        private long freezeAtContestTimeSec = 0L;
        /** A 修复：是否启用了冻结期（freezeAtContestTimeSec > 0）。 */
        private boolean freezeEnabled = false;
        /** A 修复：因冻结而被隐藏、留给滚榜逐步揭晓的提交数。 */
        private int hiddenForResolveCount = 0;
    }

    /** render_event_feed 的轻量返回类型：仅返回生成的文本与派生元数据 — 对应 RenderResult dataclass */
    public record RenderResult(String content, List<String> warnings, boolean testMode,
                               boolean finalizedSnapshot, String finalizedSource,
                               int discardedUnjudgedCount,
                               long freezeAtContestTimeSec, boolean freezeEnabled,
                               int hiddenForResolveCount) {
        public RenderResult {
            if (warnings == null) {
                warnings = List.of();
            }
        }
    }

    /** _build_event_feed_content 的返回载体 — 对应 Python 元组 (content, result) */
    private record BuildOutcome(String content, EventFeedBuildResult result) {
    }

    // ==================== 时间辅助函数 ====================

    /**
     * 规范化相对时间为 [-]H:MM:SS.sss 格式 — 对应 _normalize_reltime。
     * 输入 "5:00:00" → "5:00:00.000"；输入 "-0:05:10.1" → "-0:05:10.100"；输入 null/空 → "0:00:00.000"。
     */
    static String normalizeReltime(String t) {
        if (t == null || t.isBlank()) {
            return "0:00:00.000";
        }
        String s = t.strip();
        boolean negative = s.startsWith("-");
        if (negative) {
            s = s.substring(1).strip();
        }
        // 分离毫秒部分
        String mainPart;
        String msPart;
        int dotIdx = s.lastIndexOf('.');
        if (dotIdx >= 0) {
            mainPart = s.substring(0, dotIdx);
            String ms = s.substring(dotIdx + 1);
            // 补齐到 3 位（对应 ms_part[:3].ljust(3, "0")）
            if (ms.length() >= 3) {
                msPart = ms.substring(0, 3);
            } else {
                StringBuilder sb = new StringBuilder(ms);
                while (sb.length() < 3) {
                    sb.append('0');
                }
                msPart = sb.toString();
            }
        } else {
            mainPart = s;
            msPart = "000";
        }

        String[] parts = mainPart.split(":");
        int h, min, sec;
        if (parts.length == 3) {
            h = Math.abs(parseLenientInt(parts[0]));
            min = Math.abs(parseLenientInt(parts[1]));
            sec = Math.abs(parseLenientInt(parts[2]));
        } else if (parts.length == 2) {
            h = Math.abs(parseLenientInt(parts[0]));
            min = Math.abs(parseLenientInt(parts[1]));
            sec = 0;
        } else {
            return "0:00:00.000";
        }
        boolean nonZero = h != 0 || min != 0 || sec != 0 || !"000".equals(msPart);
        String prefix = (negative && nonZero) ? "-" : "";
        return String.format("%s%d:%02d:%02d.%s", prefix, h, min, sec, msPart);
    }

    /** 将 [-]H:MM:SS.sss 格式的相对时间解析为 Duration — 对应 _parse_reltime_to_timedelta */
    static Duration parseReltimeToDuration(String t) {
        String normalized = normalizeReltime(t);
        Matcher m = RELTIME_PATTERN.matcher(normalized);
        if (!m.matches()) {
            return Duration.ZERO;
        }
        boolean negative = m.group(1) != null;
        long h = Long.parseLong(m.group(2));
        long min = Long.parseLong(m.group(3));
        long sec = Long.parseLong(m.group(4));
        long ms = Long.parseLong(m.group(5));
        Duration d = Duration.ofHours(h).plusMinutes(min).plusSeconds(sec).plusMillis(ms);
        return negative ? d.negated() : d;
    }

    /** 解析 ISO 8601 时间字符串为 OffsetDateTime — 对应 _parse_iso_datetime */
    static OffsetDateTime parseIsoDatetime(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String v = s.strip();
        // Python fromisoformat 兼容空格分隔，这里统一替换为 T
        if (v.indexOf('T') < 0) {
            v = v.replace(' ', 'T');
        }
        try {
            return OffsetDateTime.parse(v);
        } catch (DateTimeParseException e1) {
            try {
                return LocalDateTime.parse(v).atOffset(CN_OFFSET);
            } catch (DateTimeParseException e2) {
                try {
                    return LocalDate.parse(v).atStartOfDay().atOffset(CN_OFFSET);
                } catch (DateTimeParseException e3) {
                    return null;
                }
            }
        }
    }

    /** 格式化 datetime 为 ISO 8601 字符串（秒级，固定时区偏移）— 对应 _format_iso_datetime */
    static String formatIsoDatetime(OffsetDateTime dt) {
        return dt.truncatedTo(ChronoUnit.SECONDS).format(ISO_SECONDS);
    }

    /** 将 start_time（ISO 8601）+ contest_time（相对时间）→ 绝对时间字符串 — 对应 _add_time_to_datetime */
    static String addTimeToDatetime(String startTimeStr, String contestTime) {
        OffsetDateTime startDt = parseIsoDatetime(startTimeStr);
        if (startDt == null) {
            return null;
        }
        Duration delta = parseReltimeToDuration(contestTime);
        return formatIsoDatetime(startDt.plus(delta));
    }

    // ==================== 内部辅助 ====================

    /** 获取 OJ 配置 — 对应 _get_oj_config */
    private OjConfig getOjConfig(Contest contest) {
        if (contest.getOjConfigId() == null) {
            throw new IllegalArgumentException("比赛未关联 OJ 配置");
        }
        return ojConfigRepository.findById(contest.getOjConfigId())
                .orElseThrow(() -> new IllegalArgumentException("OJ 配置不存在"));
    }

    /** 获取适配器实例 — 对应 get_scoreboard_adapter */
    private OjScoreboardBase.OjScoreboardAdapter adapterFor(OjConfig ojConfig) {
        return adapterFactory.getScoreboardAdapter(ojConfig.getOjType());
    }

    /** 从组织名称文本派生 org id — 对应 _derive_org_id（SHA-1 hex 前 10 位） */
    static String deriveOrgId(String orgText) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] digest = md.digest(orgText.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return "org-" + sb.substring(0, 10);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 不可用", e);
        }
    }

    /** 将 submission status 映射为 judgement_type_id — 对应 _map_status_to_judgement_type */
    static String mapStatusToJudgementType(String status) {
        if ("correct".equals(status)) {
            return "AC";
        }
        if ("incorrect".equals(status)) {
            return "WA";
        }
        return null;
    }

    // ==================== 核心函数 ====================

    /** 生成 ICPC Contest API 标准的 NDJSON event feed 文件 — 对应 write_event_feed */
    public EventFeedBuildResult writeEventFeed(Long contestId, boolean testMode,
                                               List<Map<String, Object>> groups,
                                               Map<String, String> teamGroups,
                                               List<Map<String, Object>> awards,
                                               List<OjScoreboardBase.SubmissionRun> mockSubmissions,
                                               OjScoreboardBase.RawScoreboardData rawScoreboard) {
        BuildOutcome out = buildEventFeedContent(contestId, testMode, groups, teamGroups,
                awards, mockSubmissions, rawScoreboard, false);

        Path outputDir = props.dataDirPath().resolve(String.valueOf(contestId)).resolve("resolver");
        try {
            Files.createDirectories(outputDir);
        } catch (IOException e) {
            throw new RuntimeException("创建 event feed 目录失败: " + outputDir, e);
        }
        Path outputPath = outputDir.resolve("event-feed.ndjson");
        try {
            Files.writeString(outputPath, out.content(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("写入 event feed 失败: " + outputPath, e);
        }
        out.result().setPath(outputPath);
        return out.result();
    }

    /** 生成 event feed NDJSON 文本与派生元数据，不写盘 — 对应 render_event_feed */
    public RenderResult renderEventFeed(Long contestId, boolean testMode,
                                        List<Map<String, Object>> groups,
                                        Map<String, String> teamGroups,
                                        List<Map<String, Object>> awards,
                                        List<OjScoreboardBase.SubmissionRun> mockSubmissions,
                                        OjScoreboardBase.RawScoreboardData rawScoreboard) {
        return renderEventFeed(contestId, testMode, groups, teamGroups, awards, mockSubmissions, rawScoreboard, false);
    }

    /** 生成 event feed NDJSON 文本与派生元数据（可选 allowPending 应急跳过未判赛内提交）。 */
    public RenderResult renderEventFeed(Long contestId, boolean testMode,
                                        List<Map<String, Object>> groups,
                                        Map<String, String> teamGroups,
                                        List<Map<String, Object>> awards,
                                        List<OjScoreboardBase.SubmissionRun> mockSubmissions,
                                        OjScoreboardBase.RawScoreboardData rawScoreboard,
                                        boolean allowPending) {
        BuildOutcome out = buildEventFeedContent(contestId, testMode, groups, teamGroups,
                awards, mockSubmissions, rawScoreboard, allowPending);
        EventFeedBuildResult result = out.result();
        List<String> warnings = result.getWarnings() == null ? List.of() : result.getWarnings();
        return new RenderResult(
                out.content(),
                List.copyOf(warnings),
                result.isTestMode(),
                result.isFinalizedSnapshot(),
                result.getFinalizedSource(),
                result.getDiscardedUnjudgedCount(),
                result.getFreezeAtContestTimeSec(),
                result.isFreezeEnabled(),
                result.getHiddenForResolveCount());
    }

    /**
     * 控制器便捷重载：给定已拉取的 raw scoreboard，渲染 event feed 文本与元数据。
     * 返回 Map（key 与 Python RenderResult 字段一致），供上层直接读取 content / warnings。
     */
    public Map<String, Object> renderEventFeed(Long contestId, OjScoreboardBase.RawScoreboardData raw) {
        return renderEventFeed(contestId, raw, false);
    }

    /**
     * 控制器便捷重载：支持 allowPending 应急跳过未判的赛内提交。
     */
    public Map<String, Object> renderEventFeed(Long contestId, OjScoreboardBase.RawScoreboardData raw,
                                               boolean allowPending) {
        List<Map<String, Object>> groups = null;
        Map<String, String> teamGroups = null;
        if (scoreboardService != null) {
            if (raw == null) raw = scoreboardService.fetchScoreboardFromOj(contestId, false);
            Contest contest = contestRepository.findById(contestId).orElseThrow();
            var mapping = scoreboardService.buildTeamGroupMapping(contest, new ArrayList<>(raw.teams().keySet()));
            Set<String> starredGroups = scoreboardService.getStarredGroups(contest);
            groups = new ArrayList<>();
            teamGroups = new LinkedHashMap<>();
            Map<String, String> groupIds = new LinkedHashMap<>();
            for (String name : mapping.groupNames()) {
                String id = "g-" + java.util.UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8));
                Map<String, Object> gObj = new LinkedHashMap<>();
                gObj.put("id", id);
                gObj.put("name", name);
                if (starredGroups.contains(name)) {
                    gObj.put("starred", true);
                }
                groups.add(gObj);
                groupIds.put(name, id);
            }
            for (var entry : mapping.teamGroupMap().entrySet()) {
                if (groupIds.containsKey(entry.getValue())) teamGroups.put(entry.getKey(), groupIds.get(entry.getValue()));
            }
        }
        RenderResult r = renderEventFeed(contestId, false, groups, teamGroups, null, null, raw, allowPending);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("content", r.content());
        m.put("warnings", r.warnings());
        m.put("test_mode", r.testMode());
        m.put("finalized_snapshot", r.finalizedSnapshot());
        m.put("finalized_source", r.finalizedSource());
        m.put("discarded_unjudged_count", r.discardedUnjudgedCount());
        // A 修复：冻结期信息 —— 前端用于提示"可揭晓 N 步"、无冻结期时给出可操作的告警
        m.put("freeze_enabled", r.freezeEnabled());
        m.put("freeze_at_contest_time_sec", r.freezeAtContestTimeSec());
        m.put("hidden_for_resolve_count", r.hiddenForResolveCount());
        return m;
    }
    /**
     * 构建 event feed NDJSON 文本与 build 过程产生的元数据，不落盘 — 对应 _build_event_feed_content。
     * 被 writeEventFeed / renderEventFeed 共享；对事件流生成逻辑的任何修改都必须保证两条调用路径产出完全一致。
     */
    private BuildOutcome buildEventFeedContent(Long contestId, boolean testMode,
                                               List<Map<String, Object>> groups,
                                               Map<String, String> teamGroups,
                                               List<Map<String, Object>> awards,
                                               List<OjScoreboardBase.SubmissionRun> mockSubmissions,
                                               OjScoreboardBase.RawScoreboardData rawScoreboard,
                                               boolean allowPending) {
        EventFeedBuildResult result = EventFeedBuildResult.builder().testMode(testMode).build();
        List<String> events = new ArrayList<>();

        // 1. 查询本地 Contest 和 OJ 配置
        Contest contest = contestRepository.findById(contestId)
                .orElseThrow(() -> new IllegalArgumentException("比赛不存在"));
        if (contest.getOjContestId() == null || contest.getOjContestId().isBlank()) {
            throw new IllegalArgumentException("比赛未关联 OJ 比赛 ID");
        }
        OjConfig ojConfig = getOjConfig(contest);
        OjScoreboardBase.OjScoreboardAdapter adapter = adapterFor(ojConfig);

        // 2. 通过适配器获取 scoreboard（或使用外部传入的数据）
        OjScoreboardBase.RawScoreboardData raw;
        if (rawScoreboard != null) {
            raw = rawScoreboard;
        } else {
            raw = adapter.fetchScoreboard(ojConfig.getBaseUrl(), ojConfig.getUsername(),
                    ojConfig.getPassword(), contest.getOjContestId(), false);
        }

        // 3. 通过适配器获取 submissions（或使用外部传入的 mock 数据）
        List<OjScoreboardBase.SubmissionRun> submissions;
        if (mockSubmissions != null) {
            submissions = mockSubmissions;
        } else {
            submissions = adapter.fetchSubmissions(ojConfig.getBaseUrl(), ojConfig.getUsername(),
                    ojConfig.getPassword(), contest.getOjContestId());
        }

        // 4. 获取 organizations 和 judgement-types
        List<Map<String, Object>> organizations = adapter.fetchOrganizations(
                ojConfig.getBaseUrl(), ojConfig.getUsername(), ojConfig.getPassword(), contest.getOjContestId());
        List<Map<String, Object>> judgementTypes = adapter.fetchJudgementTypes(
                ojConfig.getBaseUrl(), ojConfig.getUsername(), ojConfig.getPassword(), contest.getOjContestId());

        // 5. 获取 state
        Map<String, Object> ojState = adapter.fetchState(
                ojConfig.getBaseUrl(), ojConfig.getUsername(), ojConfig.getPassword(), contest.getOjContestId());

        // --- 生成事件 ---

        // EVENT 1: contest
        String durationStr = normalizeReltime(contest.getDuration());
        String freezeStr = normalizeReltime(contest.getFreezeDuration());
        Map<String, Object> contestData = linkedMap(
                "id", contest.getOjContestId(),
                "name", contest.getName(),
                "duration", durationStr,
                "scoreboard_freeze_duration", freezeStr,
                "penalty_time", contest.getPenaltyTime());
        events.add(makeEvent("contest", null, contestData));

        // EVENT 2: state
        Map<String, Object> stateData = buildStateData(contest, ojState, raw.state(), testMode, result);
        if (stateData == null) {
            // 硬失败：正式模式下无法确定 finalized
            throw new IllegalArgumentException("无法确定比赛 finalized 状态，请确认比赛已结束或使用测试模式");
        }
        events.add(makeEvent("state", null, stateData));

        // EVENT 3: judgement-types
        for (Map<String, Object> jt : judgementTypes) {
            events.add(makeEvent("judgement-types", String.valueOf(jt.get("id")), jt));
        }

        // EVENT 4: languages（固定 unknown）
        Map<String, Object> langData = linkedMap(
                "id", "unknown",
                "name", "Unknown",
                "extensions", List.of());
        events.add(makeEvent("languages", "unknown", langData));

        // EVENT 5: organizations
        Map<String, String> orgIdMap = buildOrganizations(events, organizations, raw.teams());

        // EVENT 5.5: groups（可选，在 organizations 之后、problems 之前）
        Set<String> starredGroupNames = scoreboardService != null
                ? scoreboardService.getStarredGroups(contest) : Set.of();
        Set<String> starredGroupIds = new LinkedHashSet<>();
        if (groups != null) {
            for (Map<String, Object> grp : groups) {
                String gid = String.valueOf(grp.get("id"));
                String gname = grp.get("name") == null ? "" : String.valueOf(grp.get("name")).trim();
                boolean isStarred = Boolean.TRUE.equals(grp.get("starred"))
                        || (!gname.isEmpty() && starredGroupNames.contains(gname));
                Map<String, Object> gData = linkedMap("id", grp.get("id"), "name", grp.get("name"));
                if (isStarred) {
                    gData.put("starred", true);
                    starredGroupIds.add(gid);
                }
                events.add(makeEvent("groups", gid, gData));
            }
        }

        // EVENT 6: problems
        int ordinal = 1;
        for (OjScoreboardBase.ScoreboardProblem prob : raw.problems()) {
            Map<String, Object> probData = linkedMap("id", prob.label(), "label", prob.label(),
                    "name", prob.name(), "ordinal", ordinal);
            if (prob.color() != null && !prob.color().isBlank()) {
                probData.put("rgb", prob.color());
            }
            events.add(makeEvent("problems", prob.label(), probData));
            ordinal++;
        }

        // EVENT 7: teams
        for (Map.Entry<String, OjScoreboardBase.ScoreboardTeam> entry : raw.teams().entrySet()) {
            String tid = entry.getKey();
            OjScoreboardBase.ScoreboardTeam team = entry.getValue();
            String orgId = orgIdMap.get(tid);
            Map<String, Object> teamData = new LinkedHashMap<>();
            teamData.put("id", tid);
            teamData.put("name", firstNonBlank(team.name(), team.displayName(), tid));
            teamData.put("display_name", firstNonBlank(team.displayName(), team.name(), tid));
            teamData.put("organization_id", orgId);
            if (team.hidden()) {
                teamData.put("hidden", true);
            }
            if (teamGroups != null && teamGroups.containsKey(tid)) {
                String gid = teamGroups.get(tid);
                teamData.put("group_ids", List.of(gid));
                if (starredGroupIds.contains(gid)) {
                    teamData.put("starred", true);
                }
            }
            events.add(makeEvent("teams", tid, teamData));
        }

        // EVENT 8 & 9: submissions + judgements
        String effectiveStartTime = firstNonBlank(
                stateData.get("started") == null ? null : String.valueOf(stateData.get("started")),
                contest.getStartTime());
        Duration effectiveDuration = resolveEffectiveDuration(stateData, contest);
        buildSubmissionsAndJudgements(events, submissions, contest, raw, testMode, result,
                effectiveDuration, effectiveStartTime, allowPending);

        // EVENT 10: awards（可选，在 judgements 之后）
        if (awards != null) {
            for (Map<String, Object> award : awards) {
                events.add(makeEvent("awards", String.valueOf(award.get("id")),
                        linkedMap("id", award.get("id"), "citation", award.get("citation"),
                                "team_ids", award.get("team_ids"))));
            }
        }

        // 7. 聚合文本（不写盘）
        String content = String.join("\n", events) + "\n";
        result.setContent(content);
        return new BuildOutcome(content, result);
    }

    /** 生成单行 NDJSON 事件 — 对应 _make_event */
    private String makeEvent(String eventType, String eventId, Map<String, Object> data) {
        Map<String, Object> event = new LinkedHashMap<>();
        event.put("type", eventType);
        event.put("id", eventId);
        event.put("op", "create");
        event.put("data", data);
        try {
            return MAPPER.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new RuntimeException("序列化事件失败: " + eventType, e);
        }
    }

    /**
     * 构建 state 事件数据 — 对应 _build_state_data。
     * 优先使用 OJ 返回的 state（包括已结束但尚未 Finalize 的状态）；仅在 OJ 未返回结束状态时才回退到 Contest 本地配置推导。
     * 正式模式下若比赛尚未结束且无法确定结束状态，返回 null 表示硬失败。
     */
    private Map<String, Object> buildStateData(Contest contest, Map<String, Object> ojState,
                                               OjScoreboardBase.ScoreboardState scoreboardState,
                                               boolean testMode, EventFeedBuildResult result) {
        // 1. 优先使用 OJ 返回的已 Finalize state
        if (ojState != null && truthy(ojState.get("finalized"))) {
            result.setFinalizedSnapshot(true);
            result.setFinalizedSource("oj_state");
            return linkedMap(
                    "started", ojState.get("started"),
                    "frozen", ojState.get("frozen"),
                    "ended", ojState.get("ended"),
                    "finalized", ojState.get("finalized"));
        }

        // 2. 尝试从 scoreboard_state 获取已 Finalize state
        if (scoreboardState != null && truthy(scoreboardState.finalized())) {
            result.setFinalizedSnapshot(true);
            result.setFinalizedSource("oj_state");
            return linkedMap(
                    "started", scoreboardState.started(),
                    "frozen", scoreboardState.frozen(),
                    "ended", scoreboardState.ended(),
                    "finalized", scoreboardState.finalized());
        }

        // 3. OJ 已标记比赛结束（state.ended 非空），但尚未手动 Finalize：
        // 优先采信 OJ 的 started/frozen/ended，避免因本地未同步开赛时间或时钟偏差导致赛后滚榜拉取失败。
        String ojStarted = firstNonBlank(
                ojState != null && truthy(ojState.get("started")) ? String.valueOf(ojState.get("started")) : null,
                scoreboardState != null ? scoreboardState.started() : null);
        String ojFrozen = firstNonBlank(
                ojState != null && truthy(ojState.get("frozen")) ? String.valueOf(ojState.get("frozen")) : null,
                scoreboardState != null ? scoreboardState.frozen() : null);
        String ojEnded = firstNonBlank(
                ojState != null && truthy(ojState.get("ended")) ? String.valueOf(ojState.get("ended")) : null,
                scoreboardState != null ? scoreboardState.ended() : null);

        if (ojEnded != null && !ojEnded.isBlank()) {
            String effectiveStarted = firstNonBlank(ojStarted, contest.getStartTime());
            String effectiveFrozen = ojFrozen;
            if (effectiveFrozen == null || effectiveFrozen.isBlank()) {
                OffsetDateTime endedDt = parseIsoDatetime(ojEnded);
                Duration freezeDelta = parseReltimeToDuration(contest.getFreezeDuration());
                if (endedDt != null && !freezeDelta.isZero() && !freezeDelta.isNegative()) {
                    OffsetDateTime startedDt = parseIsoDatetime(effectiveStarted);
                    OffsetDateTime candidateFrozen = endedDt.minus(freezeDelta);
                    if (startedDt == null || !candidateFrozen.isBefore(startedDt)) {
                        effectiveFrozen = formatIsoDatetime(candidateFrozen);
                    }
                }
            }
            Map<String, Object> stateData = new LinkedHashMap<>();
            stateData.put("started", effectiveStarted);
            stateData.put("frozen", (effectiveFrozen == null || effectiveFrozen.isBlank()) ? null : effectiveFrozen);
            stateData.put("ended", ojEnded);
            stateData.put("finalized", null);
            result.setFinalizedSnapshot(false);
            result.setFinalizedSource(testMode ? "test_only" : "oj_ended_unfinalized");
            result.getWarnings().add("比赛已结束，但 OJ 尚未审定终榜（未 Finalize）；已使用 OJ 结束状态生成快照，不能作为正式归档");
            return stateData;
        }

        // 4. 从 Contest 配置推导（本地 startTime 缺失时可借用 OJ 的 started）
        OffsetDateTime startDt = parseIsoDatetime(firstNonBlank(contest.getStartTime(), ojStarted));
        if (startDt != null) {
            Duration durationDelta = parseReltimeToDuration(contest.getDuration());
            Duration freezeDelta = parseReltimeToDuration(contest.getFreezeDuration());

            OffsetDateTime endedDt = startDt.plus(durationDelta);
            if (!testMode && endedDt.isAfter(OffsetDateTime.now().plusSeconds(END_TIME_CLOCK_SKEW_SECONDS))) return null;
            boolean freezeEnabled = !freezeDelta.isZero() && !freezeDelta.isNegative();
            OffsetDateTime frozenDt = freezeEnabled ? endedDt.minus(freezeDelta) : null;

            Map<String, Object> stateData = new LinkedHashMap<>();
            stateData.put("started", formatIsoDatetime(startDt));
            stateData.put("frozen", frozenDt != null ? formatIsoDatetime(frozenDt) : null);
            stateData.put("ended", formatIsoDatetime(endedDt));
            stateData.put("finalized", null);
            result.setFinalizedSnapshot(false);
            result.setFinalizedSource(testMode ? "test_only" : "ended_unfinalized");
            result.getWarnings().add("比赛已结束，但 OJ 尚未审定终榜；本快照仅用于预览，不能作为正式归档");
            return stateData;
        }

        // 5. 无法推导
        if (testMode) {
            result.setFinalizedSnapshot(false);
            result.setFinalizedSource("test_only");
            // 测试模式下 state 可以不完整
            return linkedMap("started", ojStarted, "frozen", null, "ended", null, "finalized", null);
        }

        // 正式模式硬失败
        return null;
    }

    /** 优先以 state 中的实际起止跨度作为有效赛程时长，缺失时回退到本地 Contest.duration。 */
    private static Duration resolveEffectiveDuration(Map<String, Object> stateData, Contest contest) {
        if (stateData != null) {
            OffsetDateTime s = parseIsoDatetime(stateData.get("started") == null ? null : String.valueOf(stateData.get("started")));
            OffsetDateTime e = parseIsoDatetime(stateData.get("ended") == null ? null : String.valueOf(stateData.get("ended")));
            if (s != null && e != null) {
                Duration d = Duration.between(s, e);
                if (!d.isNegative() && !d.isZero()) {
                    return d;
                }
            }
        }
        return parseReltimeToDuration(contest.getDuration());
    }

    /** 构建 organizations 事件并返回 team_id → org_id 映射 — 对应 _build_organizations */
    private Map<String, String> buildOrganizations(List<String> events,
                                                   List<Map<String, Object>> organizations,
                                                   Map<String, OjScoreboardBase.ScoreboardTeam> teams) {
        Map<String, String> orgIdMap = new LinkedHashMap<>(); // team_id -> org_id

        if (organizations != null && !organizations.isEmpty()) {
            // DOMjudge 适配器返回了 organizations，直接使用
            Set<String> orgSet = new LinkedHashSet<>();
            for (Map<String, Object> org : organizations) {
                Object idObj = org.get("id");
                String orgId = idObj != null ? String.valueOf(idObj) : "";
                if (!orgId.isEmpty() && !orgSet.contains(orgId)) {
                    orgSet.add(orgId);
                    Object nameObj = org.get("name");
                    String name = nameObj != null ? String.valueOf(nameObj) : orgId;
                    events.add(makeEvent("organizations", orgId,
                            linkedMap("id", orgId, "name", name)));
                }
            }

            // 建立 team → org 映射（从 team 的 organization 字段匹配）
            for (Map.Entry<String, OjScoreboardBase.ScoreboardTeam> entry : teams.entrySet()) {
                String tid = entry.getKey();
                OjScoreboardBase.ScoreboardTeam team = entry.getValue();
                String teamOrg = team.organization();
                if (teamOrg != null && !teamOrg.isBlank()) {
                    // 尝试在 organizations 中找到匹配的
                    boolean matched = false;
                    for (Map<String, Object> org : organizations) {
                        String oid = String.valueOf(org.get("id"));
                        Object nameObj = org.get("name");
                        String oname = nameObj != null ? String.valueOf(nameObj) : null;
                        if (oid.equals(teamOrg) || (oname != null && oname.equals(teamOrg))) {
                            orgIdMap.put(tid, oid);
                            matched = true;
                            break;
                        }
                    }
                    if (!matched) {
                        // organization 字段本身可能就是 org_id
                        orgIdMap.put(tid, teamOrg);
                    }
                } else {
                    orgIdMap.put(tid, null);
                }
            }
        } else {
            // 从 teams 的 organization 文本派生
            Map<String, String> derivedOrgs = new LinkedHashMap<>(); // org_text -> org_id
            for (Map.Entry<String, OjScoreboardBase.ScoreboardTeam> entry : teams.entrySet()) {
                String tid = entry.getKey();
                OjScoreboardBase.ScoreboardTeam team = entry.getValue();
                String orgText = (team.organization() == null ? "" : team.organization()).strip();
                if (orgText.isEmpty()) {
                    orgIdMap.put(tid, null);
                    continue;
                }
                if (!derivedOrgs.containsKey(orgText)) {
                    String orgId = deriveOrgId(orgText);
                    derivedOrgs.put(orgText, orgId);
                    events.add(makeEvent("organizations", orgId,
                            linkedMap("id", orgId, "name", orgText)));
                }
                orgIdMap.put(tid, derivedOrgs.get(orgText));
            }
        }

        return orgIdMap;
    }

    /**
     * 生成 submissions 和 judgements 事件 — 对应 _build_submissions_and_judgements。
     * 按 contest_time 排序。正式模式下所有 submission 必须有 judgement。
     *
     * <p><b>冻结期语义（A 修复，2026-10-04）</b>：滚榜（Resolver / 本地引擎）的全部意义在于
     * "逐步揭晓冻结期内的提交"。若给每条提交都生成 judgement，Resolver 会报
     * {@code Resolving 0 pending submissions} —— 没有任何事可揭晓，滚榜是空转。
     * 因此：<b>冻结时刻及之后的提交不生成 judgement</b>（保持 pending），冻结点之前的照常判定。
     * 冻结时刻 = started + duration − freeze_duration；freeze 为空或 ≤0 时视为无冻结期
     * （此时全部提交照常判定，属于"不滚榜只出终榜"场景）。
     */
    private void buildSubmissionsAndJudgements(List<String> events,
                                               List<OjScoreboardBase.SubmissionRun> submissions,
                                               Contest contest,
                                               OjScoreboardBase.RawScoreboardData raw,
                                               boolean testMode,
                                               EventFeedBuildResult result) {
        buildSubmissionsAndJudgements(events, submissions, contest, raw, testMode, result,
                parseReltimeToDuration(contest.getDuration()), contest.getStartTime(), false);
    }

    private void buildSubmissionsAndJudgements(List<String> events,
                                               List<OjScoreboardBase.SubmissionRun> submissions,
                                               Contest contest,
                                               OjScoreboardBase.RawScoreboardData raw,
                                               boolean testMode,
                                               EventFeedBuildResult result,
                                               Duration effectiveDuration,
                                               String effectiveStartTime,
                                               boolean allowPending) {
        // 按 contest_time 排序（稳定排序，与 Python sorted 一致）
        List<OjScoreboardBase.SubmissionRun> sortedSubs = new ArrayList<>(submissions);
        sortedSubs.sort(Comparator.comparing(s -> parseReltimeToDuration(s.contestTime())));

        // 建立有效 team_id 和 problem_id 集合用于引用完整性校验（必须先于 pending 统计执行）
        Set<String> validTeamIds = raw.teams().keySet();
        Set<String> validProblemIds = raw.problems().stream()
                .map(OjScoreboardBase.ScoreboardProblem::label)
                .collect(Collectors.toSet());
        Map<String, String> problemIdToLabel = raw.problems().stream()
                .collect(Collectors.toMap(OjScoreboardBase.ScoreboardProblem::id,
                        OjScoreboardBase.ScoreboardProblem::label, (a, b) -> a, LinkedHashMap::new));

        Duration durationDelta = (effectiveDuration != null && !effectiveDuration.isNegative() && !effectiveDuration.isZero())
                ? effectiveDuration
                : parseReltimeToDuration(contest.getDuration());
        boolean hasValidDuration = durationDelta != null && !durationDelta.isNegative() && !durationDelta.isZero();

        // 预过滤：剔除无效引用、赛前负时间、赛后 too-late（DOMjudge admin /submissions 会返回迟交，但 /judgements 永远不返回其判定）
        // 以及隐藏队伍（裁判/测试队）的未判提交，避免它们污染 pending 计数导致正式滚榜被误杀。
        record NormalizedSubmission(OjScoreboardBase.SubmissionRun run, String problemId, Duration relTime, int originalIndex) {
        }
        List<NormalizedSubmission> validSubs = new ArrayList<>(sortedSubs.size());
        int preContestSkipped = 0;
        int tooLateSkipped = 0;
        int hiddenPendingSkipped = 0;

        for (int i = 0; i < sortedSubs.size(); i++) {
            OjScoreboardBase.SubmissionRun sub = sortedSubs.get(i);
            String subIdForMsg = (sub.submissionId() == null || sub.submissionId().isBlank())
                    ? String.valueOf(i) : sub.submissionId();

            if (!validTeamIds.contains(sub.teamId())) {
                result.getWarnings().add("Submission " + subIdForMsg + ": team_id '" + sub.teamId()
                        + "' 不在队伍列表中，已跳过");
                continue;
            }

            String problemId = sub.problemId();
            if (!validProblemIds.contains(problemId)) {
                if (problemIdToLabel.containsKey(problemId)) {
                    problemId = problemIdToLabel.get(problemId);
                } else {
                    result.getWarnings().add("Submission " + subIdForMsg + ": problem_id '"
                            + sub.problemId() + "' 不在题目列表中，已跳过");
                    continue;
                }
            }

            Duration relTime = parseReltimeToDuration(sub.contestTime());
            if (relTime.isNegative()) {
                preContestSkipped++;
                continue;
            }
            if (hasValidDuration) {
                int cmpEnd = relTime.compareTo(durationDelta);
                if (cmpEnd > 0 || (cmpEnd == 0 && "pending".equals(sub.status()))) {
                    tooLateSkipped++;
                    continue;
                }
            }

            OjScoreboardBase.ScoreboardTeam team = raw.teams().get(sub.teamId());
            if ("pending".equals(sub.status()) && team != null && team.hidden()) {
                hiddenPendingSkipped++;
                continue;
            }

            validSubs.add(new NormalizedSubmission(sub, problemId, relTime, i));
        }

        if (tooLateSkipped > 0) {
            result.getWarnings().add("已自动忽略 " + tooLateSkipped + " 条赛后迟交（too-late）提交");
        }
        if (preContestSkipped > 0) {
            result.getWarnings().add("已自动忽略 " + preContestSkipped + " 条赛前测试提交");
        }
        if (hiddenPendingSkipped > 0) {
            result.getWarnings().add("已忽略隐藏队伍（如裁判/测试队）的 " + hiddenPendingSkipped + " 条未判题提交");
        }

        // 校验：仅对赛内、可见参赛队的有效提交检查 pending
        long pendingCount = validSubs.stream().filter(ns -> "pending".equals(ns.run().status())).count();
        if (!testMode && !allowPending && pendingCount > 0) {
            throw new IllegalArgumentException(
                    "正式模式下有 " + pendingCount + " 个赛内有效提交尚未判题完成（若测评机已空闲，请检查 DOMjudge 是否开启了 verification_required）；"
                            + "可等待判题完成后重试，或使用「忽略未判提交」应急拉取");
        }
        if (!testMode && allowPending && pendingCount > 0) {
            result.getWarnings().add("应急模式：已忽略 " + pendingCount + " 条尚未判题的赛内提交，请待判题全部完成后重新拉取正式终榜");
        }

        // A 修复：算出冻结时刻。freeze 为空/≤0 → 无冻结期（freezeEnabled=false），全部提交照常判定。
        // 注意：不能用 freezeAtSec==0 当"无冻结期"的哨兵 —— contest time 为 0 的提交
        // （开场瞬间就提交）会与它混淆，导致该提交被误判为冻结内。必须用显式 boolean。
        Duration freezeDelta = parseReltimeToDuration(contest.getFreezeDuration());
        boolean freezeEnabled = !freezeDelta.isZero() && !freezeDelta.isNegative();
        long freezeAtSec = 0L;
        if (freezeEnabled) {
            // 冻结点不得早于 0，也不得晚于结束时刻
            freezeAtSec = Math.max(0L, durationDelta.getSeconds() - freezeDelta.getSeconds());
        }
        result.setFreezeAtContestTimeSec(freezeAtSec);
        result.setFreezeEnabled(freezeEnabled);

        // 计数冻结期内提交（用于 UI 提示"可揭晓 N 步"）
        int hiddenCount = 0;
        if (freezeEnabled) {
            for (NormalizedSubmission ns : validSubs) {
                if (!"pending".equals(ns.run().status()) && ns.relTime().getSeconds() >= freezeAtSec) {
                    hiddenCount++;
                }
            }
        }
        result.setHiddenForResolveCount(hiddenCount);
        result.setDiscardedUnjudgedCount((int) pendingCount);

        for (NormalizedSubmission ns : validSubs) {
            OjScoreboardBase.SubmissionRun sub = ns.run();
            if (!testMode && allowPending && "pending".equals(sub.status())) {
                // 应急模式下直接跳过未判题的赛内提交，避免下游滚榜/Resolver 读到无判定记录而报错
                continue;
            }

            // submission id
            String subId = (sub.submissionId() == null || sub.submissionId().isBlank())
                    ? "sub-" + ns.originalIndex() : sub.submissionId();
            String contestTimeStr = normalizeReltime(sub.contestTime());

            // 计算绝对时间
            String absTime = addTimeToDatetime(effectiveStartTime, sub.contestTime());

            Map<String, Object> subData = new LinkedHashMap<>();
            subData.put("id", subId);
            subData.put("team_id", sub.teamId());
            subData.put("problem_id", ns.problemId());
            subData.put("language_id", "unknown");
            subData.put("contest_time", contestTimeStr);
            if (absTime != null) {
                subData.put("time", absTime);
            }
            events.add(makeEvent("submissions", subId, subData));

            // judgement 事件：<b>全量给出</b>，包括冻结期内的提交。
            //
            // <b>2026-10-04 修正</b>：第一版修复曾把冻结期内的 judgement 删掉（让它们保持 pending），
            // 实测这是错的 —— ICPC Resolver 的 pending 判定<b>不看 judgement 是否缺失</b>，
            // 而<b>只看 state.frozen 时间戳</b>：落在 [frozen, ended] 区间的提交才是待揭晓的。
            //
            // 删 judgement 的实测后果（两条路都走不通）：
            //   <pre>
            //   E Could not load complete contest
            //   E 6 unjudged submissions! Use --test if running against an incomplete contest
            //   E Test mode cannot be used on contests that are finalized.   ← 改 finalized=null 后
            //   </pre>
            // 即：finalized 要求"全部已判定"，缺 judgement 直接拒收；而 --test 又拒收 finalized。
            //
            // <b>正确做法</b>：judgement 全量 + state.frozen 正确 → Resolver 自行算出 pending。
            // 参见 verify：Resolving 2 pending submissions out of the 13 total submissions。
            if ("pending".equals(sub.status())) {
                // OJ 侧尚未判题完成（test 模式可能）：无最终结果，不生成 judgement
                continue;
            }

            // 确定 judgement_type_id
            String jtId = sub.judgementTypeId();
            if (jtId == null || jtId.isBlank()) {
                jtId = mapStatusToJudgementType(sub.status());
            }
            if (jtId == null || jtId.isBlank()) {
                // 无法确定 verdict，用 status 本身作为 fallback
                jtId = (sub.status() == null || sub.status().isBlank())
                        ? "WA" : sub.status().toUpperCase(Locale.ROOT);
            }

            // judgement id
            String jId = (sub.judgementId() == null || sub.judgementId().isBlank())
                    ? "judgement-" + subId : sub.judgementId();

            Map<String, Object> jData = new LinkedHashMap<>();
            jData.put("id", jId);
            jData.put("submission_id", subId);
            jData.put("judgement_type_id", jtId);
            jData.put("start_contest_time", contestTimeStr);
            jData.put("end_contest_time", contestTimeStr);
            if (absTime != null) {
                jData.put("start_time", absTime);
                jData.put("end_time", absTime);
            }
            events.add(makeEvent("judgements", jId, jData));
        }
    }

    // ==================== 取值辅助 ====================

    /** 宽松整型解析（容忍首尾空白）— 对应 Python int(str.strip()) */
    private static int parseLenientInt(String s) {
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Python 真值语义（None/空串/0/空集合为假） */
    private static boolean truthy(Object o) {
        if (o == null) {
            return false;
        }
        if (o instanceof Boolean b) {
            return b;
        }
        if (o instanceof Number n) {
            return n.doubleValue() != 0;
        }
        if (o instanceof String s) {
            return !s.isBlank();
        }
        if (o instanceof Map<?, ?> m) {
            return !m.isEmpty();
        }
        if (o instanceof java.util.Collection<?> c) {
            return !c.isEmpty();
        }
        return true;
    }

    /** 返回第一个非空字符串（对应 Python "a or b or c"） */
    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return values.length > 0 ? values[values.length - 1] : null;
    }

    /** 按插入顺序构建 Map（允许 null 值，key 与 Python dict 完全一致） */
    private static Map<String, Object> linkedMap(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return m;
    }
}
