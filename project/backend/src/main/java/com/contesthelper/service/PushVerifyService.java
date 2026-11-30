package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.ContestOjEntity;
import com.contesthelper.model.OjConfig;
import com.contesthelper.model.Registration;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.model.SeatAssignment;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestOjEntityRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 推送校验服务 — 对比本地记录和 DOMjudge 实际状态。
 * 对应 Python 的 services/push_verify.py（verify_push_status）。
 *
 * 检查项：
 * 1. 本地标记 pushed 但 DOMjudge 上不存在 team
 * 2. 本地标记 pushed 但 DOMjudge 上不存在 user
 * 3. team 的 group 归属是否和本地期望一致
 * 4. team 的 organization 是否和本地期望一致
 *
 * 注意：DOMjudge API 不返回用户密码，密码一致性无法直接验证。
 */
@Service
public class PushVerifyService {

    private final ContestRepository contestRepository;
    private final OjConfigRepository ojConfigRepository;
    private final RegistrationFormRepository registrationFormRepository;
    private final RegistrationRepository registrationRepository;
    private final ContestAccountRepository contestAccountRepository;
    private final ContestOjEntityRepository contestOjEntityRepository;
    private final ContestPushService contestPushService;
    private final DomjudgeClient domjudgeClient;
    private final DomjudgeWebClientFactory webClientFactory;
    private final SeatAssignmentRepository seatAssignmentRepository;
    private final SeatRepository seatRepository;
    private final RoomRepository roomRepository;
    private final ObjectMapper mapper = new ObjectMapper();

    public PushVerifyService(ContestRepository contestRepository,
                             OjConfigRepository ojConfigRepository,
                             RegistrationFormRepository registrationFormRepository,
                             RegistrationRepository registrationRepository,
                             ContestAccountRepository contestAccountRepository,
                             ContestOjEntityRepository contestOjEntityRepository,
                             ContestPushService contestPushService,
                             DomjudgeClient domjudgeClient,
                             DomjudgeWebClientFactory webClientFactory) {
        this(contestRepository, ojConfigRepository, registrationFormRepository, registrationRepository,
                contestAccountRepository, contestOjEntityRepository, contestPushService,
                domjudgeClient, webClientFactory, null, null, null);
    }

    @Autowired
    public PushVerifyService(ContestRepository contestRepository,
                             OjConfigRepository ojConfigRepository,
                             RegistrationFormRepository registrationFormRepository,
                             RegistrationRepository registrationRepository,
                             ContestAccountRepository contestAccountRepository,
                             ContestOjEntityRepository contestOjEntityRepository,
                             ContestPushService contestPushService,
                             DomjudgeClient domjudgeClient,
                             DomjudgeWebClientFactory webClientFactory,
                             SeatAssignmentRepository seatAssignmentRepository,
                             SeatRepository seatRepository,
                             RoomRepository roomRepository) {
        this.contestRepository = contestRepository;
        this.ojConfigRepository = ojConfigRepository;
        this.registrationFormRepository = registrationFormRepository;
        this.registrationRepository = registrationRepository;
        this.contestAccountRepository = contestAccountRepository;
        this.contestOjEntityRepository = contestOjEntityRepository;
        this.contestPushService = contestPushService;
        this.domjudgeClient = domjudgeClient;
        this.webClientFactory = webClientFactory;
        this.seatAssignmentRepository = seatAssignmentRepository;
        this.seatRepository = seatRepository;
        this.roomRepository = roomRepository;
    }

    /**
     * 校验已推送账号和 DOMjudge 的一致性 — 对应 verify_push_status。
     *
     * account_type: "contest" / "warmup" / "all"
     *
     * 返回: {
     *   "total_checked": int,
     *   "consistent": int,
     *   "issues": [{"username", "display_name", "issue", "detail"}],
     *   "orphans": [{"username", "display_name", "issue", "detail"}]
     * }
     */
    public Map<String, Object> verifyPushStatus(Long contestId) {
        return verifyPushStatus(contestId, "contest");
    }

