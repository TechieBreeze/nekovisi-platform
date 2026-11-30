package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.model.OjConfig;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.http.HttpResponse;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.*;

/**
 * DOMjudge 比赛创建与管理服务 — 对应 services/domjudge_contest.py。
 *
 * <p>主要功能：
 * - createOrUpdateDomjudgeContest() → 创建/更新比赛
 * - buildContestJson()              → 转换为 DOMjudge 特定的请求格式
 * - Web 表单操作（API 不支持 PUT）  → 通过 DomjudgeWebClient 更新时间配置
 */
@Service
public class DomjudgeContestService {

    private static final Logger log = LoggerFactory.getLogger(DomjudgeContestService.class);

    private static final DateTimeFormatter DJ_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");
    private static final DateTimeFormatter WEB_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /**
     * 无时区输入的固定解释时区 —— 刻意不用 ZoneId.systemDefault()。
     * 集训赛场景下前端传的就是 Asia/Shanghai 墙钟时间；若依赖 JVM 默认时区，
     * 容器 TZ 一变（如迁到 UTC 机房），同一场比赛推给 DJ 的时间会整体偏移，
     * 且没有任何报错。
     */
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    private final DomjudgeClient domjudge;
    private final DomjudgeWebClientFactory webClientFactory;
    private final ContestRepository contests;
    private final OjConfigRepository ojConfigs;
    private final ObjectMapper mapper = new ObjectMapper();

    public DomjudgeContestService(DomjudgeClient domjudge,
                                  DomjudgeWebClientFactory webClientFactory,
                                  ContestRepository contests,
                                  OjConfigRepository ojConfigs) {
        this.domjudge = domjudge;
        this.webClientFactory = webClientFactory;
        this.contests = contests;
        this.ojConfigs = ojConfigs;
    }

    /** 将 ISO 时间字符串转为 DOMjudge 接受的格式（YYYY-MM-DDTHH:MM:SS+00:00）— 对应 _format_time_for_dj */
    public String formatTimeForDj(String isoStr) {
        return formatIso(isoStr, false);
    }

    /** 将 ISO 时间字符串转为 DOMjudge Web 编辑页面接受的格式（YYYY-MM-DD HH:MM:SS Asia/Shanghai）— 对应 _format_time_for_web */
    public String formatTimeForWeb(String isoStr) {
        return formatIso(isoStr, true);
    }

    private String formatIso(String isoStr, boolean web) {
        if (isoStr == null || isoStr.isBlank()) {
            return null;
        }
        String s = isoStr.trim().replace(' ', 'T');
        try {
            if (s.endsWith("Z")) {
                OffsetDateTime dt = Instant.parse(s).atOffset(ZoneOffset.UTC);
                return web ? WEB_TIME.format(dt.atZoneSameInstant(SHANGHAI)) + " Asia/Shanghai" : DJ_TIME.format(dt) + "+00:00";
            }
            // 归一化 +0000 → +00:00（Java 的 OffsetDateTime 需要冒号）
            s = s.replaceAll("([+-]\\d{2})(\\d{2})$", "$1:$2");
            try {
                OffsetDateTime dt = OffsetDateTime.parse(s);
                return web ? WEB_TIME.format(dt.atZoneSameInstant(SHANGHAI)) + " Asia/Shanghai" : DJ_TIME.format(dt) + dt.getOffset().getId();
            } catch (DateTimeParseException e1) {
                // 无时区的本地时间。后端契约：前端传的时间就是 Asia/Shanghai 墙钟时间
                // （东华集训赛场景），不以 JVM systemDefault 为准 —— 容器 TZ 一变，
                // 同一场比赛推给 DJ 的时间就会整体偏移。
                LocalDateTime dt = LocalDateTime.parse(s);
                ZonedDateTime zdt = dt.atZone(SHANGHAI);
                // Round 9 fix：DJ API 9.0 拒无 tz 的 start_time，必须带 +08:00
                String tz = web ? " " + SHANGHAI.getId() : zdt.getOffset().getId();
                return (web ? WEB_TIME : DJ_TIME).format(zdt) + tz;
            }
        } catch (DateTimeParseException e) {
            // 输入根本不是 ISO 时间（如 "tomorrow 9am"）。原样返回会让 DJ 收下一个
            // 假时间字符串并报 400，而调用方拿到的 error 完全指不出真因。
            // 至少留痕：让"backend 知道但没报"变成"backend 知道且可查"。
            log.warn("[DOMjudge] 时间格式无法解析，原样透传：input={}", isoStr);
            return isoStr;
        } catch (Exception e) {
            log.error("[DOMjudge] 时间格式化异常，原样透传：input={}", isoStr, e);
            return isoStr;
        }
    }

