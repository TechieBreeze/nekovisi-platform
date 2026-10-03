package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.ContestOjEntity;
import com.contesthelper.model.OjConfig;
import com.contesthelper.model.Registration;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestOjEntityRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 比赛 DOMjudge 推送服务 — 完整增删改同步 + 归档清理。
 * 对应 Python 的 services/contest_push.py（push_contest_to_domjudge / cleanup_contest_entities 及全部 _ 前缀辅助函数）。
 *
 * 推送顺序：Organization → Group → Team+User；删除顺序：User → Team → Group → Organization。
 */
@Service
public class ContestPushService {

    // 删除操作并发数（DOMjudge 通常单机部署，不宜太高）
    private static final int DELETE_CONCURRENCY = 5;
    // 推送操作并发数
    private static final int PUSH_CONCURRENCY = 10;

    private final ContestRepository contestRepository;
    private final OjConfigRepository ojConfigRepository;
    private final RegistrationFormRepository registrationFormRepository;
    private final RegistrationRepository registrationRepository;
    private final ContestAccountRepository contestAccountRepository;
    private final ContestOjEntityRepository contestOjEntityRepository;
    private final GroupRoomMappingRepository groupRoomMappingRepository;
    private final DomjudgeClient domjudgeClient;
    private final DomjudgeWebClientFactory webClientFactory;
    private final ObjectMapper mapper = new ObjectMapper();

    public ContestPushService(ContestRepository contestRepository,
                              OjConfigRepository ojConfigRepository,
                              RegistrationFormRepository registrationFormRepository,
                              RegistrationRepository registrationRepository,
                              ContestAccountRepository contestAccountRepository,
                              ContestOjEntityRepository contestOjEntityRepository,
                              GroupRoomMappingRepository groupRoomMappingRepository,
                              DomjudgeClient domjudgeClient,
                              DomjudgeWebClientFactory webClientFactory) {
        this.contestRepository = contestRepository;
        this.ojConfigRepository = ojConfigRepository;
        this.registrationFormRepository = registrationFormRepository;
        this.registrationRepository = registrationRepository;
        this.contestAccountRepository = contestAccountRepository;
        this.contestOjEntityRepository = contestOjEntityRepository;
        this.groupRoomMappingRepository = groupRoomMappingRepository;
        this.domjudgeClient = domjudgeClient;
        this.webClientFactory = webClientFactory;
    }

    /** 进度回调：(success, failed, total, errors) — 对应 Python 的 progress_cb */
    @FunctionalInterface
    public interface ProgressCallback {
        void onProgress(int success, int failed, int total, List<String> errors);
    }

    private record DeleteItem(String entityType, String entityId) {
    }

    private record IdMaps(Map<String, Integer> userMap, Map<String, Integer> teamMap) {
    }

    // ==================== slug 工具 ====================

    /** 将中文/特殊字符转为安全 ID 片段（保留字母数字、中文和连字符）— 对应 _slugify */
    public static String slugify(String text) {
        String slug = text.replaceAll("[^\\w\\u4e00-\\u9fff-]", "");
        if (slug.isEmpty()) {
            return "unknown";
        }
        return slug.length() <= 50 ? slug : slug.substring(0, 50);
    }

