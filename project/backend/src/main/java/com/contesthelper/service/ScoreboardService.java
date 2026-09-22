package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.GroupRoomMapping;
import com.contesthelper.model.OjConfig;
import com.contesthelper.model.Registration;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.model.Seat;
import com.contesthelper.model.SeatAssignment;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.DefaultIndexedColorMap;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 比赛榜单服务 — 通过 OJ 适配器拉取 scoreboard，奖牌计算，Excel 导出。
 *
 * OJ 无关的业务逻辑在本类中实现，OJ 特定的 API 调用委托给适配器。
 * 添加新 OJ 支持时无需修改本类。
 * 对应 Python services/contest_scoreboard.py。
 */
@Service
public class ScoreboardService {

    private final ContestRepository contests;
    private final OjConfigRepository ojConfigs;
    private final ContestAccountRepository contestAccounts;
    private final RegistrationRepository registrations;
    private final RegistrationFormRepository registrationForms;
    private final GroupRoomMappingRepository groupRoomMappings;
    private final SeatAssignmentRepository seatAssignments;
    private final SeatRepository seats;
    private final OjScoreboardFactory adapterFactory;

    public ScoreboardService(ContestRepository contests, OjConfigRepository ojConfigs,
                             ContestAccountRepository contestAccounts, RegistrationRepository registrations,
                             RegistrationFormRepository registrationForms, GroupRoomMappingRepository groupRoomMappings,
                             SeatAssignmentRepository seatAssignments, SeatRepository seats,
                             OjScoreboardFactory adapterFactory) {
        this.contests = contests;
        this.ojConfigs = ojConfigs;
        this.contestAccounts = contestAccounts;
        this.registrations = registrations;
        this.registrationForms = registrationForms;
        this.groupRoomMappings = groupRoomMappings;
        this.seatAssignments = seatAssignments;
        this.seats = seats;
        this.adapterFactory = adapterFactory;
    }

    // ==================== OJ 数据拉取（适配器分发） ====================