    /**
     * 创建或更新 DOMjudge 比赛 — 对应 create_or_update_domjudge_contest。
     *
     * <p>- 不存在：通过 POST /api/contests 创建
     * <p>- 已存在：通过 Web 编辑页面更新时间等配置（API 不支持 PUT）
     *
     * @return {"ok": true, "contest_id": str} 或 {"ok": false, "error": str}
     */
    public Map<String, Object> createOrUpdateDomjudgeContest(OjConfig ojConfig, Map<String, Object> contestData) {
        String baseUrl = stripSlash(ojConfig.getBaseUrl());
        String contestId = String.valueOf(contestData.getOrDefault("id", ""));

        try {
            // 先检查比赛是否已存在
            if (!contestId.isEmpty() && !"null".equals(contestId)) {
                HttpResponse<String> checkResp = domjudge.getRaw(baseUrl, ojConfig.getUsername(), ojConfig.getPassword(),
                        "/api/contests/" + contestId, 30);
                if (checkResp.statusCode() == 200) {
                    // 已存在，通过 Web 更新时间配置
                    Object cidObj = parseJson(checkResp.body()).get("cid");
                    if (cidObj == null) throw new IllegalStateException("OJ 响应缺少内部比赛 ID，无法同步设置");
                    updateContestTimesViaWeb(ojConfig, Integer.parseInt(String.valueOf(cidObj)), contestData);
                    return Map.of("ok", true, "contest_id", contestId);
                }
            }

            // 不存在，创建新的
            byte[] jsonContent = mapper.writeValueAsBytes(contestData);
            HttpResponse<String> resp = domjudge.postMultipart(baseUrl, ojConfig.getUsername(), ojConfig.getPassword(),
                    "/api/contests", "json", "contest.json", jsonContent, "application/json", 30);
            if (resp.statusCode() == 200 || resp.statusCode() == 201) {
                return Map.of("ok", true, "contest_id", resp.body().trim().replaceAll("^\\s*\"|\"\\s*$", ""));
            }
            if (resp.statusCode() >= 400 && resp.statusCode() < 500) {
                // 4xx 是可预期的业务错误（凭据错、字段非法、id 冲突），DJ 回了具体原因，
                // 直接透传给调用方 —— 不吞、不改写。
                String detail = "HTTP " + resp.statusCode() + ": " + truncate(resp.body(), 200);
                log.warn("[DOMjudge] 创建比赛被拒绝 contestId={} {}", contestId, detail);
                return Map.of("ok", false, "error", detail);
            }
            if (resp.statusCode() >= 500) {
                // 5xx：完整响应体可能含 DJ 内部路径/堆栈/DB 片段，只进日志不外泄。
                // 对外给通用文案 —— errors[] 会经 create-oj-contests 直接返回给前端。
                log.error("[DOMjudge] 创建比赛服务端异常 contestId={} HTTP {} body={}",
                        contestId, resp.statusCode(), truncate(resp.body(), 500));
                return Map.of("ok", false, "error",
                        "DOMjudge 服务端错误（HTTP " + resp.statusCode() + "），详见后端日志");
            }
            // 3xx / 其他非预期状态码：HttpClient 只自动跟随 301/302/303/307/308，
            // 300/304/305/306 会落到这里，报"非预期状态码"比"服务端异常"准确。
            log.warn("[DOMjudge] 创建比赛返回非预期状态码 contestId={} HTTP {}",
                    contestId, resp.statusCode());
            return Map.of("ok", false, "error",
                    "DOMjudge 返回非预期状态码 HTTP " + resp.statusCode() + "，详见后端日志");
        } catch (java.net.http.HttpTimeoutException e) {
            // 超时是运维问题（DJ 慢/不可达），不重试但必须留痕，否则表现为"同步没反应"
            log.error("[DOMjudge] 创建比赛超时 contestId={} timeout=30s", contestId, e);
            return Map.of("ok", false, "error", "DOMjudge 响应超时（30s），请检查 OJ 服务状态");
        } catch (java.io.IOException e) {
            // 网络不可达 / 凭据导致连接被拒
            log.error("[DOMjudge] 创建比赛网络异常 contestId={} baseUrl={}", contestId, baseUrl, e);
            return Map.of("ok", false, "error", "无法连接 DOMjudge（" + baseUrl + "），请检查 OJ 配置与网络");
        } catch (Exception e) {
            // 其余（JSON 解析、字段转换等内部错误）—— 记完整栈，但不把内部细节泄给调用方
            log.error("[DOMjudge] 创建比赛内部异常 contestId={}", contestId, e);
            return Map.of("ok", false, "error", "同步到 DOMjudge 时发生内部错误，请查看后端日志");
        }
    }