    public Map<String, Object> verifyPushStatus(Long contestId, String accountType) {
        Contest contest = contestRepository.findById(contestId).orElse(null);
        if (contest == null) {
            return errorResult("比赛不存在");
        }

        if (contest.getOjConfigId() == null) {
            return errorResult("OJ 配置不存在");
        }
        OjConfig ojConfig = ojConfigRepository.findById(contest.getOjConfigId()).orElse(null);
        if (ojConfig == null) {
            return errorResult("OJ 配置不存在");
        }

        String accType = accountType == null ? "contest" : accountType;

        // 获取已推送的账号
        List<ContestAccount> pushedAccounts = "all".equals(accType)
                ? contestAccountRepository.findByContestIdAndPushStatus(contestId, "pushed")
                : contestAccountRepository.findByContestIdAndPushStatusAndAccountType(contestId, "pushed", accType);

        if (pushedAccounts.isEmpty()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("total_checked", 0);
            m.put("consistent", 0);
            m.put("issues", new ArrayList<>());
            m.put("orphans", new ArrayList<>());
            return m;
        }

        // 从 DOMjudge 批量获取 teams 和 users
        String baseUrl = ojConfig.getBaseUrl().replaceAll("/+$", "");
        String username = ojConfig.getUsername();
        String password = ojConfig.getPassword();

        HttpResponse<String> teamsResp;
        HttpResponse<String> usersResp;
        HttpResponse<String> orgsResp;
        try {
            teamsResp = domjudgeClient.getRaw(baseUrl, username, password, "/api/v4/teams", 30);
            usersResp = domjudgeClient.getRaw(baseUrl, username, password, "/api/v4/users", 30);
            orgsResp = domjudgeClient.getRaw(baseUrl, username, password, "/api/v4/organizations", 30);
        } catch (Exception e) {
            return errorResult("连接 DOMjudge 失败: " + e.getMessage());
        }

        if (teamsResp.statusCode() != 200 || usersResp.statusCode() != 200) {
            Map<String, Object> m = errorResult("获取 DOMjudge 数据失败");
            m.put("orphans", new ArrayList<>());
            return m;
        }

        // 构建查找表
        Map<String, Map<String, Object>> djTeams = new HashMap<>();
        for (Map<String, Object> t : parseList(teamsResp.body())) {
            Object tid = t.get("id");
            if (tid != null && !String.valueOf(tid).isEmpty()) {
                djTeams.put(String.valueOf(tid), t);
            }
        }

        Map<String, Map<String, Object>> djUsers = new HashMap<>();
        for (Map<String, Object> u : parseList(usersResp.body())) {
            Object uname = u.get("username");
            if (uname != null && !String.valueOf(uname).isEmpty()) {
                djUsers.put(String.valueOf(uname), u);
            }
        }

        Set<String> djOrgs = new HashSet<>();
        if (orgsResp.statusCode() == 200) {
            for (Map<String, Object> o : parseList(orgsResp.body())) {
                Object oid = o.get("id");
                if (oid != null && !String.valueOf(oid).isEmpty()) {
                    djOrgs.add(String.valueOf(oid));
                }
            }
        }

        // 获取期望的 group/org 信息
        RegistrationForm form = contest.getFormId() == null ? null
                : registrationFormRepository.findById(contest.getFormId()).orElse(null);
        List<Object> formFields = (form != null && form.getFields() != null) ? form.getFields() : List.of();
        Map<String, Object> sourceGroups = (form != null && form.getSourceGroups() != null)
                ? form.getSourceGroups() : Map.of();

        // 获取 tracked group 映射（我们的 group_id -> DOMjudge 实际 group id）
        // entity_id 格式为 "account_type:group_id"，entity_name 是 DOMjudge 的实际 id（如 dj-6）
        Map<String, String> groupIdMap = new HashMap<>();
        for (ContestOjEntity e : contestOjEntityRepository.findByContestIdAndEntityType(contestId, "group")) {
            groupIdMap.put(e.getEntityId(), e.getEntityName());
        }

        List<Map<String, Object>> issues = new ArrayList<>();
        int consistent = 0;
        String schoolKey = ContestPushService.findSchoolKey(formFields);

        // 批量加载已分配座位信息，用于校验 DOMjudge team location[description]
        Map<Long, String> saLocationMap = new HashMap<>();
        if (seatAssignmentRepository != null && seatRepository != null && roomRepository != null) {
            Set<Long> saIds = new HashSet<>();
            for (ContestAccount acc : pushedAccounts) {
                if (acc.getSeatAssignmentId() != null) saIds.add(acc.getSeatAssignmentId());
            }
            if (!saIds.isEmpty()) {
                List<SeatAssignment> sas = seatAssignmentRepository.findAllById(saIds);
                Set<Long> seatIds = new HashSet<>();
                for (SeatAssignment sa : sas) {
                    if (sa.getSeatId() != null) seatIds.add(sa.getSeatId());
                }
                Map<Long, Seat> seatMap = new HashMap<>();
                Set<Long> roomIds = new HashSet<>();
                if (!seatIds.isEmpty()) {
                    for (Seat s : seatRepository.findAllById(seatIds)) {
                        seatMap.put(s.getId(), s);
                        if (s.getRoomId() != null) roomIds.add(s.getRoomId());
                    }
                }
                Map<Long, Room> roomMap = new HashMap<>();
                if (!roomIds.isEmpty()) {
                    for (Room r : roomRepository.findAllById(roomIds)) {
                        roomMap.put(r.getId(), r);
                    }
                }
                for (SeatAssignment sa : sas) {
                    Seat s = sa.getSeatId() == null ? null : seatMap.get(sa.getSeatId());
                    Room r = s == null ? null : roomMap.get(s.getRoomId());
                    if (s != null && r != null) {
                        saLocationMap.put(sa.getId(), ContestPushService.formatTeamLocation(r.getName(), s.getSeatNo(), s.getLabel()));
                    }
                }
            }
        }

        for (ContestAccount account : pushedAccounts) {
            String username2 = account.getUsername();
            List<String> problems = new ArrayList<>();

            // 检查 team 是否存在（team id == username）
            Map<String, Object> team = djTeams.get(username2);
            if (team == null) {
                problems.add("team 不存在于 DOMjudge");
            } else {
                if (!java.util.Objects.equals(account.getDisplayName(), team.get("name"))) problems.add("team 展示名称不一致");
                // 检查座位位置 location[description] 一致性
                String expectedLocation = account.getSeatAssignmentId() == null ? ""
                        : saLocationMap.getOrDefault(account.getSeatAssignmentId(), "");
                if (!expectedLocation.isEmpty()) {
                    String actualLocation = "";
                    if (team.get("location") instanceof Map<?, ?> loc && loc.get("description") != null) {
                        actualLocation = String.valueOf(loc.get("description"));
                    }
                    if (!expectedLocation.equals(actualLocation)) {
                        problems.add("team 座位位置不一致（期望「" + expectedLocation
                                + "」，实际「" + (actualLocation.isEmpty() ? "未设置" : actualLocation) + "」）");
                    }
                }
                // 检查 group 和 org 归属
                if (account.getRegistrationId() != null) {
                    Registration reg = registrationRepository.findById(account.getRegistrationId()).orElse(null);
                    if (reg != null) {
                        // 期望的 group
                        Object gv = sourceGroups.get(reg.getSource());
                        String groupValue = gv == null ? "" : String.valueOf(gv);
                        if (!groupValue.isEmpty()) {
                            String ourGroupId = contest.getPrefix() + ContestPushService.slugify(groupValue);
                            // tracked_key 格式: account_type:group_id
                            String accType2 = account.getAccountType() != null ? account.getAccountType() : "contest";
                            String trackedKey = accType2 + ":" + ourGroupId;
                            String rawEntityName = groupIdMap.getOrDefault(trackedKey, ourGroupId);
                            // entity_name 格式: "actual_group_id|categoryid"，取 | 前的部分
                            String expectedDjGroup = (rawEntityName != null && !rawEntityName.isEmpty())
                                    ? rawEntityName.split("\\|")[0] : ourGroupId;
                            List<String> actualGroups = stringList(team.get("group_ids"));
                            if (!actualGroups.contains(expectedDjGroup)) {
                                problems.add("group 不一致（期望 " + expectedDjGroup + "，实际 " + actualGroups + "）");
                            }
                        }

                        // 期望的 org
                        if (reg.getData() != null) {
                            String school = "";
                            if (schoolKey != null) {
                                Object sv = reg.getData().get(schoolKey);
                                school = sv == null ? "" : String.valueOf(sv);
                            }
                            if (!school.isEmpty()) {
                                String expectedOrgId = contest.getPrefix() + ContestPushService.slugify(school);
                                // 检查 org 是否存在于 DOMjudge
                                if (!djOrgs.contains(expectedOrgId)) {
                                    problems.add("organization 不存在于 DOMjudge（" + expectedOrgId + "）");
                                } else {
                                    Object actualOrg = team.get("organization_id");
                                    String actualOrgStr = actualOrg == null ? "" : String.valueOf(actualOrg);
                                    if (!expectedOrgId.equals(actualOrgStr)) {
                                        problems.add("organization 不一致（期望 " + expectedOrgId
                                                + "，实际 " + actualOrgStr + "）");
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 检查 user 是否存在
            Map<String, Object> remoteUser = djUsers.get(username2);
            if (remoteUser == null) {
                problems.add("user 不存在于 DOMjudge");
            } else {
                if (!java.util.Objects.equals(account.getDisplayName(), remoteUser.get("name"))) problems.add("user 展示名称不一致");
                Object bound = remoteUser.get("team_id");
                if (bound == null || (!String.valueOf(bound).equals(username2)
                        && (team == null || !String.valueOf(bound).equals(String.valueOf(team.get("teamid")))))) {
                    problems.add("user 绑定的队伍不一致，需要人工核对");
                }
            }

            if (!problems.isEmpty()) {
                Map<String, Object> issue = new LinkedHashMap<>();
                issue.put("username", username2);
                issue.put("display_name", account.getDisplayName());
                issue.put("issue", String.join("; ", problems));
                issue.put("detail", "");
                issues.add(issue);
            } else {
                consistent++;
            }
        }

        // --- 检测孤儿 team：DOMjudge 上有该比赛前缀的 team 但本地没有记录 ---
        Set<String> allLocalUsernames = new HashSet<>(contestAccountRepository.findUsernamesByContestId(contestId));
        List<Map<String, Object>> orphans = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> e : djTeams.entrySet()) {
            String teamId = e.getKey();
            if ("domjudge".equals(teamId) || "exteam".equals(teamId)) {
                continue;
            }
            if (teamId.startsWith(contest.getPrefix()) && !allLocalUsernames.contains(teamId)) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("username", teamId);
                o.put("display_name", String.valueOf(e.getValue().getOrDefault("name", "")));
                o.put("issue", "待核对 team：远端同前缀，但本地无记录；不会自动删除");
                o.put("detail", "orphan_team");
                orphans.add(o);
            }
        }

        // --- 检测孤儿 organization：有比赛前缀但本地不需要的 ---
        Map<String, String> expectedOrgs = contestPushService.computeExpectedOrgs(contest, formFields);
        for (String orgId : djOrgs) {
            if (orgId.startsWith(contest.getPrefix()) && !expectedOrgs.containsKey(orgId)) {
                Map<String, Object> o = new LinkedHashMap<>();
                o.put("username", orgId);
                o.put("display_name", "Organization: " + orgId);
                o.put("issue", "共享 organization：本地当前未使用，保留远端资源");
                o.put("detail", "orphan_org");
                orphans.add(o);
            }
        }

        // --- 检查 organization 名称一致性 + auto-create 检测 ---
        if (orgsResp.statusCode() == 200) {
            Map<String, Map<String, Object>> djOrgsData = new HashMap<>();
            for (Map<String, Object> o : parseList(orgsResp.body())) {
                Object oid = o.get("id");
                if (oid != null && !String.valueOf(oid).isEmpty()) {
                    djOrgsData.put(String.valueOf(oid), o);
                }
            }
            for (Map.Entry<String, String> e : expectedOrgs.entrySet()) {
                String orgId = e.getKey();
                String expectedName = e.getValue();
                Map<String, Object> orgData = djOrgsData.get(orgId);
                if (orgData != null) {
                    String actualName = String.valueOf(orgData.getOrDefault("name", ""));
                    if (!expectedName.equals(actualName)) {
                        // 特别标记 auto-create 问题
                        String detailType = "org_name_mismatch";
                        if (actualName.contains("auto-create during import")) {
                            detailType = "auto_created_org";
                        }
                        Map<String, Object> issue = new LinkedHashMap<>();
                        issue.put("username", orgId);
                        issue.put("display_name", "Organization: " + expectedName);
                        issue.put("issue", "organization 名称不一致（期望「" + expectedName
                                + "」，实际「" + actualName + "」）");
                        issue.put("detail", detailType);
                        issues.add(issue);
                    }
                }
            }

            // 检测所有带 "auto-create during import" 后缀的 organization（可能不在 expected 中）
            for (Map.Entry<String, Map<String, Object>> e : djOrgsData.entrySet()) {
                String orgId = e.getKey();
                String orgName = String.valueOf(e.getValue().getOrDefault("name", ""));
                if (orgName.contains("auto-create during import")
                        && orgId.startsWith(contest.getPrefix())
                        && !expectedOrgs.containsKey(orgId)) {
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("username", orgId);
                    o.put("display_name", "Organization: " + orgName);
                    o.put("issue", "auto-create 垃圾数据：DOMjudge 自动创建的 organization（" + orgName + "）");
                    o.put("detail", "auto_created_org");
                    orphans.add(o);
                }
            }
        }

        // --- 检测孤儿 group 和空 group ---
        Map<String, String> expectedGroups = contestPushService.computeExpectedGroups(contest);
        // 期望的 external id 格式: {prefix}-{type}-{slug}
        Set<String> expectedExtIds = new HashSet<>();
        for (String gname : expectedGroups.values()) {
            expectedExtIds.add(contest.getPrefix() + "-contest-" + ContestPushService.asciiSlugify(gname));
            expectedExtIds.add(contest.getPrefix() + "-warmup-" + ContestPushService.asciiSlugify(gname));
        }

        // 统计每个 group 有多少 team（从已获取的 dj_teams 中计算）
        Map<String, Integer> groupTeamCount = new HashMap<>();
        for (Map<String, Object> teamData : djTeams.values()) {
            for (String gid : stringList(teamData.get("group_ids"))) {
                groupTeamCount.merge(gid, 1, Integer::sum);
            }
        }

        String ojCidContest = contest.getOjContestId() != null ? contest.getOjContestId() : contest.getPrefix();
        String ojCidWarmup = contest.getOjWarmupId() != null ? contest.getOjWarmupId() : contest.getPrefix() + "-warmup";

        for (String cid : List.of(ojCidContest, ojCidWarmup)) {
            if (cid == null) {
                continue;
            }
            try {
                HttpResponse<String> gresp = domjudgeClient.getRaw(baseUrl, username, password,
                        "/api/v4/contests/" + cid + "/groups", 10);
                if (gresp.statusCode() == 200) {
                    for (Map<String, Object> g : parseList(gresp.body())) {
                        String gId = String.valueOf(g.getOrDefault("id", ""));
                        String gName = String.valueOf(g.getOrDefault("name", ""));
                        // 检测 auto-create 垃圾数据
                        if (gName.contains("auto-create during import")) {
                            orphans.add(groupOrphan(cid + "/" + gId, "Group: " + gName + " (" + gId + ")",
                                    "auto-create 垃圾数据：DOMjudge 自动创建的 group（" + gName + "）", "auto_created_group"));
                            continue;
                        }
                        // 检查是否是我们的 group（external id 以比赛前缀开头）
                        if (gId.startsWith(contest.getPrefix() + "-")) {
                            if (!expectedExtIds.contains(gId)) {
                                orphans.add(groupOrphan(cid + "/" + gId, "Group: " + gName + " (" + gId + ")",
                                        "孤儿 group：DOMjudge 上存在但本地不需要", "orphan_group"));
                            } else if (groupTeamCount.getOrDefault(gId, 0) == 0) {
                                // group 存在但没有任何 team 属于它
                                orphans.add(groupOrphan(cid + "/" + gId, "Group: " + gName + " (" + gId + ")",
                                        "空 group：没有任何 team 属于该分组，建议清理", "empty_group"));
                            }
                        }
                    }
                }
            } catch (Exception e) {
                // pass
            }
        }

        // --- 检查 contest 的 teamCategories 是否正确设置（通过 Web 编辑页面）---
        try {
            DomjudgeWebClient wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(), username, password);
            for (String[] pair : new String[][]{{"contest", ojCidContest}, {"warmup", ojCidWarmup}}) {
                String checkType = pair[0];
                String checkCid = pair[1];
                if (checkCid == null) {
                    continue;
                }
                if (!"all".equals(accType) && !accType.equals(checkType)) {
                    continue;
                }

                // 从 DOMjudge API 查询该 contest 下属于当前 type 的 group 的 categoryid
                String expectedExtPrefix = contest.getPrefix() + "-" + checkType + "-";
                Set<String> expectedCatIds = new HashSet<>();
                try {
                    HttpResponse<String> gresp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/contests/" + checkCid + "/groups", 10);
                    if (gresp.statusCode() == 200) {
                        for (Map<String, Object> g : parseList(gresp.body())) {
                            if (String.valueOf(g.getOrDefault("id", "")).startsWith(expectedExtPrefix)) {
                                Object catId = g.get("categoryid");
                                if (catId != null) {
                                    expectedCatIds.add(String.valueOf(catId));
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    continue;
                }

                if (expectedCatIds.isEmpty()) {
                    // group 还没创建，报缺失
                    if (!expectedGroups.isEmpty()) {
                        Map<String, Object> issue = new LinkedHashMap<>();
                        issue.put("username", checkCid);
                        issue.put("display_name", "Contest: " + checkCid);
                        issue.put("issue", checkType + " 比赛的分组未创建（期望 " + expectedGroups.size() + " 个）");
                        issue.put("detail", "missing_team_categories");
                        issues.add(issue);
                    }
                    continue;
                }

                // 获取比赛的内部数字 cid
                Object contestNumericCid;
                try {
                    HttpResponse<String> resp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/contests/" + checkCid, 10);
                    if (resp.statusCode() != 200) {
                        continue;
                    }
                    contestNumericCid = parseMap(resp.body()).get("cid");
                    if (contestNumericCid == null) {
                        continue;
                    }
                } catch (Exception e) {
                    continue;
                }

                // 切换到目标 contest 并获取编辑页面
                wc.getPage(baseUrl + "/jury/change-contest/" + contestNumericCid);
                HttpResponse<String> page = wc.getPage(baseUrl + "/jury/contests/" + contestNumericCid + "/edit");
                if (page.statusCode() != 200) {
                    continue;
                }

                // 从 teamCategories select 中提取 selected 的 option value
                Matcher selMatch = Pattern.compile(
                        "<select[^>]*name=\"contest\\[teamCategories\\]\\[\\]\"[^>]*>(.*?)</select>",
                        Pattern.DOTALL).matcher(page.body());
                if (!selMatch.find()) {
                    continue;
                }

                Set<String> selectedValues = new HashSet<>();
                Matcher opt = Pattern.compile("<option value=\"(\\d+)\" selected=\"selected\">")
                        .matcher(selMatch.group(1));
                while (opt.find()) {
                    selectedValues.add(opt.group(1));
                }

                // 检查：期望的 categoryid 是否都在 selected 中
                Set<String> missingIds = new HashSet<>(expectedCatIds);
                missingIds.removeAll(selectedValues);
                if (!missingIds.isEmpty()) {
                    Map<String, Object> issue = new LinkedHashMap<>();
                    issue.put("username", checkCid);
                    issue.put("display_name", "Contest: " + checkCid);
                    issue.put("issue", checkType + " 比赛的 team categories 未包含所有期望分组（缺少 "
                            + missingIds.size() + " 个）");
                    issue.put("detail", "missing_team_categories");
                    issues.add(issue);
                }

                // 检查：是否选中了另一个 type 的 group
                String otherType = "warmup".equals(checkType) ? "contest" : "warmup";
                String otherExtPrefix = contest.getPrefix() + "-" + otherType + "-";
                Set<String> otherCatIds = new HashSet<>();
                try {
                    HttpResponse<String> gresp = domjudgeClient.getRaw(baseUrl, username, password,
                            "/api/v4/contests/" + checkCid + "/groups", 10);
                    if (gresp.statusCode() == 200) {
                        for (Map<String, Object> g : parseList(gresp.body())) {
                            if (String.valueOf(g.getOrDefault("id", "")).startsWith(otherExtPrefix)) {
                                Object catId = g.get("categoryid");
                                if (catId != null) {
                                    otherCatIds.add(String.valueOf(catId));
                                }
                            }
                        }
                    }
                } catch (Exception e) {
                    // pass
                }

                Set<String> wrongIds = new HashSet<>(selectedValues);
                wrongIds.retainAll(otherCatIds);
                if (!wrongIds.isEmpty()) {
                    Map<String, Object> issue = new LinkedHashMap<>();
                    issue.put("username", checkCid);
                    issue.put("display_name", "Contest: " + checkCid);
                    issue.put("issue", checkType + " 比赛的 team categories 包含了 "
                            + otherType + " 的分组（" + wrongIds.size() + " 个）");
                    issue.put("detail", "wrong_team_categories");
                    issues.add(issue);
                }
            }
        } catch (Exception e) {
            // pass
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total_checked", pushedAccounts.size());
        result.put("consistent", consistent);
        result.put("issues", issues);
        result.put("orphans", orphans);
        return result;
    }

    // ==================== 工具 ====================

    /** 早期错误返回（{"total_checked": 0, "consistent": 0, "issues": [{username, display_name, issue, detail}]}） */
    private Map<String, Object> errorResult(String detail) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total_checked", 0);
        m.put("consistent", 0);
        Map<String, Object> issue = new LinkedHashMap<>();
        issue.put("username", "");
        issue.put("display_name", "");
        issue.put("issue", "error");
        issue.put("detail", detail);
        m.put("issues", List.of(issue));
        return m;
    }

    private Map<String, Object> groupOrphan(String username, String displayName, String issue, String detail) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("username", username);
        o.put("display_name", displayName);
        o.put("issue", issue);
        o.put("detail", detail);
        return o;
    }

    /** 将 JSON 数组字段（如 group_ids）转为字符串列表 */
    private List<String> stringList(Object o) {
        List<String> result = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object item : l) {
                result.add(String.valueOf(item));
            }
        }
        return result;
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
}