    /** 获取 OJ 配置 — 对应 _get_oj_config */
    public OjConfig getOjConfig(Contest contest) {
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 配置");
        }
        return ojConfigs.findById(contest.getOjConfigId())
                .orElseThrow(() -> ApiException.badRequest("OJ 配置不存在"));
    }

    /**
     * 通过适配器从 OJ 拉取 scoreboard 数据（OJ 无关）— 对应 fetch_scoreboard_from_oj。
     *
     * 根据 oj_config.oj_type 自动选择对应适配器。
     */
    public OjScoreboardBase.RawScoreboardData fetchScoreboardFromOj(Long contestId) {
        return fetchScoreboardFromOj(contestId, false);
    }

    /** 通过适配器从 OJ 拉取 scoreboard 数据（public 参数控制是否调用 public 接口） */
    public OjScoreboardBase.RawScoreboardData fetchScoreboardFromOj(Long contestId, boolean publicBoard) {
        Contest contest = contests.findById(contestId)
                .orElseThrow(() -> ApiException.badRequest("比赛不存在"));
        if (contest.getOjContestId() == null || contest.getOjContestId().isBlank()) {
            throw ApiException.badRequest("比赛未关联 OJ 比赛 ID");
        }

        OjConfig ojConfig = getOjConfig(contest);
        OjScoreboardBase.OjScoreboardAdapter adapter = adapterFactory.getScoreboardAdapter(ojConfig.getOjType());

        return adapter.fetchScoreboard(
                ojConfig.getBaseUrl(),
                ojConfig.getUsername(),
                ojConfig.getPassword(),
                contest.getOjContestId(),
                publicBoard);
    }

    /** 通过适配器从 OJ 拉取提交记录（resolver 需要）— 对应 fetch_submissions_from_oj */
    public List<OjScoreboardBase.SubmissionRun> fetchSubmissionsFromOj(Long contestId) {
        Contest contest = contests.findById(contestId)
                .orElseThrow(() -> ApiException.badRequest("比赛不存在"));
        if (contest.getOjContestId() == null || contest.getOjContestId().isBlank()) {
            throw ApiException.badRequest("比赛未关联 OJ 比赛 ID");
        }

        OjConfig ojConfig = getOjConfig(contest);
        OjScoreboardBase.OjScoreboardAdapter adapter = adapterFactory.getScoreboardAdapter(ojConfig.getOjType());

        return adapter.fetchSubmissions(
                ojConfig.getBaseUrl(),
                ojConfig.getUsername(),
                ojConfig.getPassword(),
                contest.getOjContestId());
    }

    // ==================== 数据组装 ====================

    /** 组装完整榜单数据（默认非 public）— 对应 build_scoreboard_data */
    public Map<String, Object> buildScoreboardData(Long contestId) {
        return buildScoreboardData(contestId, false, null);
    }

    /**
     * 组装完整榜单数据：OJ 排名 + 关联本地报名信息 — 对应 build_scoreboard_data。
     *
     * @param contestId   比赛 ID
     * @param publicBoard 是否调用 public scoreboard 接口
     * @param raw         可选外部传入的 raw scoreboard 数据；传入时跳过对 fetchScoreboardFromOj 的调用，
     *                    用于在 scoreboard + event feed 共用同一份 raw 时避免双拉 OJ。
     * @return {"rows": [...], "problems": [...], "contest_time": "...", "state": {...}}
     */
    public Map<String, Object> buildScoreboardData(Long contestId, boolean publicBoard,
                                                   OjScoreboardBase.RawScoreboardData raw) {
        if (raw == null) {
            raw = fetchScoreboardFromOj(contestId, publicBoard);
        }
        Contest contest = contests.findById(contestId).orElse(null);

        // 建立 username → registration_data 映射
        Map<String, Map<String, Object>> regMap = new LinkedHashMap<>();
        if (contest != null) {
            List<ContestAccount> accounts = contestAccounts.findByContestId(contestId);
            RegistrationForm form = contest.getFormId() != null
                    ? registrationForms.findById(contest.getFormId()).orElse(null)
                    : null;
            for (ContestAccount acc : accounts) {
                if (acc.getRegistrationId() != null) {
                    Registration reg = registrations.findById(acc.getRegistrationId()).orElse(null);
                    if (reg != null) {
                        Map<String, Object> labeledData = new LinkedHashMap<>();
                        if (form != null && form.getFields() != null && !form.getFields().isEmpty()) {
                            for (Object fieldObj : form.getFields()) {
                                if (!(fieldObj instanceof Map<?, ?> fieldDef)) {
                                    continue;
                                }
                                String fk = strOrEmpty(fieldDef.get("key"));
                                String fl = fieldDef.get("label") != null ? String.valueOf(fieldDef.get("label")) : fk;
                                Map<String, Object> regData = reg.getData() == null ? Map.of() : reg.getData();
                                labeledData.put(fl, regData.getOrDefault(fk, ""));
                            }
                        } else {
                            if (reg.getData() != null) {
                                labeledData.putAll(reg.getData());
                            }
                        }
                        regMap.put(acc.getUsername(), labeledData);
                    }
                }
            }
        }

        // 问题列表
        List<Map<String, Object>> problemList = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardProblem p : raw.problems()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", p.id());
            pm.put("label", p.label());
            pm.put("name", p.name());
            problemList.add(pm);
        }

        // 组装行数据
        List<Map<String, Object>> rows = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardRow row : raw.rows()) {
            String teamId = row.teamId();
            OjScoreboardBase.ScoreboardTeam teamInfo = raw.teams().get(teamId);
            String teamName = teamInfo != null ? teamInfo.name() : "Team " + teamId;
            String orgName = teamInfo != null ? teamInfo.organization() : "";

            // 尝试通过 username 关联报名数据
            // 适配器返回的 team display_name 可能就是 username
            String username = teamInfo != null ? teamInfo.displayName() : "";
            Map<String, Object> regData = regMap.getOrDefault(username, Map.of());
            if (regData.isEmpty() && teamInfo != null) {
                regData = regMap.getOrDefault(teamInfo.name(), Map.of());
            }

            Map<String, Object> rowMap = new LinkedHashMap<>();
            rowMap.put("rank", row.rank());
            rowMap.put("team_id", teamId);
            rowMap.put("team_name", teamName);
            rowMap.put("organization", orgName);
            rowMap.put("num_solved", row.numSolved());
            rowMap.put("total_time", row.totalTime());
            rowMap.put("problems", problemResultList(row.problems()));
            rowMap.put("registration_data", regData);
            rows.add(rowMap);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("problems", problemList);
        result.put("contest_time", raw.contestTime());
        result.put("state", stateToMap(raw.state()));
        return result;
    }

    // ==================== 奖牌计算 ====================

    /** 根据奖牌配置计算每行的奖项（默认配置）— 对应 calculate_medals */
    public List<Map<String, Object>> calculateMedals(List<Map<String, Object>> rows) {
        return calculateMedals(rows, null);
    }

    /**
     * 根据奖牌配置计算每行的奖项 — 对应 calculate_medals。
     *
     * medal_config:
     *   mode: "percent" | "count"
     *   gold: 10 (前10%或前10人)
     *   silver: 20 (前20%或前20人，累计)
     *   bronze: 30 (前30%或前30人，累计)
     *   groups: (可选) 分组配置，各组独立计算奖牌
     *       {"组名": {"gold": %, "gold_max": N, "silver": %, "silver_max": N, "bronze": %, "bronze_max": N}}
     *
     * @return rows 的副本，每行增加 "medal" 字段 ("gold"/"silver"/"bronze"/null)
     */
    public List<Map<String, Object>> calculateMedals(List<Map<String, Object>> rows,
                                                     Map<String, Object> medalConfig) {
        if (medalConfig == null || medalConfig.isEmpty()) {
            medalConfig = defaultMedalConfig();
        }

        // 如果有 groups 配置，使用分组颁奖逻辑
        Object groups = medalConfig.get("groups");
        if (groups instanceof Map<?, ?> gm && !gm.isEmpty()) {
            return calculateGroupMedals(rows, medalConfig);
        }

        String mode = String.valueOf(medalConfig.getOrDefault("mode", "percent"));
        int goldVal = toInt(medalConfig.get("gold"), 10);
        int silverVal = toInt(medalConfig.get("silver"), 20);
        int bronzeVal = toInt(medalConfig.get("bronze"), 30);

        // 只计算有解题的队伍
        int total = 0;
        for (Map<String, Object> r : rows) {
            if (toInt(r.get("num_solved"), 0) > 0) {
                total++;
            }
        }

        int goldCount;
        int silverCount;
        int bronzeCount;
        if ("percent".equals(mode)) {
            goldCount = Math.max(1, (int) Math.ceil(total * goldVal / 100.0));
            silverCount = Math.max(goldCount, (int) Math.ceil(total * silverVal / 100.0));
            bronzeCount = Math.max(silverCount, (int) Math.ceil(total * bronzeVal / 100.0));
        } else {
            goldCount = Math.min(goldVal, total);
            silverCount = Math.min(silverVal, total);
            bronzeCount = Math.min(bronzeVal, total);
        }

        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> rowCopy = new LinkedHashMap<>(r);
            int rank = toInt(r.get("rank"), 0);
            if (rank <= 0 || toInt(r.get("num_solved"), 0) == 0) {
                rowCopy.put("medal", null);
            } else if (rank <= goldCount) {
                rowCopy.put("medal", "gold");
            } else if (rank <= silverCount) {
                rowCopy.put("medal", "silver");
            } else if (rank <= bronzeCount) {
                rowCopy.put("medal", "bronze");
            } else {
                rowCopy.put("medal", null);
            }
            result.add(rowCopy);
        }
        return result;
    }

    /**
     * 分组颁奖计算。各组独立计算金银铜 — 对应 calculate_group_medals。
     *
     * 每行需要有 group 字段标识组别。没有 group 的行不参与分组颁奖（medal=null）。
     * 组内按 rank 排序后独立分配奖牌。
     *
     * @param rows        榜单行数据，每行应有 group, rank, num_solved 等字段
     * @param medalConfig 包含 groups 字段的奖牌配置
     * @return rows 的副本，每行增加 "medal" 字段
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> calculateGroupMedals(List<Map<String, Object>> rows,
                                                          Map<String, Object> medalConfig) {
        Map<String, Object> groupsConfig = medalConfig.get("groups") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : Map.of();
        String mode = String.valueOf(medalConfig.getOrDefault("mode", "percent"));

        // 按组别分桶（记录行索引，避免 dict 等值匹配歧义）
        Map<String, List<Integer>> groupBuckets = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            Object groupName = rows.get(i).get("group");
            if (groupName != null && !String.valueOf(groupName).isEmpty()
                    && groupsConfig.containsKey(String.valueOf(groupName))) {
                groupBuckets.computeIfAbsent(String.valueOf(groupName), k -> new ArrayList<>()).add(i);
            }
        }

        // 记录每行的奖牌结果（行索引 -> medal）
        Map<Integer, String> medalMap = new HashMap<>();

        for (Map.Entry<String, List<Integer>> entry : groupBuckets.entrySet()) {
            String groupName = entry.getKey();
            List<Integer> groupRows = entry.getValue();
            Map<String, Object> gc = groupsConfig.get(groupName) instanceof Map<?, ?> m
                    ? (Map<String, Object>) m : Map.of();

            // 组内有解题的队伍
            int total = 0;
            for (int idx : groupRows) {
                if (toInt(rows.get(idx).get("num_solved"), 0) > 0) {
                    total++;
                }
            }

            if (total == 0) {
                // 该组无人解题，全部无奖牌
                for (int idx : groupRows) {
                    medalMap.put(idx, null);
                }
                continue;
            }

            // 计算各奖牌人数
            int goldPct = toInt(gc.get("gold"), toInt(medalConfig.get("gold"), 10));
            int silverPct = toInt(gc.get("silver"), toInt(medalConfig.get("silver"), 20));
            int bronzePct = toInt(gc.get("bronze"), toInt(medalConfig.get("bronze"), 30));
            int goldMax = toInt(gc.get("gold_max"), 0);
            int silverMax = toInt(gc.get("silver_max"), 0);
            int bronzeMax = toInt(gc.get("bronze_max"), 0);

            int goldCount;
            int silverCount;
            int bronzeCount;
            if ("percent".equals(mode)) {
                goldCount = Math.max(1, (int) Math.ceil(total * goldPct / 100.0));
                silverCount = Math.max(1, (int) Math.ceil(total * silverPct / 100.0));
                bronzeCount = Math.max(1, (int) Math.ceil(total * bronzePct / 100.0));
            } else {
                goldCount = Math.min(goldPct, total);
                silverCount = Math.min(silverPct, total);
                bronzeCount = Math.min(bronzePct, total);
            }

            // 应用上限
            if (goldMax > 0) {
                goldCount = Math.min(goldCount, goldMax);
            }
            if (silverMax > 0) {
                silverCount = Math.min(silverCount, silverMax);
            }
            if (bronzeMax > 0) {
                bronzeCount = Math.min(bronzeCount, bronzeMax);
            }

            // 确保至少 1 人（基数 > 0 时）
            goldCount = Math.max(1, goldCount);
            silverCount = Math.max(1, silverCount);
            bronzeCount = Math.max(1, bronzeCount);

            // 累计阈值：银牌截止 = 金牌数 + 银牌数，铜牌截止 = 金 + 银 + 铜
            int silverThreshold = goldCount + silverCount;
            int bronzeThreshold = silverThreshold + bronzeCount;

            // 组内按 rank 排序分配
            List<Integer> sortedGroup = new ArrayList<>(groupRows);
            sortedGroup.sort(Comparator.comparingInt(a -> toInt(rows.get(a).get("rank"), 0)));

            int rankInGroup = 0;
            for (int idx : sortedGroup) {
                if (toInt(rows.get(idx).get("num_solved"), 0) == 0) {
                    medalMap.put(idx, null);
                    continue;
                }
                rankInGroup++;
                if (rankInGroup <= goldCount) {
                    medalMap.put(idx, "gold");
                } else if (rankInGroup <= silverThreshold) {
                    medalMap.put(idx, "silver");
                } else if (rankInGroup <= bronzeThreshold) {
                    medalMap.put(idx, "bronze");
                } else {
                    medalMap.put(idx, null);
                }
            }
        }

        // 构建结果
        List<Map<String, Object>> result = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> rowCopy = new LinkedHashMap<>(rows.get(i));
            if (medalMap.containsKey(i)) {
                rowCopy.put("medal", medalMap.get(i));
            } else {
                // 没有 group 或 group 不在配置中的行，不参与分组颁奖
                rowCopy.put("medal", null);
            }
            result.add(rowCopy);
        }
        return result;
    }

    // ==================== 分组映射与 Awards 构建 ====================

    /** build_team_group_mapping 的返回结构 — 对应 Python 元组 (group_names, team_group_map) */
    public record TeamGroupMapping(List<String> groupNames, Map<String, String> teamGroupMap) {
    }

    /**
     * 构建 team_id → group_name 映射 — 对应 build_team_group_mapping。
     *
     * 映射路径（优先级从高到低）：
     * 1. source_groups：team_id → ContestAccount.username → Registration.source → source_groups → group_name
     * 2. 座位分配：team_id → ContestAccount → SeatAssignment → Seat.room_id → GroupRoomMapping → group_name
     *
     * @param contest Contest 对象（需要 group_mappings、form_id）
     * @param teamIds 队伍 ID 列表（通常对应 ContestAccount.username）
     * @return (group_names, {team_id: group_name | null})
     */
    @SuppressWarnings("unchecked")
    public TeamGroupMapping buildTeamGroupMapping(Contest contest, List<String> teamIds) {
        List<GroupRoomMapping> mappings = groupRoomMappings.findByContestId(contest.getId());
        LinkedHashSet<String> groupNameSet = new LinkedHashSet<>();
        for (GroupRoomMapping gm : mappings) {
            groupNameSet.add(gm.getGroupName());
        }
        List<String> groupNames = new ArrayList<>(groupNameSet);
        Map<String, String> teamGroupMap = new LinkedHashMap<>();

        if (groupNames.isEmpty()) {
            // 无分组配置，所有队伍映射为 None
            for (String tid : teamIds) {
                teamGroupMap.put(tid, null);
            }
            return new TeamGroupMapping(groupNames, teamGroupMap);
        }

        // 获取报名表的 source_groups 配置
        RegistrationForm form = contest.getFormId() != null
                ? registrationForms.findById(contest.getFormId()).orElse(null)
                : null;
        Map<String, Object> sourceGroups = form != null && form.getSourceGroups() != null
                ? form.getSourceGroups() : Map.of();

        // 查询比赛账号（仅 account_type == "contest"）
        List<ContestAccount> accounts = contestAccounts.findByContestId(contest.getId()).stream()
                .filter(a -> "contest".equals(a.getAccountType()))
                .toList();

        // 路径 1: source_groups 映射
        if (!sourceGroups.isEmpty()) {
            Map<String, Long> usernameToRegId = new HashMap<>();
            for (ContestAccount acc : accounts) {
                if (acc.getRegistrationId() != null) {
                    usernameToRegId.put(acc.getUsername(), acc.getRegistrationId());
                }
            }

            Map<Long, String> regIdToSource = new HashMap<>();
            if (!usernameToRegId.isEmpty()) {
                List<Registration> regs = registrations.findAllById(usernameToRegId.values());
                for (Registration r : regs) {
                    regIdToSource.put(r.getId(), r.getSource());
                }
            }

            for (String tid : teamIds) {
                Long regId = usernameToRegId.get(tid);
                if (regId != null) {
                    String source = regIdToSource.getOrDefault(regId, "");
                    Object group = sourceGroups.get(source);
                    teamGroupMap.put(tid, group != null ? String.valueOf(group) : null);
                } else {
                    teamGroupMap.put(tid, null);
                }
            }
        }

        // 路径 2: 如果 source_groups 没有产生有效映射，尝试座位分配
        boolean hasValidGroup = false;
        for (String v : teamGroupMap.values()) {
            if (v != null && !v.isEmpty()) {
                hasValidGroup = true;
                break;
            }
        }
        if (!hasValidGroup && !groupNames.isEmpty()) {
            Map<Long, String> roomToGroup = new HashMap<>();
            for (GroupRoomMapping gm : mappings) {
                roomToGroup.put(gm.getRoomId(), gm.getGroupName());
            }

            Map<String, String> usernameToGroup = new HashMap<>();
            for (ContestAccount acc : accounts) {
                if (acc.getSeatAssignmentId() != null) {
                    SeatAssignment seatAssignment = seatAssignments.findById(acc.getSeatAssignmentId()).orElse(null);
                    if (seatAssignment != null && seatAssignment.getSeatId() != null) {
                        Seat seat = seats.findById(seatAssignment.getSeatId()).orElse(null);
                        if (seat != null && roomToGroup.containsKey(seat.getRoomId())) {
                            usernameToGroup.put(acc.getUsername(), roomToGroup.get(seat.getRoomId()));
                        }
                    }
                }
            }

            for (String tid : teamIds) {
                teamGroupMap.put(tid, usernameToGroup.get(tid));
            }
        }

        // 填充未映射的队伍
        for (String tid : teamIds) {
            if (!teamGroupMap.containsKey(tid)) {
                teamGroupMap.put(tid, null);
            }
        }

        return new TeamGroupMapping(groupNames, teamGroupMap);
    }

    /** 从带 medal+group 字段的 rows 构建 awards 列表（无分组）— 对应 build_grouped_awards */
    public List<Map<String, Object>> buildGroupedAwards(List<Map<String, Object>> rows) {
        return buildGroupedAwards(rows, null);
    }

    /**
     * 从带 medal+group 字段的 rows 构建 awards 列表 — 对应 build_grouped_awards。
     *
     * 无分组时（group_names 为空）：
     *   [{"id": "gold-medal", "citation": "Gold Medal", "team_ids": [...]}]
     *
     * 有分组时：
     *   [{"id": "gold-medal-g1", "citation": "Gold Medal - 大学组", "team_ids": [...]}]
     *
     * Award ID 使用 ASCII-safe 格式，中文组名放 citation。
     *
     * @param rows       带 medal 字段（和可选 group 字段）的 scoreboard rows
     * @param groupNames 组名列表，顺序决定 g1/g2/... 编号
     * @return awards 列表，每个 award 包含 id, citation, team_ids
     */
    public List<Map<String, Object>> buildGroupedAwards(List<Map<String, Object>> rows,
                                                        List<String> groupNames) {
        Map<String, String> citations = Map.of(
                "gold", "Gold Medal",
                "silver", "Silver Medal",
                "bronze", "Bronze Medal");
        List<String> medalTypes = List.of("gold", "silver", "bronze");

        if (groupNames == null || groupNames.isEmpty()) {
            // 无分组：扁平模式
            List<Map<String, Object>> awards = new ArrayList<>();
            Map<String, List<String>> medalTeams = new LinkedHashMap<>();
            for (String m : medalTypes) {
                medalTeams.put(m, new ArrayList<>());
            }

            for (Map<String, Object> row : rows) {
                Object medal = row.get("medal");
                if (medal != null && medalTeams.containsKey(String.valueOf(medal))) {
                    medalTeams.get(String.valueOf(medal)).add(String.valueOf(row.get("team_id")));
                }
            }

            for (String medalType : medalTypes) {
                List<String> teamIds = medalTeams.get(medalType);
                if (!teamIds.isEmpty()) {
                    Map<String, Object> award = new LinkedHashMap<>();
                    award.put("id", medalType + "-medal");
                    award.put("citation", citations.get(medalType));
                    award.put("team_ids", teamIds);
                    awards.add(award);
                }
            }
            return awards;
        }

        // 有分组：按组生成独立 award 条目
        List<Map<String, Object>> awards = new ArrayList<>();
        Map<String, Integer> nameToIdx = new LinkedHashMap<>();
        for (int i = 0; i < groupNames.size(); i++) {
            nameToIdx.put(groupNames.get(i), i + 1);
        }

        for (String medalType : medalTypes) {
            for (String groupName : groupNames) {
                int gIdx = nameToIdx.get(groupName);
                List<String> teamIds = new ArrayList<>();
                for (Map<String, Object> row : rows) {
                    Object medal = row.get("medal");
                    Object group = row.get("group");
                    if (medal != null && String.valueOf(medal).equals(medalType)
                            && group != null && String.valueOf(group).equals(groupName)) {
                        teamIds.add(String.valueOf(row.get("team_id")));
                    }
                }
                if (!teamIds.isEmpty()) {
                    Map<String, Object> award = new LinkedHashMap<>();
                    award.put("id", medalType + "-medal-g" + gIdx);
                    award.put("citation", citations.get(medalType) + " - " + groupName);
                    award.put("team_ids", teamIds);
                    awards.add(award);
                }
            }
        }
        return awards;
    }

    // ==================== Excel 导出 ====================

    /** 导出榜单为 Excel（默认比赛名）— 对应 export_scoreboard_excel */
    public byte[] exportScoreboardExcel(List<Map<String, Object>> rows, List<Map<String, Object>> problems) {
        return exportScoreboardExcel(rows, problems, "比赛");
    }

    /**
     * 导出榜单为 Excel — 对应 export_scoreboard_excel。
     *
     * 列：排名 | 队伍名 | 学校 | 解题数 | 总罚时 | 奖项 | 各题状态 | 报名信息字段
     *
     * @param contestName 比赛名（与 Python 签名一致，当前未用于表格内容）
     */
    public byte[] exportScoreboardExcel(List<Map<String, Object>> rows, List<Map<String, Object>> problems,
                                        String contestName) {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            XSSFSheet sheet = wb.createSheet("榜单");

            // 边框样式（对应 openpyxl thin_border）
            CellStyle thinBorder = wb.createCellStyle();
            thinBorder.setBorderTop(BorderStyle.THIN);
            thinBorder.setBorderBottom(BorderStyle.THIN);
            thinBorder.setBorderLeft(BorderStyle.THIN);
            thinBorder.setBorderRight(BorderStyle.THIN);

            // 表头样式：加粗 + 居中 + 边框
            CellStyle headerStyle = wb.createCellStyle();
            headerStyle.cloneStyleFrom(thinBorder);
            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerStyle.setFont(headerFont);
            headerStyle.setAlignment(HorizontalAlignment.CENTER);

            // 奖牌填充色（对应 medal_fills）
            Map<String, CellStyle> medalFills = new HashMap<>();
            medalFills.put("gold", medalFillStyle(wb, thinBorder, 0xFF, 0xD7, 0x00));
            medalFills.put("silver", medalFillStyle(wb, thinBorder, 0xC0, 0xC0, 0xC0));
            medalFills.put("bronze", medalFillStyle(wb, thinBorder, 0xCD, 0x7F, 0x32));

            Map<String, String> medalLabels = Map.of("gold", "金奖", "silver", "银奖", "bronze", "铜奖");

            // 收集报名信息字段
            List<String> regFields = new ArrayList<>();
            for (Map<String, Object> r : rows) {
                Object regDataObj = r.get("registration_data");
                if (regDataObj instanceof Map<?, ?> rm) {
                    for (Object key : rm.keySet()) {
                        String k = String.valueOf(key);
                        if (!regFields.contains(k)) {
                            regFields.add(k);
                        }
                    }
                }
            }

            // 表头
            List<String> headers = new ArrayList<>(List.of("排名", "队伍名", "学校", "解题数", "总罚时", "奖项"));
            for (Map<String, Object> p : problems) {
                headers.add(String.valueOf(p.get("label")));
            }
            headers.addAll(regFields);

            int[] colMaxLen = new int[headers.size()];
            Row headerRow = sheet.createRow(0);
            for (int col = 0; col < headers.size(); col++) {
                Cell cell = headerRow.createCell(col);
                cell.setCellValue(headers.get(col));
                cell.setCellStyle(headerStyle);
                colMaxLen[col] = Math.max(colMaxLen[col], headers.get(col).length());
            }

            // 数据行
            for (int rowIdx = 0; rowIdx < rows.size(); rowIdx++) {
                Map<String, Object> rowData = rows.get(rowIdx);
                Object medal = rowData.get("medal");

                List<Object> values = new ArrayList<>();
                values.add(rowData.get("rank"));
                values.add(rowData.get("team_name"));
                values.add(rowData.get("organization"));
                values.add(rowData.get("num_solved"));
                values.add(rowData.get("total_time"));
                String medalLabel = medal != null ? medalLabels.getOrDefault(String.valueOf(medal), "") : "";
                values.add(medalLabel);

                // 各题状态
                Map<String, Map<String, Object>> problemMap = new HashMap<>();
                Object problemsObj = rowData.get("problems");
                if (problemsObj instanceof List<?> pl) {
                    for (Object po : pl) {
                        if (po instanceof Map<?, ?> pm) {
                            problemMap.put(String.valueOf(pm.get("problem_id")), (Map<String, Object>) pm);
                        }
                    }
                }
                for (Map<String, Object> prob : problems) {
                    Map<String, Object> pData = problemMap.getOrDefault(String.valueOf(prob.get("id")), Map.of());
                    String cellVal;
                    if (boolVal(pData.get("solved"))) {
                        int timeVal = toInt(pData.get("time"), 0);
                        int attempts = toInt(pData.get("num_judged"), 1);
                        cellVal = String.valueOf(timeVal) + (attempts > 1 ? " (" + attempts + ")" : "");
                        if (boolVal(pData.get("first_to_solve"))) {
                            cellVal = "★" + cellVal;
                        }
                    } else if (toInt(pData.get("num_judged"), 0) > 0) {
                        cellVal = "-" + toInt(pData.get("num_judged"), 0);
                    } else {
                        cellVal = "";
                    }
                    values.add(cellVal);
                }

                // 报名信息
                Object regDataObj = rowData.get("registration_data");
                Map<String, Object> regData = regDataObj instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
                for (String field : regFields) {
                    Object v = regData.get(field);
                    values.add(v == null ? "" : String.valueOf(v));
                }

                Row row = sheet.createRow(rowIdx + 1);
                for (int colOffset = 0; colOffset < values.size(); colOffset++) {
                    Cell cell = row.createCell(colOffset);
                    Object value = values.get(colOffset);
                    if (value instanceof Number n) {
                        cell.setCellValue(n.doubleValue());
                    } else {
                        cell.setCellValue(value == null ? "" : String.valueOf(value));
                    }
                    cell.setCellStyle(thinBorder);
                    // 奖牌行前 6 列填充颜色（对应 Python: if medal and col_offset < 6）
                    if (medal != null && colOffset < 6) {
                        CellStyle fill = medalFills.get(String.valueOf(medal));
                        if (fill != null) {
                            cell.setCellStyle(fill);
                        }
                    }
                    int len = String.valueOf(value == null ? "" : value).length();
                    if (len > colMaxLen[colOffset]) {
                        colMaxLen[colOffset] = len;
                    }
                }
            }

            // 自动列宽（对应 Python 自动列宽逻辑）
            for (int c = 0; c < colMaxLen.length; c++) {
                int adjustedWidth = Math.min(colMaxLen[c] + 4, 30);
                sheet.setColumnWidth(c, adjustedWidth * 256);
            }

            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new RuntimeException("导出 Excel 失败: " + e.getMessage(), e);
        }
    }

    // ==================== Resolver 数据 ====================

    /**
     * 构建 resolver 所需的完整数据包 — 对应 build_resolver_data。
     *
     * @return {"config": {比赛配置}, "teams": {team_id: {name, organization, ...}},
     *          "runs": [{team_id, problem_id, contest_time, status}, ...],
     *          "problems": [...], "medal_config": {...}, "scoreboard": {完整排名}}
     */
    public Map<String, Object> buildResolverData(Long contestId) {
        Contest contest = contests.findById(contestId)
                .orElseThrow(() -> ApiException.badRequest("比赛不存在"));

        // 通过适配器拉取数据
        OjScoreboardBase.RawScoreboardData raw = fetchScoreboardFromOj(contestId, false);
        List<OjScoreboardBase.SubmissionRun> runs = fetchSubmissionsFromOj(contestId);

        Map<String, Object> teamsInfo = new LinkedHashMap<>();
        for (Map.Entry<String, OjScoreboardBase.ScoreboardTeam> e : raw.teams().entrySet()) {
            OjScoreboardBase.ScoreboardTeam t = e.getValue();
            Map<String, Object> tm = new LinkedHashMap<>();
            tm.put("name", t.name());
            tm.put("display_name", t.displayName());
            tm.put("organization", t.organization());
            teamsInfo.put(e.getKey(), tm);
        }

        List<Map<String, Object>> problemList = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardProblem p : raw.problems()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", p.id());
            pm.put("label", p.label());
            pm.put("name", p.name());
            problemList.add(pm);
        }

        // 将 runs 转为 dict 列表
        List<Map<String, Object>> runsDicts = new ArrayList<>();
        for (OjScoreboardBase.SubmissionRun r : runs) {
            runsDicts.add(submissionRunToMap(r));
        }

        // 将 scoreboard rows 转为 dict（前端需要原始 scoreboard 格式）
        List<Map<String, Object>> scoreboardRows = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardRow row : raw.rows()) {
            Map<String, Object> sm = new LinkedHashMap<>();
            sm.put("rank", row.rank());
            sm.put("team_id", row.teamId());
            Map<String, Object> score = new LinkedHashMap<>();
            score.put("num_solved", row.numSolved());
            score.put("total_time", row.totalTime());
            sm.put("score", score);
            sm.put("problems", problemResultList(row.problems()));
            scoreboardRows.add(sm);
        }

        Map<String, Object> config = new LinkedHashMap<>();
        config.put("contest_name", contest.getName());
        config.put("duration", contest.getDuration());
        config.put("freeze_duration", contest.getFreezeDuration());
        config.put("penalty_time", contest.getPenaltyTime());

        Map<String, Object> scoreboard = new LinkedHashMap<>();
        scoreboard.put("rows", scoreboardRows);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("config", config);
        result.put("teams", teamsInfo);
        result.put("runs", runsDicts);
        result.put("problems", problemList);
        result.put("medal_config", contest.getMedalConfig());
        result.put("scoreboard", scoreboard);
        return result;
    }

    // ==================== XCPCIO 格式转换 ====================

    /** 将 "H:MM:SS" 格式转为秒数 — 对应 _parse_duration_to_seconds */
    public static int parseDurationToSeconds(String duration) {
        if (duration == null || duration.isBlank()) {
            return 18000; // 默认 5 小时
        }
        String[] parts = duration.split(":");
        if (parts.length == 3) {
            return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60
                    + (int) Float.parseFloat(parts[2]);
        }
        if (parts.length == 2) {
            return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60;
        }
        return 18000;
    }

    /** 将 contest_time "H:MM:SS.xxx" 转为秒数 — 对应 _parse_contest_time_to_seconds */
    public static int parseContestTimeToSeconds(String ct) {
        if (ct == null || ct.isBlank()) {
            return 0;
        }
        String[] parts = ct.split(":");
        if (parts.length < 3) {
            return 0;
        }
        return Integer.parseInt(parts[0]) * 3600 + Integer.parseInt(parts[1]) * 60
                + (int) Float.parseFloat(parts[2]);
    }

    /**
     * 构建 XCPCIO Board 所需的数据格式 — 对应 build_xcpcio_data。
     *
     * XCPCIO 需要 3 个 JSON：
     * - config: 比赛配置
     * - teams: 队伍信息 {team_id: {name, organization, ...}}
     * - runs: 提交记录 [{team_id, problem_id, timestamp, status}]
     *
     * @return {"config": {...}, "teams": {...}, "runs": [...]}
     */
    public Map<String, Object> buildXcpcioData(Long contestId) {
        Contest contest = contests.findById(contestId)
                .orElseThrow(() -> ApiException.badRequest("比赛不存在"));

        OjScoreboardBase.RawScoreboardData raw = fetchScoreboardFromOj(contestId, false);
        List<OjScoreboardBase.SubmissionRun> runs = fetchSubmissionsFromOj(contestId);

        int durationSec = parseDurationToSeconds(contest.getDuration());
        int freezeSec = (contest.getFreezeDuration() != null && !contest.getFreezeDuration().isBlank())
                ? parseDurationToSeconds(contest.getFreezeDuration()) : 0;

        // XCPCIO config
        Map<String, Object> xcpcioConfig = new LinkedHashMap<>();
        xcpcioConfig.put("contest_name", contest.getName());
        xcpcioConfig.put("start_time", contest.getStartTime() == null ? "" : contest.getStartTime());
        xcpcioConfig.put("end_time", ""); // XCPCIO 通过 duration 计算
        xcpcioConfig.put("frozen_time", freezeSec);
        // XCPCIO 用秒
        xcpcioConfig.put("penalty", (contest.getPenaltyTime() == null ? 0 : contest.getPenaltyTime()) * 60);
        List<String> problemIds = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardProblem p : raw.problems()) {
            problemIds.add(p.label());
        }
        xcpcioConfig.put("problem_id", problemIds);
        xcpcioConfig.put("group", Map.of());
        Map<String, Object> statusTimeDisplay = new LinkedHashMap<>();
        statusTimeDisplay.put("correct", "min");
        statusTimeDisplay.put("incorrect", "min");
        xcpcioConfig.put("status_time_display", statusTimeDisplay);
        xcpcioConfig.put("medal", Map.of());

        // 奖牌配置转换
        if (contest.getMedalConfig() != null) {
            Map<String, Object> mc = contest.getMedalConfig();
            // XCPCIO 用 {"gold": N, "silver": N, "bronze": N} 表示人数
            // 如果是百分比模式，需要先计算实际人数
            int solvedCount = 0;
            for (OjScoreboardBase.ScoreboardRow row : raw.rows()) {
                if (row.numSolved() > 0) {
                    solvedCount++;
                }
            }
            Map<String, Object> medal = new LinkedHashMap<>();
            if ("percent".equals(String.valueOf(mc.get("mode")))) {
                medal.put("gold", Math.max(1, (int) Math.ceil(solvedCount * toInt(mc.get("gold"), 10) / 100.0)));
                medal.put("silver", Math.max(1, (int) Math.ceil(solvedCount * toInt(mc.get("silver"), 20) / 100.0)));
                medal.put("bronze", Math.max(1, (int) Math.ceil(solvedCount * toInt(mc.get("bronze"), 30) / 100.0)));
            } else {
                medal.put("gold", toInt(mc.get("gold"), 0));
                medal.put("silver", toInt(mc.get("silver"), 0));
                medal.put("bronze", toInt(mc.get("bronze"), 0));
            }
            xcpcioConfig.put("medal", medal);
        }

        // XCPCIO teams: {team_id: {name, organization, official, ...}}
        Map<String, Object> xcpcioTeams = new LinkedHashMap<>();
        for (Map.Entry<String, OjScoreboardBase.ScoreboardTeam> e : raw.teams().entrySet()) {
            OjScoreboardBase.ScoreboardTeam team = e.getValue();
            String name = (team.name() != null && !team.name().isBlank())
                    ? team.name()
                    : (team.displayName() != null && !team.displayName().isBlank() ? team.displayName() : e.getKey());
            Map<String, Object> tm = new LinkedHashMap<>();
            tm.put("name", name);
            tm.put("organization", team.organization());
            tm.put("official", 1);
            xcpcioTeams.put(e.getKey(), tm);
        }

        // XCPCIO runs: [{team_id, problem_id(index), timestamp(秒), status}]
        // problem_id 在 XCPCIO 中是题目的索引（0-based）
        Map<String, Integer> problemLabelToIdx = new HashMap<>();
        Map<String, Integer> problemIdToIdx = new HashMap<>();
        for (int i = 0; i < raw.problems().size(); i++) {
            problemLabelToIdx.put(raw.problems().get(i).label(), i);
            // 也建立 id -> idx 映射（DOMjudge 返回的是 problem id 而非 label）
            problemIdToIdx.put(raw.problems().get(i).id(), i);
        }

        List<Map<String, Object>> xcpcioRuns = new ArrayList<>();
        for (OjScoreboardBase.SubmissionRun run : runs) {
            // 尝试用 problem_id 映射到索引
            Integer pidIdx = problemIdToIdx.get(run.problemId());
            if (pidIdx == null) {
                pidIdx = problemLabelToIdx.getOrDefault(run.problemId(), 0);
            }

            int timestamp = parseContestTimeToSeconds(run.contestTime());

            Map<String, Object> rm = new LinkedHashMap<>();
            rm.put("team_id", run.teamId());
            rm.put("problem_id", pidIdx);
            rm.put("timestamp", timestamp);
            rm.put("status", run.status());
            xcpcioRuns.add(rm);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("config", xcpcioConfig);
        result.put("teams", xcpcioTeams);
        result.put("runs", xcpcioRuns);
        return result;
    }

    // ==================== 私有辅助 ====================

    /** 默认奖牌配置 — 对应 calculate_medals 中 medal_config 为空时的默认值 */
    private static Map<String, Object> defaultMedalConfig() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", "percent");
        m.put("gold", 10);
        m.put("silver", 20);
        m.put("bronze", 30);
        return m;
    }

    /** asdict(ProblemResult) — key 与 Python dataclass 完全一致 */
    private static List<Map<String, Object>> problemResultList(List<OjScoreboardBase.ProblemResult> problems) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (OjScoreboardBase.ProblemResult p : problems) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("problem_id", p.problemId());
            m.put("num_judged", p.numJudged());
            m.put("num_pending", p.numPending());
            m.put("solved", p.solved());
            m.put("time", p.time());
            m.put("first_to_solve", p.firstToSolve());
            out.add(m);
        }
        return out;
    }

    /** asdict(ScoreboardState) — 缺失字段为 null（Python asdict 保留 None） */
    private static Map<String, Object> stateToMap(OjScoreboardBase.ScoreboardState s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("started", s == null ? null : s.started());
        m.put("frozen", s == null ? null : s.frozen());
        m.put("ended", s == null ? null : s.ended());
        m.put("thawed", s == null ? null : s.thawed());
        m.put("finalized", s == null ? null : s.finalized());
        return m;
    }

    /** asdict(SubmissionRun) — key 与 Python dataclass 完全一致 */
    private static Map<String, Object> submissionRunToMap(OjScoreboardBase.SubmissionRun r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("team_id", r.teamId());
        m.put("problem_id", r.problemId());
        m.put("contest_time", r.contestTime());
        m.put("status", r.status());
        m.put("submission_id", r.submissionId());
        m.put("judgement_type_id", r.judgementTypeId());
        m.put("judgement_id", r.judgementId());
        return m;
    }

    /** 带边框 + 实心填充色的单元格样式（对应 medal_fills） */
    private static CellStyle medalFillStyle(XSSFWorkbook wb, CellStyle base, int r, int g, int b) {
        CellStyle s = wb.createCellStyle();
        s.cloneStyleFrom(base);
        s.setFillForegroundColor(new XSSFColor(new Color(r, g, b), new DefaultIndexedColorMap()));
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        return s;
    }

    private static String strOrEmpty(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static int toInt(Object o, int def) {
        if (o == null) {
            return def;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static boolean boolVal(Object o) {
        if (o == null) {
            return false;
        }
        if (o instanceof Boolean b) {
            return b;
        }
        return "true".equalsIgnoreCase(String.valueOf(o));
    }
}