    /** 通过 Web 编辑页面更新比赛的时间配置 — 对应 _update_contest_times_via_web */
    private void updateContestTimesViaWeb(OjConfig ojConfig, int cid, Map<String, Object> contestData) {
        // 构建需要更新的字段
        Map<String, Object> settings = new LinkedHashMap<>();

        Object startTime = contestData.get("start_time");
        if (startTime != null && !String.valueOf(startTime).isBlank()) {
            settings.put("starttimeString", formatTimeForWeb(String.valueOf(startTime)));
        }

        Object duration = contestData.get("duration");
        if (duration != null && !String.valueOf(duration).isBlank()) {
            // duration 格式: "5:00:00" → Web 表单格式: "+5:00:00"
            String d = String.valueOf(duration);
            settings.put("endtimeString", d.startsWith("+") ? d : "+" + d);
        }

        Object freeze = contestData.get("scoreboard_freeze_duration");
        if (freeze != null && !String.valueOf(freeze).isBlank()
                && ScoreboardService.parseDurationToSeconds(String.valueOf(freeze)) > 0) {
            // freeze 相对于结束时间的偏移，Web 表单格式: "+4:00:00"（从开始算的 freeze 时间点）
            long frozenAfter = ScoreboardService.parseDurationToSeconds(String.valueOf(duration))
                    - ScoreboardService.parseDurationToSeconds(String.valueOf(freeze));
            if (frozenAfter < 0) throw new IllegalArgumentException("封榜时长不能超过比赛时长");
            settings.put("freezetimeString", "+" + (frozenAfter / 3600) + ":"
                    + String.format("%02d:%02d", frozenAfter / 60 % 60, frozenAfter % 60));
        } else {
            settings.put("freezetimeString", "");
        }

        Object name = contestData.get("name");
        if (name != null && !String.valueOf(name).isBlank()) {
            settings.put("name", String.valueOf(name));
        }

        if (settings.isEmpty()) {
            return;
        }

        DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(),
                ojConfig.getUsername(), ojConfig.getPassword());
        if (contestData.containsKey("penalty_time")) settings.put("penaltyTime", contestData.get("penalty_time"));
        if (contestData.containsKey("public")) settings.put("public", contestData.get("public"));
        Map<String, Object> result = wc.updateContestSettings(cid, settings);
        if (result == null || !Boolean.TRUE.equals(result.get("ok"))) {
            throw new IllegalStateException("DOMjudge 拒绝更新比赛设置");
        }
    }

    /**
     * 构建 DOMjudge contest.json 数据 — 对应 build_contest_json。
     *
     * @param contestType "contest" 正赛, "warmup" 热身赛
     */
    public Map<String, Object> buildContestJson(Contest contest, String contestType) {
        Map<String, Object> data = new LinkedHashMap<>();
        if ("warmup".equals(contestType)) {
            data.put("id", contest.getOjWarmupId() == null ? contest.getPrefix() + "-warmup" : contest.getOjWarmupId());
            data.put("name", contest.getName() + " - 热身赛");
            data.put("start_time", formatTimeForDj(contest.getWarmupStartTime()));
            data.put("duration", contest.getWarmupDuration() == null || contest.getWarmupDuration().isBlank()
                    ? "2:00:00" : contest.getWarmupDuration());
            data.put("public", contest.getIsPublic());
            data.put("penalty_time", contest.getPenaltyTime());
            data.put("process_balloons", false);
            data.put("medals", Map.of("enabled", false));
        } else {
            data.put("id", contest.getOjContestId() == null ? contest.getPrefix() : contest.getOjContestId());
            data.put("name", contest.getName());
            data.put("start_time", formatTimeForDj(contest.getStartTime()));
            data.put("duration", contest.getDuration() == null || contest.getDuration().isBlank()
                    ? "5:00:00" : contest.getDuration());
            data.put("penalty_time", contest.getPenaltyTime());
            data.put("public", contest.getIsPublic());
            data.put("process_balloons", true);
            data.put("medals", Map.of("enabled", false));
            if (contest.getFreezeDuration() != null && !contest.getFreezeDuration().isBlank()
                    && ScoreboardService.parseDurationToSeconds(contest.getFreezeDuration()) > 0) {
                data.put("scoreboard_freeze_duration", contest.getFreezeDuration());
            }
        }

        // 移除 None 值
        data.entrySet().removeIf(e -> e.getValue() == null);
        return data;
    }

    /** 获取 DOMjudge 上的比赛列表 — 对应 get_domjudge_contests */
    public List<Object> getDomjudgeContests(OjConfig ojConfig) {
        try {
            HttpResponse<String> resp = domjudge.getRaw(stripSlash(ojConfig.getBaseUrl()),
                    ojConfig.getUsername(), ojConfig.getPassword(), "/api/contests", 30);
            if (resp.statusCode() == 200) {
                return mapper.readValue(resp.body(), List.class);
            }
            return List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * 同步比赛到 DOMjudge（创建或更新正赛 + 热身赛）— 对应 routers/contests.py 的 _sync_contest_to_oj。
     *
     * @return {"contest": id 或 null, "warmup": id 或 null, "errors": list[str]}
     */
    // 不加 @Transactional：内含远程 HTTP（createOrUpdate + applyContestWebSettings），
    // 长事务会一直占着连接。落库由调用方保证（当前无调用方，保留供未来编排用）。
    public Map<String, Object> syncContestToOj(Contest contest) {
        OjConfig ojConfig = contest.getOjConfigId() == null ? null
                : ojConfigs.findById(contest.getOjConfigId()).orElse(null);
        if (ojConfig == null) {
            Map<String, Object> noConfig = new LinkedHashMap<>();
            noConfig.put("contest", null);
            noConfig.put("warmup", null);
            noConfig.put("errors", List.of("OJ 配置不存在"));
            return noConfig;
        }

        Map<String, Object> results = new LinkedHashMap<>();
        results.put("contest", null);
        results.put("warmup", null);
        List<String> errors = new ArrayList<>();
        results.put("errors", errors);

        // 创建/更新正赛
        if (contest.getStartTime() != null && contest.getDuration() != null) {
            Map<String, Object> contestData = buildContestJson(contest, "contest");
            Map<String, Object> result = createOrUpdateDomjudgeContest(ojConfig, contestData);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                String cid = String.valueOf(result.get("contest_id"));
                contest.setOjContestId(cid);
                results.put("contest", cid);
                applyContestWebSettings(ojConfig, cid);
            } else {
                errors.add("正赛: " + result.get("error"));
            }
        }

        // 创建/更新热身赛
        if (contest.getWarmupStartTime() != null && contest.getWarmupDuration() != null) {
            Map<String, Object> warmupData = buildContestJson(contest, "warmup");
            Map<String, Object> result = createOrUpdateDomjudgeContest(ojConfig, warmupData);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                String cid = String.valueOf(result.get("contest_id"));
                contest.setOjWarmupId(cid);
                results.put("warmup", cid);
                applyContestWebSettings(ojConfig, cid);
            } else {
                errors.add("热身赛: " + result.get("error"));
            }
        }

        contests.save(contest);
        return results;
    }

    /** 创建比赛后通过 Web 界面设置：关闭 openToAllTeams 和 medals — 对应 _apply_contest_web_settings */
    private void applyContestWebSettings(OjConfig ojConfig, String contestExtId) {
        try {
            String baseUrl = stripSlash(ojConfig.getBaseUrl());
            HttpResponse<String> resp = domjudge.getRaw(baseUrl, ojConfig.getUsername(), ojConfig.getPassword(),
                    "/api/v4/contests/" + contestExtId, 10);
            if (resp.statusCode() != 200) {
                return;
            }
            Object cidObj = parseJson(resp.body()).get("cid");
            if (cidObj == null) {
                return;
            }
            Map<String, Object> settings = new LinkedHashMap<>();
            settings.put("openToAllTeams", false);
            settings.put("medalsEnabled", false);
            DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(),
                    ojConfig.getUsername(), ojConfig.getPassword());
            wc.updateContestSettings(Integer.parseInt(String.valueOf(cidObj)), settings);
        } catch (Exception e) {
            // 设置失败不影响创建，但必须留痕：openToAllTeams / medals 没关掉是真实的业务问题
            log.warn("[DOMjudge] 设置 Web 选项失败 contestExtId={} cause={}", contestExtId, e.getMessage(), e);
        }
    }

    /**
     * 核对本平台比赛配置/状态与 DOMjudge 实况（含 /state）的一致性。
     * 用于概览页展示「配置漂移」与「状态偏差」并支持一键同步。
     */
    public Map<String, Object> inspectOjContestStatus(Contest contest) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("local_status", contest.getStatus());
        out.put("oj_config_id", contest.getOjConfigId());
        if (contest.getOjConfigId() == null) {
            out.put("reachable", false);
            out.put("error", "比赛未关联 OJ 实例");
            out.put("has_config_drift", false);
            out.put("status_mismatch", false);
            return out;
        }
        OjConfig ojConfig = ojConfigs.findById(contest.getOjConfigId()).orElse(null);
        if (ojConfig == null) {
            out.put("reachable", false);
            out.put("error", "关联的 OJ 配置不存在");
            out.put("has_config_drift", false);
            out.put("status_mismatch", false);
            return out;
        }
        String baseUrl = stripSlash(ojConfig.getBaseUrl());
        boolean reachable = true;
        String error = null;

        Map<String, Object> mainInfo = null;
        Map<String, Object> warmupInfo = null;
        if (contest.getOjContestId() != null && !contest.getOjContestId().isBlank()) {
            mainInfo = fetchAndDiffRemoteContest(ojConfig, baseUrl, contest.getOjContestId(), contest, false);
            if (Boolean.FALSE.equals(mainInfo.get("reachable"))) {
                reachable = false;
                error = String.valueOf(mainInfo.get("error"));
            }
        }
        if (contest.getOjWarmupId() != null && !contest.getOjWarmupId().isBlank()) {
            warmupInfo = fetchAndDiffRemoteContest(ojConfig, baseUrl, contest.getOjWarmupId(), contest, true);
            if (reachable && Boolean.FALSE.equals(warmupInfo.get("reachable"))) {
                reachable = false;
                error = String.valueOf(warmupInfo.get("error"));
            }
        }

        boolean configDrift = (mainInfo != null && Boolean.TRUE.equals(mainInfo.get("has_drift")))
                || (warmupInfo != null && Boolean.TRUE.equals(warmupInfo.get("has_drift")));
        String recommended = mainInfo != null && mainInfo.get("recommended_status") != null
                ? String.valueOf(mainInfo.get("recommended_status")) : null;
        boolean statusMismatch = false;
        String statusHint = null;
        if (recommended != null && !List.of("archiving", "archived").contains(contest.getStatus())
                && !recommended.equals(contest.getStatus())) {
            statusMismatch = true;
            statusHint = "DOMjudge 实际处于「" + labelForStatus(recommended) + "」，本平台当前为「"
                    + labelForStatus(contest.getStatus()) + "」";
        }

        out.put("reachable", reachable);
        out.put("error", error);
        out.put("contest", mainInfo);
        out.put("warmup", warmupInfo);
        out.put("recommended_status", recommended);
        out.put("status_mismatch", statusMismatch);
        out.put("status_hint", statusHint);
        out.put("has_config_drift", configDrift);
        return out;
    }

    private Map<String, Object> fetchAndDiffRemoteContest(OjConfig ojConfig, String baseUrl, String extId,
                                                          Contest contest, boolean isWarmup) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("external_id", extId);
        try {
            HttpResponse<String> resp = domjudge.getRaw(baseUrl, ojConfig.getUsername(), ojConfig.getPassword(),
                    "/api/v4/contests/" + extId, 10);
            if (resp.statusCode() == 404) {
                info.put("reachable", true);
                info.put("exists", false);
                info.put("has_drift", true);
                info.put("diffs", List.of("DOMjudge 上不存在该比赛（" + extId + "），需要重新同步创建"));
                return info;
            }
            if (resp.statusCode() != 200) {
                info.put("reachable", false);
                info.put("exists", false);
                info.put("error", "DOMjudge 返回 HTTP " + resp.statusCode());
                return info;
            }
            Map<String, Object> remote = parseJson(resp.body());
            info.put("reachable", true);
            info.put("exists", true);
            info.put("cid", remote.get("cid"));
            info.put("remote_name", remote.get("name"));
            info.put("remote_start_time", remote.get("start_time"));
            info.put("remote_duration", remote.get("duration"));
            info.put("remote_freeze_duration", remote.get("scoreboard_freeze_duration"));
            info.put("remote_penalty_time", remote.get("penalty_time"));

            // 读取 /state 获取开赛/封榜/结束/审定状态
            Map<String, Object> state = null;
            try {
                HttpResponse<String> stResp = domjudge.getRaw(baseUrl, ojConfig.getUsername(), ojConfig.getPassword(),
                        "/api/v4/contests/" + extId + "/state", 10);
                if (stResp.statusCode() == 200) {
                    state = parseJson(stResp.body());
                }
            } catch (Exception ignored) {
                // state 查询失败不阻断基本信息展示
            }
            info.put("state", state);
            if (state != null) {
                info.put("remote_frozen", isNonBlank(state.get("frozen")) && !isNonBlank(state.get("thawed")));
                info.put("remote_finalized", isNonBlank(state.get("finalized")));
            }
            if (!isWarmup && state != null) {
                info.put("recommended_status", deriveRecommendedStatus(state));
            }

            // 逐字段比对本地与远端差异
            List<String> diffs = new ArrayList<>();
            String expectedName = isWarmup ? contest.getName() + " - 热身赛" : contest.getName();
            String remoteName = remote.get("name") == null ? "" : String.valueOf(remote.get("name"));
            if (!Objects.equals(expectedName, remoteName)) {
                diffs.add("名称不一致（本地「" + expectedName + "」，OJ「" + remoteName + "」）");
            }

            String localStart = isWarmup ? contest.getWarmupStartTime() : contest.getStartTime();
            Instant localStartInst = parseToInstant(localStart);
            Instant remoteStartInst = parseToInstant(remote.get("start_time") == null ? null : String.valueOf(remote.get("start_time")));
            if (localStartInst != null && remoteStartInst != null
                    && Math.abs(localStartInst.getEpochSecond() - remoteStartInst.getEpochSecond()) > 2) {
                diffs.add("开始时间不一致（本地 " + formatTimeForWeb(localStart) + "，OJ " + remote.get("start_time") + "）");
            } else if ((localStartInst == null) != (remoteStartInst == null)) {
                diffs.add("开始时间配置不一致");
            }

            String localDur = isWarmup
                    ? (contest.getWarmupDuration() == null || contest.getWarmupDuration().isBlank() ? "2:00:00" : contest.getWarmupDuration())
                    : (contest.getDuration() == null || contest.getDuration().isBlank() ? "5:00:00" : contest.getDuration());
            long localDurSec = ScoreboardService.parseDurationToSeconds(localDur);
            long remoteDurSec = ScoreboardService.parseDurationToSeconds(remote.get("duration") == null ? null : String.valueOf(remote.get("duration")));
            if (localDurSec > 0 && remoteDurSec > 0 && localDurSec != remoteDurSec) {
                diffs.add("时长不一致（本地 " + localDur + "，OJ " + remote.get("duration") + "）");
            }

            if (!isWarmup) {
                long localFreezeSec = ScoreboardService.parseDurationToSeconds(contest.getFreezeDuration());
                long remoteFreezeSec = ScoreboardService.parseDurationToSeconds(
                        remote.get("scoreboard_freeze_duration") == null ? null : String.valueOf(remote.get("scoreboard_freeze_duration")));
                if (localFreezeSec != remoteFreezeSec) {
                    diffs.add("封榜时长不一致（本地 " + (localFreezeSec > 0 ? contest.getFreezeDuration() : "不封榜")
                            + "，OJ " + (remoteFreezeSec > 0 ? remote.get("scoreboard_freeze_duration") : "不封榜") + "）");
                }
                if (contest.getPenaltyTime() != null && remote.get("penalty_time") instanceof Number n
                        && n.intValue() != contest.getPenaltyTime()) {
                    diffs.add("罚时不一致（本地 " + contest.getPenaltyTime() + " 分，OJ " + n.intValue() + " 分）");
                }
            }
            info.put("diffs", diffs);
            info.put("has_drift", !diffs.isEmpty());
            return info;
        } catch (Exception e) {
            info.put("reachable", false);
            info.put("exists", false);
            info.put("error", "连接 DOMjudge 失败：" + truncate(e.getMessage(), 120));
            return info;
        }
    }

    static String deriveRecommendedStatus(Map<String, Object> state) {
        if (state == null) return null;
        if (isNonBlank(state.get("ended"))) return "finished";
        if (isNonBlank(state.get("started"))) return "running";
        return "preparing";
    }

    private static boolean isNonBlank(Object v) {
        return v != null && !String.valueOf(v).isBlank() && !"null".equals(String.valueOf(v));
    }

    private static String labelForStatus(String s) {
        return switch (s) {
            case "preparing" -> "筹备中";
            case "running" -> "进行中";
            case "frozen" -> "已封榜";
            case "finished" -> "已结束";
            case "archiving" -> "归档中";
            case "archived" -> "已归档";
            default -> s;
        };
    }

    private Instant parseToInstant(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String dj = formatTimeForDj(raw);
        if (dj == null) return null;
        try {
            return OffsetDateTime.parse(dj).toInstant();
        } catch (Exception e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseJson(String body) throws Exception {
        return mapper.readValue(body, Map.class);
    }

    private String stripSlash(String s) {
        return s == null ? "" : s.replaceAll("/+$", "");
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