    /** 将文本转为纯 ASCII 的 URL-safe slug（用于 DOMjudge externalid，不接受中文）。
     *  中文字符用其 UTF-8 hex 编码替代，确保唯一性和可逆性。— 对应 _ascii_slugify */
    public static String asciiSlugify(String text) {
        StringBuilder parts = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch < 128 && (Character.isLetterOrDigit(ch) || ch == '-' || ch == '_')) {
                parts.append(ch);
            } else if (ch == ' ') {
                parts.append('-');
            } else {
                // 非 ASCII 字符用 UTF-8 hex 编码
                byte[] bytes = String.valueOf(ch).getBytes(StandardCharsets.UTF_8);
                for (byte b : bytes) {
                    parts.append(String.format("%02x", b & 0xff));
                }
            }
        }
        String slug = parts.toString();
        if (slug.isEmpty()) {
            return "unknown";
        }
        return slug.length() <= 80 ? slug : slug.substring(0, 80);
    }

    /** 从报名表单字段中找「学校」字段的 key — 对应 field.get("label") == "学校" or field.get("key") == "学校" */
    public static String findSchoolKey(List<Object> formFields) {
        if (formFields == null) {
            return null;
        }
        for (Object f : formFields) {
            if (f instanceof Map<?, ?> m) {
                Object label = m.get("label");
                Object key = m.get("key");
                if ("学校".equals(String.valueOf(label)) || "学校".equals(String.valueOf(key))) {
                    return key == null ? null : String.valueOf(key);
                }
            }
        }
        return null;
    }

    // ==================== 实体跟踪 ====================

    /** 获取已跟踪的实体，返回 {entity_id: entity} 字典 — 对应 _get_tracked_entities */
    public Map<String, ContestOjEntity> getTrackedEntities(Long contestId, String entityType) {
        Map<String, ContestOjEntity> result = new LinkedHashMap<>();
        for (ContestOjEntity e : contestOjEntityRepository.findByContestIdAndEntityType(contestId, entityType)) {
            result.put(e.getEntityId(), e);
        }
        return result;
    }

    /** 记录已推送的实体 — 对应 _track_entity */
    private void trackEntity(Long contestId, String entityType, String entityId, String entityName) {
        if (contestOjEntityRepository.existsByContestIdAndEntityTypeAndEntityId(contestId, entityType, entityId)) {
            return;
        }
        ContestOjEntity e = new ContestOjEntity();
        e.setContestId(contestId);
        e.setEntityType(entityType);
        e.setEntityId(entityId);
        e.setEntityName(entityName == null ? "" : entityName);
        e.setCreatedAt(LocalDateTime.now());
        contestOjEntityRepository.save(e);
    }

    /** 移除实体跟踪记录 — 对应 _untrack_entity */
    private void untrackEntity(Long contestId, String entityType, String entityId) {
        contestOjEntityRepository.deleteByContestIdAndEntityTypeAndEntityId(contestId, entityType, entityId);
    }

    // ==================== 计算期望状态 ====================

    /** 计算期望的 Organization 集合。返回 {org_id: school_name} — 对应 _compute_expected_orgs */
    public Map<String, String> computeExpectedOrgs(Contest contest, List<Object> formFields) {
        Set<String> schools = new LinkedHashSet<>();
        String schoolKey = findSchoolKey(formFields);
        for (ContestAccount account : contestAccountRepository.findByContestId(contest.getId())) {
            if (account.getRegistrationId() == null || schoolKey == null) {
                continue;
            }
            Registration reg = registrationRepository.findById(account.getRegistrationId()).orElse(null);
            if (reg == null || reg.getData() == null) {
                continue;
            }
            Object sv = reg.getData().get(schoolKey);
            String school = sv == null ? "" : String.valueOf(sv);
            if (!school.isEmpty()) {
                schools.add(school);
            }
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String s : schools) {
            result.put(contest.getPrefix() + slugify(s), s);
        }
        return result;
    }

    /** 计算期望的 Group 集合。返回 {group_id: group_name} — 对应 _compute_expected_groups */
    public Map<String, String> computeExpectedGroups(Contest contest) {
        List<String> groupNames = groupRoomMappingRepository.findDistinctGroupNamesByContestId(contest.getId());
        if (groupNames.isEmpty()) {
            groupNames = List.of("__default__");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (String g : groupNames) {
            result.put(contest.getPrefix() + slugify(g), g);
        }
        return result;
    }

    /** 计算期望的 Team 集合。返回 {team_id: {name, org_id, group_id}} — 对应 _compute_expected_teams */
    public Map<String, Map<String, String>> computeExpectedTeams(Contest contest, List<Object> formFields,
                                                                 Map<String, Object> sourceGroups, String accountType) {
        List<ContestAccount> accounts = contestAccountRepository.findByContestIdAndAccountType(contest.getId(), accountType);
        Map<String, Map<String, String>> teams = new LinkedHashMap<>();
        String schoolKey = findSchoolKey(formFields);

        // R11-B-04 修复：N+1 → 1 次批量 IN 查询。
        // 先收集所有 account 关联的 distinct registrationId，一次 findAllByIds 加载。
        // 100 个 account 原来 101 次查询（1 次查 accounts + 100 次 findById），
        // 现在 2 次（accounts + IN 查询）。
        java.util.Set<Long> regIds = new java.util.HashSet<>();
        for (ContestAccount account : accounts) {
            if (account.getRegistrationId() != null) {
                regIds.add(account.getRegistrationId());
            }
        }
        Map<Long, Registration> regMap = new java.util.HashMap<>();
        if (!regIds.isEmpty()) {
            for (Registration r : registrationRepository.findAllByIds(regIds)) {
                regMap.put(r.getId(), r);
            }
        }

        for (ContestAccount account : accounts) {
            String orgId = "";
            String groupId = contest.getPrefix() + "__default__";
            Registration reg = account.getRegistrationId() == null ? null
                    : regMap.get(account.getRegistrationId());
            if (reg != null) {
                // org
                if (reg.getData() != null && schoolKey != null) {
                    Object sv = reg.getData().get(schoolKey);
                    String school = sv == null ? "" : String.valueOf(sv);
                    if (!school.isEmpty()) {
                        orgId = contest.getPrefix() + slugify(school);
                    }
                }
                // group
                Object gv = sourceGroups.get(reg.getSource());
                String groupValue = gv == null ? "" : String.valueOf(gv);
                if (!groupValue.isEmpty()) {
                    groupId = contest.getPrefix() + slugify(groupValue);
                }
            }
            Map<String, String> team = new LinkedHashMap<>();
            String name = (account.getDisplayName() != null && !account.getDisplayName().isBlank())
                    ? account.getDisplayName() : account.getUsername();
            team.put("name", name);
            team.put("org_id", orgId);
            team.put("group_id", groupId);
            teams.put(account.getUsername(), team);
        }
        return teams;
    }

    // ==================== 批量删除基础设施 ====================

    /**
     * 一次性获取 DOMjudge 上所有 user 和 team 的 ID 映射。
     * 返回 (user_map: {username -> userid}, team_map: {external_id -> teamid}) — 对应 _fetch_id_maps
     */
    private IdMaps fetchIdMaps(String baseUrl, String username, String password) {
        Map<String, Integer> userMap = new HashMap<>();
        Map<String, Integer> teamMap = new HashMap<>();
        try {
            // 获取所有 users
            HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password, "/api/v4/users", 30);
            if (resp.statusCode() == 200) {
                for (Map<String, Object> u : parseList(resp.body())) {
                    Object unameObj = u.get("username");
                    Object uid = u.get("userid");
                    if (unameObj instanceof String uname && !uname.isEmpty() && uid != null) {
                        try {
                            userMap.put(uname, ((Number) uid).intValue());
                        } catch (Exception ignored) {
                            // 跳过异常 ID
                        }
                    }
                }
            }
            // 获取所有 teams
            resp = domjudgeClient.getRaw(baseUrl, username, password, "/api/v4/teams", 30);
            if (resp.statusCode() == 200) {
                for (Map<String, Object> t : parseList(resp.body())) {
                    // team 的 external id（即我们设置的 id）
                    Object extObj = t.get("externalid");
                    if (extObj == null || String.valueOf(extObj).isEmpty()) {
                        extObj = t.get("id");
                    }
                    Object tid = t.get("teamid");
                    if (extObj != null && tid != null) {
                        String extStr = String.valueOf(extObj);
                        if (!extStr.isEmpty() && !"null".equals(extStr)) {
                            try {
                                teamMap.put(extStr, ((Number) tid).intValue());
                            } catch (Exception ignored) {
                                // 跳过异常 ID
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            // 与 Python 一致：失败时静默返回已收集的映射
        }
        return new IdMaps(userMap, teamMap);
    }

    /**
     * 并发批量删除 user/team — 对应 _batch_delete。
     * to_delete: [(entity_type, entity_id), ...]，entity_type 为 "user" 或 "team"；返回错误列表。
     */
    private List<String> batchDelete(OjConfig ojConfig, List<DeleteItem> toDelete,
                                     Map<String, Integer> userIdMap, Map<String, Integer> teamIdMap) {
        if (toDelete == null || toDelete.isEmpty()) {
            return List.of();
        }
        String baseUrl = ojConfig.getBaseUrl().replaceAll("/+$", "");
        String username = ojConfig.getUsername();
        String password = ojConfig.getPassword();

        // 如果没有预查询的 ID 映射，先批量获取
        Map<String, Integer> uMap = userIdMap;
        Map<String, Integer> tMap = teamIdMap;
        if (uMap == null || tMap == null) {
            IdMaps maps = fetchIdMaps(baseUrl, username, password);
            uMap = maps.userMap();
            tMap = maps.teamMap();
        }
        Map<String, Integer> finalUMap = uMap;
        Map<String, Integer> finalTMap = tMap;

        List<String> errors = Collections.synchronizedList(new ArrayList<>());
        int poolSize = Math.min(DELETE_CONCURRENCY, toDelete.size());
        // 每个线程独立的 WebClient（DomjudgeWebClient 非线程安全，新建实例各自登录）
        ThreadLocal<DomjudgeWebClient> threadLocal =
                ThreadLocal.withInitial(() -> new DomjudgeWebClient(baseUrl, username, password));

        ExecutorService executor = Executors.newFixedThreadPool(poolSize);
        try {
            List<Future<?>> futures = new ArrayList<>();
            for (DeleteItem item : toDelete) {
                futures.add(executor.submit(() -> {
                    String err = doDelete(item, finalUMap, finalTMap, baseUrl, username, password, threadLocal);
                    if (err != null) {
                        errors.add(err);
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception ignored) {
                    // 单条删除失败已在 doDelete 中记录
                }
            }
        } finally {
            executor.shutdown();
        }
        return errors;
    }

    /** 单个删除任务 — 对应 _do_delete；失败且为 session 过期时换新客户端重试一次 */
    private String doDelete(DeleteItem item, Map<String, Integer> userIdMap, Map<String, Integer> teamIdMap,
                            String baseUrl, String username, String password,
                            ThreadLocal<DomjudgeWebClient> threadLocal) {
        String etype = item.entityType();
        String eid = item.entityId();
        DomjudgeWebClient wc = threadLocal.get();
        try {
            if ("user".equals(etype)) {
                Integer numericId = userIdMap.get(eid);
                if (numericId != null) {
                    Map<String, Object> result = wc.deleteUser(numericId);
                    // 如果失败可能是 session 过期，换新客户端重试一次
                    if (!Boolean.TRUE.equals(result.get("ok"))
                            && String.valueOf(result.getOrDefault("error", "")).contains("Delete failed")) {
                        DomjudgeWebClient fresh = new DomjudgeWebClient(baseUrl, username, password);
                        threadLocal.set(fresh);
                        fresh.deleteUser(numericId);
                    }
                }
            } else if ("team".equals(etype)) {
                Integer numericId = teamIdMap.get(eid);
                if (numericId != null) {
                    Map<String, Object> result = wc.deleteTeam(numericId);
                    if (!Boolean.TRUE.equals(result.get("ok"))
                            && String.valueOf(result.getOrDefault("error", "")).contains("Delete failed")) {
                        DomjudgeWebClient fresh = new DomjudgeWebClient(baseUrl, username, password);
                        threadLocal.set(fresh);
                        fresh.deleteTeam(numericId);
                    }
                }
            }
        } catch (Exception e) {
            return "删除 " + etype + " " + eid + ": " + truncate(String.valueOf(e.getMessage()), 100);
        }
        return null;
    }

    // ==================== 同步逻辑 ====================

    /**
     * 增删改同步比赛数据到 DOMjudge — 对应 push_contest_to_domjudge。
     *
     * account_type: "contest" 推送正赛账号，"warmup" 推送热身赛账号
     * force: True 时强制重新推送所有账号（先删除已有的 team+user 再重建）
     * progress_cb: 可选回调 (success, failed, total, errors)，用于实时报告进度
     *
     * 返回: {"success": int, "failed": int, "errors": list[str]}
     */
    public Map<String, Object> pushContestToDomjudge(Long contestId) {
        return pushContestToDomjudge(contestId, "contest", false, null);
    }

    public Map<String, Object> pushContestToDomjudge(Long contestId, String accountType) {
        return pushContestToDomjudge(contestId, accountType, false, null);
    }

    // 注意：不能加 @Transactional —— 整个推送流程含数十次远程 HTTP 调用（单次 30s 超时），
    // 包在事务里会长时间占用 DB 连接（Hikari 池 10）并在任一 HTTP 失败时回滚全部本地变更（B5）。
    // 与 Python 基线的增量 commit 语义一致：无外层事务时每个 Repository 调用独立提交。
    public Map<String, Object> pushContestToDomjudge(Long contestId, String accountType, boolean force,
                                                     ProgressCallback progressCb) {
        Contest contest = contestRepository.findById(contestId).orElse(null);
        if (contest == null) {
            return simpleResult("比赛不存在");
        }

        // 恢复上次中断的 pushing 状态账号为 pending（只恢复对应类型）
        contestAccountRepository.resetPushingToPending(contestId, accountType);
        if (contest.getOjConfigId() == null) {
            return simpleResult("OJ 配置不存在");
        }
        OjConfig ojConfig = ojConfigRepository.findById(contest.getOjConfigId()).orElse(null);
        if (ojConfig == null) {
            return simpleResult("OJ 配置不存在");
        }

        RegistrationForm form = contest.getFormId() == null ? null
                : registrationFormRepository.findById(contest.getFormId()).orElse(null);
        List<Object> formFields = (form != null && form.getFields() != null) ? form.getFields() : List.of();
        Map<String, Object> sourceGroups = (form != null && form.getSourceGroups() != null)
                ? form.getSourceGroups() : Map.of();

        int success = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();

        // --- 强制模式：清除所有已推送的 team+user，重置账号状态 ---
        if (force) {
            // 只删除当前 account_type 对应的 team/user
            Set<String> currentTypeUsernames =
                    new HashSet<>(contestAccountRepository.findUsernamesByContestIdAndAccountType(contestId, accountType));
            Map<String, ContestOjEntity> trackedTeamsOld = getTrackedEntities(contestId, "team");
            Map<String, ContestOjEntity> trackedUsersOld = getTrackedEntities(contestId, "user");

            // 收集需要删除的实体（先 user 后 team）
            List<DeleteItem> forceDeleteList = new ArrayList<>();
            for (String uid : trackedUsersOld.keySet()) {
                if (currentTypeUsernames.contains(uid)) {
                    forceDeleteList.add(new DeleteItem("user", uid));
                }
            }
            for (String tid : trackedTeamsOld.keySet()) {
                if (currentTypeUsernames.contains(tid)) {
                    forceDeleteList.add(new DeleteItem("team", tid));
                }
            }

            // 批量预查询 ID + 并发删除
            String forceBaseUrl = ojConfig.getBaseUrl().replaceAll("/+$", "");
            IdMaps maps = fetchIdMaps(forceBaseUrl, ojConfig.getUsername(), ojConfig.getPassword());
            batchDelete(ojConfig, forceDeleteList, maps.userMap(), maps.teamMap());

            // 清除跟踪记录
            for (String uid : trackedUsersOld.keySet()) {
                if (currentTypeUsernames.contains(uid)) {
                    untrackEntity(contestId, "user", uid);
                }
            }
            for (String tid : trackedTeamsOld.keySet()) {
                if (currentTypeUsernames.contains(tid)) {
                    untrackEntity(contestId, "team", tid);
                }
            }
            // group/category 是 DOMjudge 全局资源，不可删除；
            // force 模式不清理跟踪记录——由下方「按 external_id 复用已有 category」逻辑处理，避免重建撞唯一约束
            // 重置当前类型账号为 pending
            contestAccountRepository.resetPushStateByContestIdAndAccountType(contestId, accountType);
        }

        // 计算期望状态
        Map<String, String> expectedOrgs = computeExpectedOrgs(contest, formFields);
        Map<String, String> expectedGroups = computeExpectedGroups(contest);
        Map<String, Map<String, String>> expectedTeams = computeExpectedTeams(contest, formFields, sourceGroups, accountType);

        // 确定当前推送的目标 DOMjudge 比赛 ID
        String ojCid;
        if ("warmup".equals(accountType)) {
            ojCid = contest.getOjWarmupId() != null ? contest.getOjWarmupId() : contest.getPrefix() + "-warmup";
        } else {
            ojCid = contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix();
        }

        // 获取已跟踪状态
        Map<String, ContestOjEntity> trackedOrgs = getTrackedEntities(contestId, "organization");
        Map<String, ContestOjEntity> trackedGroups = getTrackedEntities(contestId, "group");
        Map<String, ContestOjEntity> trackedTeams = getTrackedEntities(contestId, "team");
        Map<String, ContestOjEntity> trackedUsers = getTrackedEntities(contestId, "user");

        // 获取另一类型的 username，避免误删
        Set<String> otherTypeUsernames =
                new HashSet<>(contestAccountRepository.findUsernamesByContestIdAndAccountTypeNot(contestId, accountType));

        // --- 1. 删除多余的 User + Team + 需要重建的 Team（合并为一次批量删除）---
        Set<String> teamsToDelete = new HashSet<>(trackedTeams.keySet());
        teamsToDelete.removeAll(expectedTeams.keySet());
        teamsToDelete.removeAll(otherTypeUsernames);

        // --- 2. 检测需要更新的 Team（group/org 变化 → 删除重建）---
        Set<String> teamsToRecreate = new HashSet<>();
        for (Map.Entry<String, Map<String, String>> entry : expectedTeams.entrySet()) {
            String teamId = entry.getKey();
            if (trackedTeams.containsKey(teamId)) {
                List<ContestAccount> pushed = contestAccountRepository
                        .findByContestIdAndUsernameAndPushStatus(contestId, teamId, "pushed");
                if (!pushed.isEmpty()) {
                    // entity_name 格式: "display_name|org_id|group_id"
                    String[] parts = trackedTeams.get(teamId).getEntityName().split("\\|");
                    if (parts.length == 3) {
                        String oldOrgId = parts[1];
                        String oldGroupId = parts[2];
                        Map<String, String> expected = entry.getValue();
                        if (!oldOrgId.equals(expected.get("org_id")) || !oldGroupId.equals(expected.get("group_id"))) {
                            teamsToRecreate.add(teamId);
                        }
                    }
                }
            }
        }

        // 合并所有需要删除的实体，一次性批量删除
        Set<String> allDeleteIds = new HashSet<>(teamsToDelete);
        allDeleteIds.addAll(teamsToRecreate);
        if (!allDeleteIds.isEmpty()) {
            List<DeleteItem> deleteList = new ArrayList<>();
            for (String tid : allDeleteIds) {
                if (trackedUsers.containsKey(tid)) {
                    deleteList.add(new DeleteItem("user", tid));
                }
                deleteList.add(new DeleteItem("team", tid));
            }

            // 批量预查询 + 并发删除
            String baseUrlDel = ojConfig.getBaseUrl().replaceAll("/+$", "");
            IdMaps maps = fetchIdMaps(baseUrlDel, ojConfig.getUsername(), ojConfig.getPassword());
            List<String> delErrors = batchDelete(ojConfig, deleteList, maps.userMap(), maps.teamMap());
            errors.addAll(delErrors);

            // 更新跟踪记录和账号状态
            for (String tid : allDeleteIds) {
                if (trackedUsers.containsKey(tid)) {
                    untrackEntity(contestId, "user", tid);
                }
                untrackEntity(contestId, "team", tid);
                contestAccountRepository.resetPushStateByContestIdAndUsername(contestId, tid);
            }
        }

        // --- 3. 删除多余的 Group（只处理当前 account_type 的）---
        Map<String, ContestOjEntity> currentTypeTrackedGroups = new LinkedHashMap<>();
        for (Map.Entry<String, ContestOjEntity> e : trackedGroups.entrySet()) {
            if (e.getKey().startsWith(accountType + ":")) {
                currentTypeTrackedGroups.put(e.getKey(), e.getValue());
            }
        }
        Set<String> currentTypeGroupIds = new HashSet<>();
        for (String k : currentTypeTrackedGroups.keySet()) {
            currentTypeGroupIds.add(k.substring(k.indexOf(':') + 1));
        }
        Set<String> groupsToDeleteIds = new HashSet<>(currentTypeGroupIds);
        groupsToDeleteIds.removeAll(expectedGroups.keySet());
        for (String groupId : groupsToDeleteIds) {
            untrackEntity(contestId, "group", accountType + ":" + groupId);
        }

        // --- 4. 删除多余的 Organization ---
        Set<String> orgsToDelete = new HashSet<>(trackedOrgs.keySet());
        orgsToDelete.removeAll(expectedOrgs.keySet());
        for (String orgId : orgsToDelete) {
            // DOMjudge 不支持通过 API/Web 删除 org，只记录
            untrackEntity(contestId, "organization", orgId);
        }

        // DOMjudge 连接信息（org/group 验证和串行预处理都需要）
        String baseUrl = ojConfig.getBaseUrl().replaceAll("/+$", "");
        String username = ojConfig.getUsername();
        String password = ojConfig.getPassword();

        // --- 5. 创建/确认 Organization ---
        // 非 force 模式下，已 tracked 的 org 直接跳过验证（信任本地记录）
        for (Map.Entry<String, String> e : expectedOrgs.entrySet()) {
            String orgId = e.getKey();
            String schoolName = e.getValue();
            if (trackedOrgs.containsKey(orgId)) {
                if (!force) {
                    continue;
                }
                // force 模式才逐个验证
                try {
                    HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/organizations/" + orgId, 10);
                    if (resp.statusCode() == 404) {
                        untrackEntity(contestId, "organization", orgId);
                    } else {
                        continue;
                    }
                } catch (Exception ex) {
                    continue;
                }
            }
            try {
                Map<String, String> data = new LinkedHashMap<>();
                data.put("id", orgId);
                data.put("name", schoolName);
                HttpResponse<String> resp = domjudgeClient.postFormRaw(baseUrl, username, password,
                        "/api/v4/organizations", data, 30);
                if (resp.statusCode() != 200 && resp.statusCode() != 201 && resp.statusCode() != 409) {
                    throw new RuntimeException("HTTP " + resp.statusCode() + " " + truncate(resp.body(), 100));
                }
                trackEntity(contestId, "organization", orgId, schoolName);
            } catch (Exception ex) {
                errors.add("Organization " + schoolName + ": " + truncate(String.valueOf(ex.getMessage()), 100));
            }
        }

        // --- 6. 创建/确认 Group（每个 account_type 独立的 category）---
        // 正赛和热身赛各自有独立的 category，不共用
        // external_id 格式: {prefix}-{account_type}-{group_name}
        for (Map.Entry<String, String> e : expectedGroups.entrySet()) {
            String groupId = e.getKey();
            String groupName = e.getValue();
            String trackedKey = accountType + ":" + groupId;
            String groupExtId = contest.getPrefix() + "-" + accountType + "-" + asciiSlugify(groupName);

            if (trackedGroups.containsKey(trackedKey)) {
                String entityNameRaw = trackedGroups.get(trackedKey).getEntityName();
                String actualGid = (entityNameRaw != null && !entityNameRaw.isEmpty())
                        ? entityNameRaw.split("\\|")[0] : groupId;
                String verifyCid = "warmup".equals(accountType)
                        ? (contest.getOjWarmupId() != null ? contest.getOjWarmupId() : contest.getPrefix() + "-warmup")
                        : (contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix());

                if (!force) {
                    // 非 force 模式：验证 group 是否仍存在于 DOMjudge
                    try {
                        HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                                "/api/v4/contests/" + verifyCid + "/groups/" + actualGid, 10);
                        if (resp.statusCode() == 200) {
                            // 存在，补全缺失的 categoryid
                            if (entityNameRaw != null && !entityNameRaw.isEmpty() && !entityNameRaw.contains("|")) {
                                Object catId = parseMap(resp.body()).get("categoryid");
                                if (catId != null) {
                                    trackedGroups.get(trackedKey).setEntityName(actualGid + "|" + catId);
                                    contestOjEntityRepository.save(trackedGroups.get(trackedKey));
                                }
                            }
                            continue;
                        } else if (resp.statusCode() == 404) {
                            // Group 已被删除，清除本地记录，继续往下走重新创建
                            untrackEntity(contestId, "group", trackedKey);
                            trackedGroups.remove(trackedKey);
                            // 不 continue，让代码走到下面的「创建新 category」逻辑
                        } else {
                            continue;
                        }
                    } catch (Exception ex) {
                        continue;
                    }
                } else {
                    // force 模式：验证是否还存在于 DOMjudge
                    try {
                        HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                                "/api/v4/contests/" + verifyCid + "/groups/" + actualGid, 10);
                        if (resp.statusCode() == 404) {
                            // Group 已被删除，清除本地记录，继续往下走重新创建
                            untrackEntity(contestId, "group", trackedKey);
                            trackedGroups.remove(trackedKey);
                            // 不 continue，让代码走到下面的「创建新 category」逻辑
                        } else if (resp.statusCode() == 200) {
                            Map<String, Object> existing = parseMap(resp.body());
                            // 获取 categoryid
                            Object catId = existing.get("categoryid");
                            if (catId == null) {
                                // 从 entity_name 中取
                                String[] parts = entityNameRaw != null ? entityNameRaw.split("\\|") : new String[0];
                                catId = parts.length >= 2 ? parts[1] : null;
                            }
                            // 补全 entity_name 中缺失的 categoryid
                            if (catId != null && (entityNameRaw == null || !entityNameRaw.contains("|"))) {
                                trackedGroups.get(trackedKey).setEntityName(actualGid + "|" + catId);
                                contestOjEntityRepository.save(trackedGroups.get(trackedKey));
                            }
                            Object extId = existing.get("externalid");
                            Object idVal = existing.get("id");
                            if (!groupExtId.equals(String.valueOf(extId)) && !groupExtId.equals(String.valueOf(idVal))) {
                                // external_id 不对，通过 Web 修正
                                if (catId != null) {
                                    DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(),
                                            ojConfig.getBaseUrl(), username, password);
                                    Map<String, Object> wresult = wc.setGroupExternalId(
                                            Integer.parseInt(String.valueOf(catId)), groupExtId, groupName);
                                    if (Boolean.TRUE.equals(wresult.get("ok"))) {
                                        // 更新 tracked entity_name
                                        trackedGroups.get(trackedKey).setEntityName(groupExtId + "|" + catId);
                                        contestOjEntityRepository.save(trackedGroups.get(trackedKey));
                                    }
                                }
                            }
                            continue;
                        } else {
                            continue;
                        }
                    } catch (Exception ex) {
                        continue;
                    }
                }
            }

            // 创建新 category
            try {
                // 用当前 account_type 对应的 contest-scoped API 创建 group
                String createCid = "warmup".equals(accountType)
                        ? (contest.getOjWarmupId() != null ? contest.getOjWarmupId() : contest.getPrefix() + "-warmup")
                        : (contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix());
                // 先按 external_id 查找已有 category（DOMjudge category 全局唯一且不可删除，
                // 重复创建会撞 external_id 唯一约束 → 422）；找到则直接复用并跟踪
                try {
                    HttpResponse<String> existResp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/contests/" + createCid + "/groups/" + groupExtId, 10);
                    if (existResp.statusCode() == 200) {
                        Map<String, Object> ext = parseMap(existResp.body());
                        String extId = ext.get("id") != null ? String.valueOf(ext.get("id")) : groupExtId;
                        String extCat = ext.get("categoryid") != null ? String.valueOf(ext.get("categoryid")) : null;
                        trackEntity(contestId, "group", trackedKey, extCat != null ? extId + "|" + extCat : extId);
                        continue;
                    }
                } catch (Exception ex) {
                    // 查询失败则忽略，继续走创建流程
                }
                Map<String, String> gdata = new LinkedHashMap<>();
                gdata.put("name", groupName);
                HttpResponse<String> resp = domjudgeClient.postFormRaw(baseUrl, username, password,
                        "/api/v4/contests/" + createCid + "/groups", gdata, 30);
                if (resp.statusCode() == 200 || resp.statusCode() == 201) {
                    Map<String, Object> respData = parseMap(resp.body());
                    String actualGroupId = respData.get("id") != null ? String.valueOf(respData.get("id")) : groupId;
                    // 获取 categoryid：查询 API 拿到完整信息
                    String categoryId = respData.get("categoryid") != null
                            ? String.valueOf(respData.get("categoryid")) : null;
                    if (categoryId == null) {
                        try {
                            HttpResponse<String> gresp = domjudgeClient.getRaw(baseUrl, username, password,
                                    "/api/v4/contests/" + createCid + "/groups/" + actualGroupId, 10);
                            if (gresp.statusCode() == 200) {
                                Object cid = parseMap(gresp.body()).get("categoryid");
                                if (cid != null) {
                                    categoryId = String.valueOf(cid);
                                }
                            }
                        } catch (Exception ex) {
                            // pass
                        }
                    }

                    // 通过 Web 设置 external id（API 创建时无法指定 external_id）
                    if (categoryId != null) {
                        DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(),
                                ojConfig.getBaseUrl(), username, password);
                        Map<String, Object> result = wc.setGroupExternalId(
                                Integer.parseInt(categoryId), groupExtId, groupName);
                        if (Boolean.TRUE.equals(result.get("ok"))) {
                            // 验证：通过 API 确认 external_id 确实生效了
                            try {
                                HttpResponse<String> vresp = domjudgeClient.getRaw(baseUrl, username, password,
                                        "/api/v4/contests/" + createCid + "/groups/" + groupExtId, 10);
                                if (vresp.statusCode() == 200) {
                                    actualGroupId = groupExtId;
                                }
                                // 如果验证失败，保持 actual_group_id 为原始 id
                            } catch (Exception ex) {
                                // pass
                            }
                        } else {
                            // external_id 设置失败，记录警告但继续
                            // 使用 category_id 作为 group 引用（DOMjudge 内部数字 ID 始终有效）
                            errors.add("Group " + groupName + ": external_id 设置失败 ("
                                    + result.getOrDefault("error", "") + "), 使用内部 ID " + categoryId);
                            actualGroupId = categoryId;
                        }
                    }
                    // entity_name 格式: "actual_group_id|categoryid"
                    String entityNameVal = categoryId != null ? actualGroupId + "|" + categoryId : actualGroupId;
                    trackEntity(contestId, "group", trackedKey, entityNameVal);
                } else if (resp.statusCode() == 409) {
                    // 已存在，查找已有的
                    try {
                        HttpResponse<String> gresp = domjudgeClient.getRaw(baseUrl, username, password,
                                "/api/v4/contests/" + createCid + "/groups/" + groupExtId, 10);
                        if (gresp.statusCode() == 200) {
                            Map<String, Object> gdata2 = parseMap(gresp.body());
                            Object catId = gdata2.get("categoryid");
                            trackEntity(contestId, "group", trackedKey,
                                    groupExtId + "|" + (catId == null ? "" : catId));
                        } else {
                            // 找不到，用 name 匹配
                            HttpResponse<String> gresp2 = domjudgeClient.getRaw(baseUrl, username, password,
                                    "/api/v4/contests/" + createCid + "/groups", 10);
                            if (gresp2.statusCode() == 200) {
                                boolean found = false;
                                for (Map<String, Object> g : parseList(gresp2.body())) {
                                    if (groupName.equals(String.valueOf(g.get("name")))) {
                                        Object catId = g.get("categoryid");
                                        trackEntity(contestId, "group", trackedKey,
                                                String.valueOf(g.get("id")) + "|" + (catId == null ? "" : catId));
                                        found = true;
                                        break;
                                    }
                                }
                                if (!found) {
                                    trackEntity(contestId, "group", trackedKey, groupId);
                                }
                            } else {
                                trackEntity(contestId, "group", trackedKey, groupId);
                            }
                        }
                    } catch (Exception ex) {
                        trackEntity(contestId, "group", trackedKey, groupId);
                    }
                } else {
                    throw new RuntimeException("HTTP " + resp.statusCode() + " " + truncate(resp.body(), 100));
                }
            } catch (Exception ex) {
                errors.add("Group " + groupName + ": " + truncate(String.valueOf(ex.getMessage()), 100));
            }
        }

        // --- 7. 创建新的 Team + User（并发推送）---
        List<ContestAccount> pendingAccounts = contestAccountRepository
                .findByContestIdAndAccountTypeAndPushStatusInOrderByIdAsc(contestId, accountType, List.of("pending", "failed"));

        int totalToPush = pendingAccounts.size();
        int prePhaseDone = success + failed;
        int totalOperations = prePhaseDone + totalToPush;
        if (progressCb != null) {
            progressCb.onProgress(success, failed, totalOperations, errors);
        }

        // 预先查找 group id 映射（避免并发时重复查询 DB）
        Map<String, ContestOjEntity> trackedGroupsCache = getTrackedEntities(contestId, "group");

        // 验证 group 在 DOMjudge 上确实存在（避免 team 创建时触发 auto-create）
        Set<String> validGroupIds = new HashSet<>();
        boolean groupVerifyFailed = false;
        if (!trackedGroupsCache.isEmpty()) {
            String verifyCid = "warmup".equals(accountType)
                    ? contest.getOjWarmupId()
                    : (contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix());
            if (verifyCid != null) {
                try {
                    HttpResponse<String> gresp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/contests/" + verifyCid + "/groups", 10);
                    if (gresp.statusCode() == 200) {
                        for (Map<String, Object> g : parseList(gresp.body())) {
                            Object gid = g.get("id");
                            if (gid != null) {
                                validGroupIds.add(String.valueOf(gid));
                            }
                            Object extId = g.get("externalid");
                            if (extId != null) {
                                validGroupIds.add(String.valueOf(extId));
                            }
                        }
                    } else {
                        groupVerifyFailed = true;
                    }
                } catch (Exception ex) {
                    groupVerifyFailed = true;
                }
            }
        }

        // 验证 organization 在 DOMjudge 上确实存在（避免 team 创建时触发 auto-create）
        Set<String> validOrgIds = new HashSet<>();
        boolean orgVerifyFailed = false;
        try {
            HttpResponse<String> oresp = domjudgeClient.getRaw(baseUrl, username, password,
                    "/api/v4/organizations", 10);
            if (oresp.statusCode() == 200) {
                for (Map<String, Object> o : parseList(oresp.body())) {
                    Object oid = o.get("id");
                    if (oid != null) {
                        validOrgIds.add(String.valueOf(oid));
                    }
                }
            } else {
                orgVerifyFailed = true;
            }
        } catch (Exception ex) {
            orgVerifyFailed = true;
        }

        // 如果验证请求失败，记录警告（推送仍继续，但可能触发 auto-create）
        if (groupVerifyFailed) {
            errors.add("⚠️ 无法验证 DOMjudge groups 列表，group_id 可能无效（有 auto-create 风险）");
        }
        if (orgVerifyFailed) {
            errors.add("⚠️ 无法验证 DOMjudge organizations 列表，org_id 可能无效（有 auto-create 风险）");
        }

        // 准备推送任务数据（纯数据，不含 DB 对象）
        List<Map<String, Object>> pushTasks = new ArrayList<>();
        for (ContestAccount account : pendingAccounts) {
            String teamId = account.getUsername();
            Map<String, String> expected = expectedTeams.get(teamId);
            if (expected == null) {
                continue;
            }
            // 解析 group id（tracked_key 格式: account_type:group_id）
            String actualGid = "";
            String expectedGroupId = expected.get("group_id");
            if (expectedGroupId != null && !expectedGroupId.isEmpty()) {
                String trackedKey = accountType + ":" + expectedGroupId;
                ContestOjEntity trackedGroup = trackedGroupsCache.get(trackedKey);
                if (trackedGroup != null && trackedGroup.getEntityName() != null
                        && !trackedGroup.getEntityName().isEmpty()) {
                    // entity_name 格式: "actual_group_id|categoryid" 或 "actual_group_id"
                    actualGid = trackedGroup.getEntityName().split("\\|")[0];
                } else {
                    actualGid = expectedGroupId;
                }
            }

            // 验证 group_id 在 DOMjudge 上确实存在，避免触发 auto-create
            if (!actualGid.isEmpty() && !validGroupIds.isEmpty() && !validGroupIds.contains(actualGid)) {
                errors.add("Team " + teamId + ": group '" + actualGid + "' 在 OJ 上不存在，跳过 group 关联");
                actualGid = "";  // 不传无效的 group_id
            }

            // 验证 org_id 在 DOMjudge 上确实存在，避免触发 auto-create
            String actualOrgId = expected.get("org_id");
            if (actualOrgId != null && !actualOrgId.isEmpty() && !validOrgIds.isEmpty() && !validOrgIds.contains(actualOrgId)) {
                errors.add("Team " + teamId + ": organization '" + actualOrgId + "' 在 OJ 上不存在，跳过 org 关联");
                actualOrgId = "";  // 不传无效的 org_id
            }

            Map<String, Object> task = new LinkedHashMap<>();
            task.put("account_id", account.getId());
            task.put("team_id", teamId);
            task.put("name", expected.get("name"));
            task.put("org_id", actualOrgId);
            task.put("group_id", actualGid);
            task.put("password", account.getPassword());
            pushTasks.add(task);
        }

        // 标记所有待推送为 pushing
        for (ContestAccount account : pendingAccounts) {
            account.setPushStatus("pushing");
            contestAccountRepository.save(account);
        }

        // --- 预处理：批量检查并删除已存在的 team/user（避免创建时冲突）---
        if (!pushTasks.isEmpty()) {
            // 批量获取 DOMjudge 上所有 user/team 的 ID 映射
            IdMaps preMaps = fetchIdMaps(baseUrl, username, password);
            // 筛选出已存在于 DOMjudge 的 team/user
            List<DeleteItem> preDeleteList = new ArrayList<>();
            for (Map<String, Object> task : pushTasks) {
                String tid = String.valueOf(task.get("team_id"));
                if (preMaps.userMap().containsKey(tid)) {
                    preDeleteList.add(new DeleteItem("user", tid));
                }
                if (preMaps.teamMap().containsKey(tid)) {
                    preDeleteList.add(new DeleteItem("team", tid));
                }
            }
            if (!preDeleteList.isEmpty()) {
                batchDelete(ojConfig, preDeleteList, preMaps.userMap(), preMaps.teamMap());
            }
        }

        // --- 并发推送（纯 HTTP 创建）---
        Map<String, ContestAccount> accountMap = new HashMap<>();
        for (ContestAccount a : pendingAccounts) {
            accountMap.put(a.getUsername(), a);
        }

        ExecutorService executor = Executors.newFixedThreadPool(Math.min(PUSH_CONCURRENCY, Math.max(1, pushTasks.size())));
        try {
            List<Future<Map<String, Object>>> futures = new ArrayList<>();
            // future → team_id 映射：future.get() 抛异常时仍能定位任务，避免账号卡在 pushing（B3）
            Map<Future<Map<String, Object>>, String> futureTeamIds = new HashMap<>();
            for (Map<String, Object> task : pushTasks) {
                Future<Map<String, Object>> f = executor.submit(() -> pushOne(baseUrl, username, password, task));
                futures.add(f);
                futureTeamIds.put(f, String.valueOf(task.get("team_id")));
            }
            for (Future<Map<String, Object>> future : futures) {
                Map<String, Object> result;
                try {
                    result = future.get();
                } catch (Exception ex) {
                    // 用任务携带的真实 team_id 构造失败结果，走下方统一失败分支（标记 failed 并落库）
                    Map<String, Object> err = new LinkedHashMap<>();
                    err.put("team_id", futureTeamIds.get(future));
                    err.put("ok", false);
                    err.put("error", truncate(String.valueOf(ex.getMessage()), 200));
                    result = err;
                }
                String teamId = String.valueOf(result.get("team_id"));
                ContestAccount account = accountMap.get(teamId);
                if (account == null) {
                    continue;
                }
                if (Boolean.TRUE.equals(result.get("ok"))) {
                    account.setPushStatus("pushed");
                    account.setPushedAt(LocalDateTime.now());
                    account.setPushError(null);
                    Map<String, String> expected = expectedTeams.getOrDefault(teamId, Map.of());
                    String entityMeta = expected.getOrDefault("name", "") + "|"
                            + expected.getOrDefault("org_id", "") + "|"
                            + expected.getOrDefault("group_id", "");
                    trackEntity(contestId, "team", teamId, entityMeta);
                    trackEntity(contestId, "user", teamId, teamId);
                    success++;
                } else {
                    account.setPushStatus("failed");
                    account.setPushError(String.valueOf(result.get("error")));
                    failed++;
                    errors.add(teamId + ": " + result.get("error"));
                }
                contestAccountRepository.save(account);
                if (progressCb != null) {
                    progressCb.onProgress(success, failed, totalOperations, errors);
                }
            }
        } finally {
            executor.shutdown();
        }

        // --- 8. 推送完成后，更新比赛的 teamCategories（限制参赛分组）---
        // 收集当前 account_type 的 group 的 categoryid
        Map<String, ContestOjEntity> trackedGroupsFinal = getTrackedEntities(contestId, "group");
        List<String> targetCatIds = new ArrayList<>();
        for (Map.Entry<String, ContestOjEntity> entry : trackedGroupsFinal.entrySet()) {
            if (!entry.getKey().startsWith(accountType + ":")) {
                continue;
            }
            // entity_name 格式: "actual_group_id|categoryid"
            String en = entry.getValue().getEntityName();
            if (en != null && !en.isEmpty()) {
                String[] parts = en.split("\\|");
                if (parts.length >= 2 && !parts[1].isEmpty()) {
                    targetCatIds.add(parts[1]);
                }
            }
        }

        if (!targetCatIds.isEmpty()) {
            try {
                String ojCidExt = "warmup".equals(accountType)
                        ? (contest.getOjWarmupId() != null ? contest.getOjWarmupId() : contest.getPrefix() + "-warmup")
                        : (contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix());
                if (ojCidExt != null) {
                    Object contestCid = null;
                    HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/contests/" + ojCidExt, 10);
                    if (resp.statusCode() == 200) {
                        Map<String, Object> cdata = parseMap(resp.body());
                        contestCid = cdata.get("cid") != null ? cdata.get("cid") : cdata.get("id");
                    }
                    if (contestCid != null) {
                        DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(),
                                ojConfig.getBaseUrl(), username, password);
                        Map<String, Object> settings = new LinkedHashMap<>();
                        settings.put("teamCategoryIds", targetCatIds);
                        settings.put("openToAllTeams", false);
                        wc.updateContestSettings(Integer.parseInt(String.valueOf(contestCid)), settings);
                    }
                }
            } catch (Exception ex) {
                // pass
            }
        }

        Map<String, Object> results = new LinkedHashMap<>();
        results.put("success", success);
        results.put("failed", failed);
        results.put("errors", errors);
        return results;
    }

    /** 推送单个 team+user，返回结果 — 对应 _push_one */
    private Map<String, Object> pushOne(String baseUrl, String username, String password, Map<String, Object> task) {
        String teamId = String.valueOf(task.get("team_id"));
        try {
            // 创建 team
            Map<String, String> teamData = new LinkedHashMap<>();
            teamData.put("id", teamId);
            String name = String.valueOf(task.get("name"));
            teamData.put("name", name);
            teamData.put("display_name", name);
            Object orgId = task.get("org_id");
            if (orgId != null && !String.valueOf(orgId).isEmpty()) {
                teamData.put("organization_id", String.valueOf(orgId));
            }
            Object groupId = task.get("group_id");
            if (groupId != null && !String.valueOf(groupId).isEmpty()) {
                teamData.put("group_ids[]", String.valueOf(groupId));
            }
            HttpResponse<String> resp = domjudgeClient.postFormRaw(baseUrl, username, password,
                    "/api/v4/teams", teamData, 30);
            if (resp.statusCode() != 200 && resp.statusCode() != 201) {
                return failResult(teamId, "Team: HTTP " + resp.statusCode() + " " + truncate(resp.body(), 100));
            }

            // 创建 user
            Map<String, String> userData = new LinkedHashMap<>();
            userData.put("username", teamId);
            userData.put("name", name);
            userData.put("password", String.valueOf(task.get("password")));
            userData.put("enabled", "true");
            userData.put("team_id", teamId);
            userData.put("roles[]", "team");
            resp = domjudgeClient.postFormRaw(baseUrl, username, password, "/api/v4/users", userData, 30);
            if (resp.statusCode() != 200 && resp.statusCode() != 201) {
                return failResult(teamId, "User: HTTP " + resp.statusCode() + " " + truncate(resp.body(), 100));
            }

            Map<String, Object> ok = new LinkedHashMap<>();
            ok.put("team_id", teamId);
            ok.put("ok", true);
            ok.put("error", null);
            return ok;
        } catch (Exception e) {
            return failResult(teamId, truncate(String.valueOf(e.getMessage()), 200));
        }
    }

    private Map<String, Object> failResult(String teamId, String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("team_id", teamId);
        m.put("ok", false);
        m.put("error", error);
        return m;
    }

    // ==================== 归档清理 ====================

    /**
     * 归档清理：删除该比赛推送到 DOMjudge 的所有实体 — 对应 cleanup_contest_entities。
     *
     * 删除顺序：user → team → group(category) → organization → contest
     * 通过 external_id 前缀识别属于该比赛的资产。
     *
     * 返回: {"deleted": int, "failed": int, "errors": list[str]}
     */
    // 同 pushContestToDomjudge：清理流程含远程删除调用，不包长事务（B5）
    public Map<String, Object> cleanupContestEntities(Long contestId) {
        Contest contest = contestRepository.findById(contestId).orElse(null);
        if (contest == null) {
            return cleanupResult("比赛不存在");
        }

        if (contest.getOjConfigId() == null) {
            return cleanupResult("OJ 配置不存在");
        }
        OjConfig ojConfig = ojConfigRepository.findById(contest.getOjConfigId()).orElse(null);
        if (ojConfig == null) {
            return cleanupResult("OJ 配置不存在");
        }

        String baseUrl = ojConfig.getBaseUrl().replaceAll("/+$", "");
        String username = ojConfig.getUsername();
        String password = ojConfig.getPassword();
        int deleted = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();

        // --- 1. 删除 user + team（批量并发）---
        List<DeleteItem> deleteList = new ArrayList<>();
        for (String entityType : List.of("user", "team")) {
            for (ContestOjEntity entity : contestOjEntityRepository.findByContestIdAndEntityType(contestId, entityType)) {
                deleteList.add(new DeleteItem(entityType, entity.getEntityId()));
            }
        }

        if (!deleteList.isEmpty()) {
            List<String> delErrors = batchDelete(ojConfig, deleteList, null, null);
            errors.addAll(delErrors);
            failed += delErrors.size();
            deleted += deleteList.size() - delErrors.size();
        }

        // --- 2. 删除 group (category) — 通过 API 查找以 prefix 开头的 category ---
        DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(), username, password);

        // 查询所有 groups，找到以比赛 prefix 开头的（我们创建的）
        try {
            // 用正赛 contest scope 查
            String cidContest = contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix();
            HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                    "/api/v4/contests/" + cidContest + "/groups", 10);
            List<Map<String, Object>> allGroups = resp.statusCode() == 200 ? parseList(resp.body()) : new ArrayList<>();
            // 也查热身赛
            String cidWarmup = contest.getOjWarmupId();
            if (cidWarmup != null) {
                HttpResponse<String> resp2 = domjudgeClient.getRaw(baseUrl, username, password,
                        "/api/v4/contests/" + cidWarmup + "/groups", 10);
                if (resp2.statusCode() == 200) {
                    Set<String> existingIds = new HashSet<>();
                    for (Map<String, Object> g : allGroups) {
                        existingIds.add(String.valueOf(g.get("id")));
                    }
                    for (Map<String, Object> g : parseList(resp2.body())) {
                        if (!existingIds.contains(String.valueOf(g.get("id")))) {
                            allGroups.add(g);
                        }
                    }
                }
            }

            for (Map<String, Object> g : allGroups) {
                String gid = String.valueOf(g.getOrDefault("id", ""));
                if (gid.startsWith(contest.getPrefix() + "-")) {
                    Object catId = g.get("categoryid");
                    if (catId != null) {
                        try {
                            wc.deleteCategory(Integer.parseInt(String.valueOf(catId)));
                            deleted++;
                        } catch (Exception e) {
                            failed++;
                            errors.add("删除 category " + gid + ": " + truncate(String.valueOf(e.getMessage()), 100));
                        }
                    }
                }
            }
        } catch (Exception e) {
            errors.add("查询 groups 失败: " + truncate(String.valueOf(e.getMessage()), 100));
        }

        // --- 3. 删除 organization (affiliation) — 以 prefix 开头的 ---
        try {
            HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                    "/api/v4/organizations", 10);
            if (resp.statusCode() == 200) {
                for (Map<String, Object> org : parseList(resp.body())) {
                    String orgId = String.valueOf(org.getOrDefault("id", ""));
                    if (orgId.startsWith(contest.getPrefix())) {
                        // DOMjudge API 中 organization 的数字 ID 字段是 affilid
                        Object orgNumericId = org.get("affilid");
                        if (orgNumericId != null) {
                            try {
                                wc.deleteOrganization(Integer.parseInt(String.valueOf(orgNumericId)));
                                deleted++;
                            } catch (Exception e) {
                                failed++;
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            errors.add("清理 affiliations 失败: " + truncate(String.valueOf(e.getMessage()), 100));
        }

        // --- 4. 删除 DOMjudge 上的比赛 ---
        List<String> contestIds = new ArrayList<>();
        if (contest.getOjContestId() != null) {
            contestIds.add(contest.getOjContestId());
        }
        if (contest.getOjWarmupId() != null) {
            contestIds.add(contest.getOjWarmupId());
        }
        for (String cidExt : contestIds) {
            if (cidExt == null || cidExt.isEmpty()) {
                continue;
            }
            try {
                HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                        "/api/v4/contests/" + cidExt, 10);
                if (resp.statusCode() == 200) {
                    Object numericCid = parseMap(resp.body()).get("cid");
                    if (numericCid != null) {
                        wc.deleteContest(Integer.parseInt(String.valueOf(numericCid)));
                        deleted++;
                    }
                }
            } catch (Exception e) {
                failed++;
                errors.add("删除 contest " + cidExt + ": " + truncate(String.valueOf(e.getMessage()), 100));
            }
        }

        // 清除所有实体跟踪记录
        contestOjEntityRepository.deleteByContestId(contestId);

        // 重置账号推送状态
        contestAccountRepository.resetPushStateByContestId(contestId);

        // 清除比赛的 OJ contest ID（已删除）
        contest.setOjContestId(null);
        contest.setOjWarmupId(null);
        contestRepository.save(contest);

        Map<String, Object> results = new LinkedHashMap<>();
        results.put("deleted", deleted);
        results.put("failed", failed);
        results.put("errors", errors);
        return results;
    }

    // ==================== 工具 ====================

    /** push_contest_to_domjudge 的早期返回（{"success", "failed", "errors"}） */
    private Map<String, Object> simpleResult(String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("success", 0);
        m.put("failed", 0);
        List<String> errs = new ArrayList<>();
        errs.add(error);
        m.put("errors", errs);
        return m;
    }

    /** cleanup_contest_entities 的早期返回（{"deleted", "failed", "errors"}） */
    private Map<String, Object> cleanupResult(String error) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deleted", 0);
        m.put("failed", 0);
        List<String> errs = new ArrayList<>();
        errs.add(error);
        m.put("errors", errs);
        return m;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> parseMap(String body) {
        if (body == null || body.isBlank()) {
            return new LinkedHashMap<>();
        }
        try {
            Object o = mapper.readValue(body, Object.class);
            if (o instanceof Map<?, ?> m) {
                return (Map<String, Object>) m;
            }
            return new LinkedHashMap<>();
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> parseList(String body) {
        if (body == null || body.isBlank()) {
            return new ArrayList<>();
        }
        try {
            Object o = mapper.readValue(body, Object.class);
            if (o instanceof List<?> l) {
                return (List<Map<String, Object>>) l;
            }
            return new ArrayList<>();
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
