package com.contesthelper.controller;

import com.contesthelper.dto.*;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.contesthelper.service.*;
import com.contesthelper.util.*;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 比赛管理路由 — 对应 routers/contests.py。
 */
@RestController
@RequestMapping("/api/contests")
public class ContestsController {

    private final ContestRepository contests;
    private final ContestRoomRepository contestRooms;
    private final GroupRoomMappingRepository groupMappings;
    private final SeatAssignmentRepository seatAssignments;
    private final ContestAccountRepository contestAccounts;
    private final ContestOjEntityRepository ojEntities;
    private final RegistrationRepository registrations;
    private final RegistrationFormRepository forms;
    private final RoomRepository rooms;
    private final SeatRepository seats;
    private final OjConfigRepository ojConfigs;

    private final SeatAssignmentService seatAssignmentService;
    private final ContestAccountService contestAccountService;
    private final ContestExportService contestExportService;
    private final ContestPushService contestPushService;
    private final PushTaskService pushTaskService;
    private final PushVerifyService pushVerifyService;
    private final ScoreboardService scoreboardService;
    private final ScoreboardCacheService scoreboardCacheService;
    private final EventFeedService eventFeedService;
    private final MockContestService mockContestService;
    private final ResolverService resolverService;
    private final DomjudgeContestService domjudgeContestService;
    private final DomjudgeWebClientFactory webClientFactory;
    private final DomjudgeClient domjudge;
    private final OjScoreboardFactory ojScoreboardFactory;

    public ContestsController(ContestRepository contests,
                              ContestRoomRepository contestRooms,
                              GroupRoomMappingRepository groupMappings,
                              SeatAssignmentRepository seatAssignments,
                              ContestAccountRepository contestAccounts,
                              ContestOjEntityRepository ojEntities,
                              RegistrationRepository registrations,
                              RegistrationFormRepository forms,
                              RoomRepository rooms,
                              SeatRepository seats,
                              OjConfigRepository ojConfigs,
                              SeatAssignmentService seatAssignmentService,
                              ContestAccountService contestAccountService,
                              ContestExportService contestExportService,
                              ContestPushService contestPushService,
                              PushTaskService pushTaskService,
                              PushVerifyService pushVerifyService,
                              ScoreboardService scoreboardService,
                              ScoreboardCacheService scoreboardCacheService,
                              EventFeedService eventFeedService,
                              MockContestService mockContestService,
                              ResolverService resolverService,
                              DomjudgeContestService domjudgeContestService,
                              DomjudgeWebClientFactory webClientFactory,
                              DomjudgeClient domjudge,
                              OjScoreboardFactory ojScoreboardFactory) {
        this.contests = contests;
        this.contestRooms = contestRooms;
        this.groupMappings = groupMappings;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
        this.ojEntities = ojEntities;
        this.registrations = registrations;
        this.forms = forms;
        this.rooms = rooms;
        this.seats = seats;
        this.ojConfigs = ojConfigs;
        this.seatAssignmentService = seatAssignmentService;
        this.contestAccountService = contestAccountService;
        this.contestExportService = contestExportService;
        this.contestPushService = contestPushService;
        this.pushTaskService = pushTaskService;
        this.pushVerifyService = pushVerifyService;
        this.scoreboardService = scoreboardService;
        this.scoreboardCacheService = scoreboardCacheService;
        this.eventFeedService = eventFeedService;
        this.mockContestService = mockContestService;
        this.resolverService = resolverService;
        this.domjudgeContestService = domjudgeContestService;
        this.webClientFactory = webClientFactory;
        this.domjudge = domjudge;
        this.ojScoreboardFactory = ojScoreboardFactory;
    }

    // Valid state transitions
    private static final Map<String, List<String>> VALID_TRANSITIONS = Map.of(
            "preparing", List.of("running"),
            "running", List.of("preparing", "finished"),
            "finished", List.of("running", "archived"),
            "archiving", List.of("finished"),
            "archived", List.of());

    private Contest requireContest(Long contestId) {
        return contests.findById(contestId)
                .orElseThrow(() -> ApiException.notFound("比赛不存在"));
    }

    // ==================== Helper ====================

    /** 构建完整比赛响应（含计算字段）— 对应 _build_contest_response */
    private Map<String, Object> buildContestResponse(Contest contest) {
        Map<String, Object> m = new LinkedHashMap<>();
        List<Long> roomIds = new ArrayList<>();
        Map<String, List<Long>> mappingsRaw = new LinkedHashMap<>();
        for (ContestRoom cr : contestRooms.findByContestId(contest.getId())) {
            roomIds.add(cr.getRoomId());
        }
        for (GroupRoomMapping gm : groupMappings.findByContestId(contest.getId())) {
            mappingsRaw.computeIfAbsent(gm.getGroupName(), k -> new ArrayList<>()).add(gm.getRoomId());
        }
        List<Map<String, Object>> groupMappingsOut = new ArrayList<>();
        for (Map.Entry<String, List<Long>> e : mappingsRaw.entrySet()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("group_name", e.getKey());
            g.put("room_ids", e.getValue());
            groupMappingsOut.add(g);
        }
        long registrationCount = registrations.countByFormId(contest.getFormId());
        long assignedCount = seatAssignments.findByContestId(contest.getId()).size();
        long accountCount = contestAccounts.findByContestId(contest.getId()).size();

        m.put("id", contest.getId());
        m.put("name", contest.getName());
        m.put("prefix", contest.getPrefix());
        m.put("status", contest.getStatus());
        m.put("form_id", contest.getFormId());
        m.put("oj_config_id", contest.getOjConfigId());
        m.put("oj_contest_id", contest.getOjContestId());
        m.put("oj_warmup_id", contest.getOjWarmupId());
        m.put("password_length", contest.getPasswordLength());
        m.put("start_time", contest.getStartTime());
        m.put("duration", contest.getDuration());
        m.put("freeze_duration", contest.getFreezeDuration());
        m.put("penalty_time", contest.getPenaltyTime());
        m.put("warmup_start_time", contest.getWarmupStartTime());
        m.put("warmup_duration", contest.getWarmupDuration());
        m.put("is_public", contest.getIsPublic());
        m.put("export_fields", contest.getExportFields() == null ? List.of() : contest.getExportFields());
        m.put("medal_config", contest.getMedalConfig());
        m.put("room_ids", roomIds);
        m.put("group_mappings", groupMappingsOut);
        m.put("registration_count", registrationCount);
        m.put("assigned_count", assignedCount);
        m.put("account_count", accountCount);
        m.put("created_at", contest.getCreatedAt());
        m.put("updated_at", contest.getUpdatedAt());
        return m;
    }

    // ==================== Contest CRUD ====================

    @GetMapping("/")
    public List<Map<String, Object>> listContests() {
        List<Contest> all = contests.findAllByOrderByIdDesc();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Contest c : all) {
            RegistrationForm form = forms.findById(c.getFormId()).orElse(null);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", c.getId());
            m.put("name", c.getName());
            m.put("status", c.getStatus());
            m.put("form_name", form == null ? "" : form.getName());
            m.put("registration_count", registrations.countByFormId(c.getFormId()));
            m.put("created_at", c.getCreatedAt());
            out.add(m);
        }
        return out;
    }

    @PostMapping("/")
    @Transactional
    public Map<String, Object> createContest(@Valid @RequestBody ContestCreate data) {
        // 校验 form 存在
        if (!forms.existsById(data.getFormId())) {
            throw ApiException.badRequest("关联的报名表不存在");
        }
        // 校验 room_ids 存在
        if (data.getRoomIds() != null && !data.getRoomIds().isEmpty()) {
            Set<Long> missing = validateRooms(data.getRoomIds());
            if (!missing.isEmpty()) {
                throw ApiException.badRequest("机房 ID " + missing + " 不存在");
            }
        }
        LocalDateTime now = LocalDateTime.now();
        Contest contest = new Contest();
        contest.setName(data.getName());
        contest.setPrefix(data.getPrefix());
        contest.setStatus("preparing");
        contest.setFormId(data.getFormId());
        contest.setOjConfigId(data.getOjConfigId());
        contest.setOjContestId(data.getOjContestId());
        contest.setOjWarmupId(data.getOjWarmupId());
        contest.setPasswordLength(data.getPasswordLength() == null ? 10 : data.getPasswordLength());
        contest.setStartTime(data.getStartTime());
        contest.setDuration(data.getDuration());
        contest.setFreezeDuration(data.getFreezeDuration());
        contest.setPenaltyTime(data.getPenaltyTime() == null ? 20 : data.getPenaltyTime());
        contest.setWarmupStartTime(data.getWarmupStartTime());
        contest.setWarmupDuration(data.getWarmupDuration());
        contest.setIsPublic(data.getIsPublic() == null ? true : data.getIsPublic());
        contest.setExportFields(new ArrayList<>());
        contest.setCreatedAt(now);
        contest.setUpdatedAt(now);
        contest = contests.save(contest);

        if (data.getRoomIds() != null) {
            for (Long roomId : data.getRoomIds()) {
                ContestRoom cr = new ContestRoom();
                cr.setContestId(contest.getId());
                cr.setRoomId(roomId);
                contestRooms.save(cr);
            }
        }
        // 自动同步到 DOMjudge（如果有 OJ 配置和时间信息）
        if (contest.getOjConfigId() != null && contest.getStartTime() != null && contest.getDuration() != null) {
            try {
                syncContestToOj(contest);
            } catch (Exception ignored) {
                // 同步失败不影响创建
            }
        }
        return buildContestResponse(contest);
    }

    private Set<Long> validateRooms(List<Long> roomIds) {
        Set<Long> existing = new HashSet<>();
        for (Long id : roomIds) {
            if (rooms.existsById(id)) {
                existing.add(id);
            }
        }
        Set<Long> missing = new HashSet<>(roomIds);
        missing.removeAll(existing);
        return missing;
    }

    @GetMapping("/{contestId}")
    public Map<String, Object> getContest(@PathVariable Long contestId) {
        return buildContestResponse(requireContest(contestId));
    }

    @PutMapping("/{contestId}")
    @Transactional
    public Map<String, Object> updateContest(@PathVariable Long contestId, @Valid @RequestBody ContestUpdate data) {
        Contest contest = requireContest(contestId);
        // Bug-5/6 修复：archived 比赛任何字段都不允许修改（先前守卫仅拦截 finished/archived 基本字段）
        if ("archived".equals(contest.getStatus())) {
            throw ApiException.badRequest("已归档比赛不允许修改");
        }
        if (List.of("finished", "archived").contains(contest.getStatus())) {
            if (data.getName() != null || data.getPrefix() != null
                    || data.getOjConfigId() != null || data.getPasswordLength() != null) {
                throw ApiException.badRequest("已结束/归档的比赛不允许修改基本信息");
            }
        }
        if (data.getName() != null) contest.setName(data.getName());
        if (data.getPrefix() != null) contest.setPrefix(data.getPrefix());
        if (data.getOjConfigId() != null) contest.setOjConfigId(data.getOjConfigId());
        if (data.getOjContestId() != null) contest.setOjContestId(data.getOjContestId().isEmpty() ? null : data.getOjContestId());
        if (data.getOjWarmupId() != null) contest.setOjWarmupId(data.getOjWarmupId().isEmpty() ? null : data.getOjWarmupId());
        if (data.getPasswordLength() != null) contest.setPasswordLength(data.getPasswordLength());
        if (data.getStartTime() != null) contest.setStartTime(data.getStartTime().isEmpty() ? null : data.getStartTime());
        if (data.getDuration() != null) contest.setDuration(data.getDuration().isEmpty() ? null : data.getDuration());
        if (data.getFreezeDuration() != null) contest.setFreezeDuration(data.getFreezeDuration().isEmpty() ? null : data.getFreezeDuration());
        if (data.getPenaltyTime() != null) contest.setPenaltyTime(data.getPenaltyTime());
        if (data.getWarmupStartTime() != null) contest.setWarmupStartTime(data.getWarmupStartTime().isEmpty() ? null : data.getWarmupStartTime());
        if (data.getWarmupDuration() != null) contest.setWarmupDuration(data.getWarmupDuration().isEmpty() ? null : data.getWarmupDuration());
        if (data.getIsPublic() != null) contest.setIsPublic(data.getIsPublic());
        contest.setUpdatedAt(LocalDateTime.now());
        contest = contests.save(contest);
        return buildContestResponse(contest);
    }

    @DeleteMapping("/{contestId}")
    @Transactional
    public Map<String, Object> deleteContest(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        if ("archiving".equals(contest.getStatus())) {
            throw ApiException.badRequest("比赛正在归档清理中，请等待归档完成后再删除");
        }
        if (contest.getOjContestId() != null || contest.getOjWarmupId() != null) {
            throw ApiException.badRequest("该比赛已同步到 DOMjudge，请先将比赛归档（会自动清理 OJ 数据）后再删除");
        }
        long ojEntityCount = ojEntities.countByContestId(contestId);
        if (ojEntityCount > 0) {
            throw ApiException.badRequest("该比赛有已推送到 OJ 的实体，请先将比赛归档并执行清理操作后再删除");
        }
        contests.delete(contest);
        return Map.of("ok", true);
    }

    // ==================== Status ====================

    @PutMapping("/{contestId}/status")
    @Transactional
    public Map<String, Object> updateContestStatus(@PathVariable Long contestId,
                                                   @Valid @RequestBody ContestStatusUpdate data) {
        Contest contest = requireContest(contestId);
        List<String> allowed = VALID_TRANSITIONS.getOrDefault(contest.getStatus(), List.of());
        if (!allowed.contains(data.getStatus())) {
            throw ApiException.badRequest("不允许从「" + contest.getStatus() + "」切换到「" + data.getStatus() + "」");
        }
        if ("archived".equals(data.getStatus())) {
            long ojEntityCount = ojEntities.countByContestId(contestId);
            if (ojEntityCount > 0 && contest.getOjConfigId() != null) {
                contest.setStatus("archiving");
                contest.setUpdatedAt(LocalDateTime.now());
                contests.save(contest);
                pushTaskService.startCleanupTask(contestId);
                return buildContestResponse(contest);
            } else {
                contest.setStatus("archived");
                contest.setUpdatedAt(LocalDateTime.now());
                contests.save(contest);
                return buildContestResponse(contest);
            }
        }
        contest.setStatus(data.getStatus());
        contest.setUpdatedAt(LocalDateTime.now());
        contests.save(contest);
        return buildContestResponse(contest);
    }

    // ==================== Room Association ====================

    @PutMapping("/{contestId}/rooms")
    @Transactional
    public Map<String, Object> updateContestRooms(@PathVariable Long contestId,
                                                  @RequestBody List<Long> roomIds) {
        Contest contest = requireContest(contestId);
        if (List.of("finished", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("已结束/归档的比赛不允许修改机房配置");
        }
        if ("running".equals(contest.getStatus())) {
            Set<Long> current = new HashSet<>();
            for (ContestRoom cr : contestRooms.findByContestId(contestId)) {
                current.add(cr.getRoomId());
            }
            Set<Long> next = new HashSet<>(roomIds);
            next.removeAll(current);
            Set<Long> removed = new HashSet<>(current);
            removed.removeAll(roomIds);
            if (!removed.isEmpty()) {
                throw ApiException.badRequest("比赛进行中不允许移除已有机房（尝试移除: " + removed + "），只能添加新机房");
            }
        }
        if (roomIds != null && !roomIds.isEmpty()) {
            Set<Long> missing = validateRooms(roomIds);
            if (!missing.isEmpty()) {
                throw ApiException.badRequest("机房 ID " + missing + " 不存在");
            }
        }
        contestRooms.deleteByContestId(contestId);
        for (Long roomId : roomIds) {
            ContestRoom cr = new ContestRoom();
            cr.setContestId(contestId);
            cr.setRoomId(roomId);
            contestRooms.save(cr);
        }
        contest.setUpdatedAt(LocalDateTime.now());
        contests.save(contest);
        return buildContestResponse(contest);
    }

    // ==================== Group-Room Mappings ====================

    @GetMapping("/{contestId}/group-mappings")
    public List<Map<String, Object>> getGroupMappings(@PathVariable Long contestId) {
        requireContest(contestId);
        Map<String, List<Long>> raw = new LinkedHashMap<>();
        for (GroupRoomMapping gm : groupMappings.findByContestId(contestId)) {
            raw.computeIfAbsent(gm.getGroupName(), k -> new ArrayList<>()).add(gm.getRoomId());
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, List<Long>> e : raw.entrySet()) {
            out.add(Map.of("group_name", e.getKey(), "room_ids", e.getValue()));
        }
        return out;
    }

    @PutMapping("/{contestId}/group-mappings")
    @Transactional
    public Map<String, Object> updateGroupMappings(@PathVariable Long contestId,
                                                   @Valid @RequestBody GroupRoomMappingUpdate data) {
        Contest contest = requireContest(contestId);
        if (List.of("finished", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("已结束/归档的比赛不允许修改组别映射");
        }
        List<GroupRoomMapping> currentMappings = groupMappings.findByContestId(contestId);
        if ("running".equals(contest.getStatus())) {
            Set<String> currentPairs = new HashSet<>();
            for (GroupRoomMapping gm : currentMappings) {
                currentPairs.add(gm.getGroupName() + ":" + gm.getRoomId());
            }
            Set<String> newPairs = new HashSet<>();
            for (GroupRoomMappingItem item : data.getMappings()) {
                for (Long rid : item.getRoomIds()) {
                    newPairs.add(item.getGroupName() + ":" + rid);
                }
            }
            Set<String> removed = new HashSet<>(currentPairs);
            removed.removeAll(newPairs);
            if (!removed.isEmpty()) {
                throw ApiException.badRequest("比赛进行中不允许删除已有的组别映射，只能添加新映射");
            }
        }
        // 校验 room_ids
        Set<Long> allRoomIds = new HashSet<>();
        for (GroupRoomMappingItem item : data.getMappings()) {
            allRoomIds.addAll(item.getRoomIds());
        }
        if (!allRoomIds.isEmpty()) {
            Set<Long> missing = validateRooms(allRoomIds.stream().toList());
            if (!missing.isEmpty()) {
                throw ApiException.badRequest("机房 ID " + missing + " 不存在");
            }
            Set<Long> allowed = new HashSet<>();
            for (ContestRoom cr : contestRooms.findByContestId(contestId)) {
                allowed.add(cr.getRoomId());
            }
            Set<Long> notReferenced = new HashSet<>(allRoomIds);
            notReferenced.removeAll(allowed);
            if (!notReferenced.isEmpty()) {
                throw ApiException.badRequest("机房 ID " + notReferenced + " 未被本比赛引用，请先在机房管理中加入本比赛");
            }
        }
        Set<String> oldGroupNames = new HashSet<>();
        for (GroupRoomMapping gm : currentMappings) {
            oldGroupNames.add(gm.getGroupName());
        }
        Set<String> newGroupNames = new HashSet<>();
        for (GroupRoomMappingItem item : data.getMappings()) {
            newGroupNames.add(item.getGroupName());
        }
        Set<String> removedGroups = new HashSet<>(oldGroupNames);
        removedGroups.removeAll(newGroupNames);

        groupMappings.deleteByContestId(contestId);
        for (GroupRoomMappingItem item : data.getMappings()) {
            for (Long roomId : item.getRoomIds()) {
                GroupRoomMapping gm = new GroupRoomMapping();
                gm.setContestId(contestId);
                gm.setGroupName(item.getGroupName());
                gm.setRoomId(roomId);
                groupMappings.save(gm);
            }
        }
        // 清理被删除组别的选手座位分配和账号
        if (!removedGroups.isEmpty()) {
            RegistrationForm form = forms.findById(contest.getFormId()).orElse(null);
            if (form != null && form.getSourceGroups() != null) {
                List<String> removedSources = new ArrayList<>();
                for (Map.Entry<String, Object> e : form.getSourceGroups().entrySet()) {
                    if (removedGroups.contains(String.valueOf(e.getValue()))) {
                        removedSources.add(e.getKey());
                    }
                }
                if (!removedSources.isEmpty()) {
                    List<Long> regIds = registrations.findIdsByFormIdAndSourceIn(contest.getFormId(), removedSources);
                    if (!regIds.isEmpty()) {
                        seatAssignments.deleteByContestIdInAndRegistrationIdIn(List.of(contestId), regIds);
                        List<ContestAccount> affected = contestAccounts.findByContestIdAndRegistrationIdIn(contestId, regIds);
                        for (ContestAccount acc : affected) {
                            acc.setSeatAssignmentId(null);
                            contestAccounts.save(acc);
                        }
                    }
                }
            }
        }
        contest.setUpdatedAt(LocalDateTime.now());
        contests.save(contest);
        return buildContestResponse(contest);
    }

    // ==================== Seat Assignment ====================

    @PostMapping("/{contestId}/assign-seats")
    public Map<String, Object> assignSeats(@PathVariable Long contestId,
                                           @RequestParam(defaultValue = "false") boolean force,
                                           @RequestParam(defaultValue = "random") String mode) {
        Contest contest = requireContest(contestId);
        if (force && !"preparing".equals(contest.getStatus())) {
            throw ApiException.badRequest("只有赛前状态可以全量重分配");
        }
        if (!force && List.of("finished", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("比赛已结束，无法分配座位");
        }
        return seatAssignmentService.assignSeatsForContest(contestId, force, mode);
    }

    @GetMapping("/{contestId}/seat-assignments")
    public Map<String, Object> getSeatAssignments(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        List<SeatAssignment> assignments = seatAssignments.findByContestId(contestId);
        List<Long> contestRoomIds = new ArrayList<>();
        for (ContestRoom cr : contestRooms.findByContestId(contestId)) {
            contestRoomIds.add(cr.getRoomId());
        }
        Map<Long, List<Map<String, Object>>> roomGroups = new LinkedHashMap<>();
        for (SeatAssignment a : assignments) {
            if (a.getSeatId() == null) continue;
            Seat seat = seats.findById(a.getSeatId()).orElse(null);
            if (seat == null) continue;
            Room room = rooms.findById(seat.getRoomId()).orElse(null);
            if (room == null) continue;
            Map<String, Object> regData = new LinkedHashMap<>();
            if (a.getRegistrationId() != null) {
                Registration reg = registrations.findById(a.getRegistrationId()).orElse(null);
                if (reg != null) {
                    regData = new LinkedHashMap<>(reg.getData());
                    regData.put("__source__", reg.getSource());
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", a.getId());
            item.put("seat_id", seat.getId());
            item.put("seat_label", seat.getLabel());
            item.put("room_id", room.getId());
            item.put("room_name", room.getName());
            item.put("registration_id", a.getRegistrationId() == null ? 0 : a.getRegistrationId());
            item.put("registration_data", regData);
            roomGroups.computeIfAbsent(room.getId(), k -> new ArrayList<>()).add(item);
        }
        List<Map<String, Object>> roomsResponse = new ArrayList<>();
        for (Long roomId : contestRoomIds) {
            Room room = rooms.findById(roomId).orElse(null);
            if (room == null) continue;
            List<Seat> roomSeats = seats.findByRoomIdOrderBySortOrder(roomId);
            long totalSeats = roomSeats.size();
            List<Map<String, Object>> groupAssignments = roomGroups.getOrDefault(roomId, List.of());
            Map<String, Object> rg = new LinkedHashMap<>();
            rg.put("room_id", roomId);
            rg.put("room_name", room.getName());
            rg.put("total_seats", totalSeats);
            rg.put("assigned_count", groupAssignments.size());
            rg.put("assignments", groupAssignments);
            // 携带机房可用性元信息（与 RoomResponse.assignable 同源）— 前端可在 SeatAssignmentTab
            // 用此禁用「分配座位」按钮 + 显示琥珀色徽章，避免用户提交后才发现机房不可分配
            // 注意：numbered_count/has_duplicate_numbers 与 seatCount/totalSeats 重复，且前端
            // 当前不消费，故不输出（如果以后 RoomAccordion 需要详细统计可再加回）
            SeatAvailabilityCalculator.AvailabilityResult av = SeatAvailabilityCalculator.compute(roomSeats);
            rg.put("assignable", av.assignable);
            rg.put("assignable_issue", av.assignableIssue);
            roomsResponse.add(rg);
        }
        long totalRegistrations = registrations.countByFormId(contest.getFormId());
        long totalAssigned = assignments.size();
        long unassigned = Math.max(0, totalRegistrations - totalAssigned);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rooms", roomsResponse);
        out.put("unassigned_count", unassigned);
        return out;
    }

    @DeleteMapping("/{contestId}/seat-assignments")
    @Transactional
    public Map<String, Object> clearSeatAssignments(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        if (!"preparing".equals(contest.getStatus())) {
            throw ApiException.badRequest("只有赛前状态可以清除座位分配");
        }
        List<SeatAssignment> all = seatAssignments.findByContestId(contestId);
        seatAssignments.deleteAll(all);
        return Map.of("ok", true, "deleted_count", all.size());
    }

    // ==================== Account Generation & Push ====================

    @GetMapping("/{contestId}/accounts")
    public List<Map<String, Object>> getContestAccounts(@PathVariable Long contestId) {
        requireContest(contestId);
        List<ContestAccount> accs = contestAccounts.findByContestId(contestId);
        List<Map<String, Object>> out = new ArrayList<>();
        for (ContestAccount acc : accs) {
            String seatLabel = null;
            String roomName = null;
            if (acc.getSeatAssignmentId() != null) {
                SeatAssignment assignment = seatAssignments.findById(acc.getSeatAssignmentId()).orElse(null);
                if (assignment != null && assignment.getSeatId() != null) {
                    Seat seat = seats.findById(assignment.getSeatId()).orElse(null);
                    if (seat != null) {
                        seatLabel = seat.getLabel();
                        Room room = rooms.findById(seat.getRoomId()).orElse(null);
                        if (room != null) {
                            roomName = room.getName();
                        }
                    }
                }
            }
            Map<String, Object> regData = new LinkedHashMap<>();
            if (acc.getRegistrationId() != null) {
                Registration reg = registrations.findById(acc.getRegistrationId()).orElse(null);
                if (reg != null) {
                    regData = reg.getData() == null ? new LinkedHashMap<>() : new LinkedHashMap<>(reg.getData());
                }
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", acc.getId());
            m.put("account_type", acc.getAccountType());
            m.put("username", acc.getUsername());
            m.put("password", acc.getPassword());
            m.put("display_name", acc.getDisplayName());
            m.put("seat_label", seatLabel);
            m.put("room_name", roomName);
            m.put("registration_data", regData);
            m.put("push_status", acc.getPushStatus());
            m.put("push_error", acc.getPushError());
            m.put("pushed_at", acc.getPushedAt());
            out.add(m);
        }
        return out;
    }

    @PostMapping("/{contestId}/generate-accounts")
    @Transactional
    public Map<String, Object> generateAccounts(@PathVariable Long contestId,
                                                @RequestBody(required = false) Map<String, Object> body) {
        Contest contest = requireContest(contestId);
        if (List.of("finished", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("已结束/归档的比赛不能生成账号");
        }
        if (body != null && body.get("password_length") != null) {
            int pwdLen = Integer.parseInt(String.valueOf(body.get("password_length")));
            if (pwdLen >= 6 && pwdLen <= 20 && pwdLen != contest.getPasswordLength()) {
                contest.setPasswordLength(pwdLen);
                contests.save(contest);
            }
        }
        return contestAccountService.generateContestAccounts(contestId);
    }

    @PostMapping("/{contestId}/push-to-oj")
    public Map<String, Object> pushToOj(@PathVariable Long contestId,
                                        @RequestParam(name = "account_type", defaultValue = "all") String accountType,
                                        @RequestParam(defaultValue = "false") boolean force) {
        Contest contest = requireContest(contestId);
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 实例");
        }
        if (List.of("finished", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("已结束/归档的比赛不能推送");
        }
        if (List.of("contest", "all").contains(accountType) && contest.getOjContestId() == null) {
            throw ApiException.badRequest("请先设置正赛比赛 ID（在比赛概览中同步到 DOMjudge）");
        }
        if (List.of("warmup", "all").contains(accountType) && contest.getOjWarmupId() == null && "warmup".equals(accountType)) {
            throw ApiException.badRequest("请先设置热身赛比赛 ID（在比赛概览中同步到 DOMjudge）");
        }
        boolean started = pushTaskService.startPushTask(contestId, accountType, force);
        if (!started) {
            throw ApiException.conflict("推送任务正在进行中");
        }
        return Map.of("ok", true, "message", "推送任务已启动");
    }

    @GetMapping("/{contestId}/push-status")
    public Map<String, Object> pushStatus(@PathVariable Long contestId,
                                          @RequestParam(name = "account_type", defaultValue = "contest") String accountType) {
        PushTaskService.PushTaskStatus status = pushTaskService.getPushStatus(contestId, accountType);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", status.getStatus());
        out.put("total", status.getTotal());
        out.put("success", status.getSuccess());
        out.put("failed", status.getFailed());
        List<String> errs = status.getErrors() == null ? List.of() : status.getErrors();
        out.put("errors", errs.subList(0, Math.min(10, errs.size())));
        out.put("started_at", status.getStartedAt());
        out.put("finished_at", status.getFinishedAt());
        return out;
    }

    @GetMapping("/{contestId}/verify-push")
    public Map<String, Object> verifyPush(@PathVariable Long contestId,
                                          @RequestParam(name = "account_type", defaultValue = "contest") String accountType) {
        return pushVerifyService.verifyPushStatus(contestId, accountType);
    }

    @PostMapping("/{contestId}/fix-push")
    @Transactional
    public Map<String, Object> fixPush(@PathVariable Long contestId,
                                       @RequestParam(name = "account_type", defaultValue = "contest") String accountType) {
        return fixPushInternal(contestId, accountType);
    }

    @GetMapping("/{contestId}/cleanup-status")
    public Map<String, Object> getCleanupStatusApi(@PathVariable Long contestId) {
        PushTaskService.CleanupTaskStatus task = pushTaskService.getCleanupStatus(contestId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("status", task.getStatus());
        out.put("deleted", task.getDeleted());
        out.put("failed", task.getFailed());
        out.put("errors", task.getErrors());
        out.put("started_at", task.getStartedAt());
        out.put("finished_at", task.getFinishedAt());
        return out;
    }

    @PostMapping("/{contestId}/cleanup")
    public Map<String, Object> cleanupContest(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        if (!List.of("archiving", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("只有归档中/已归档的比赛可以执行清理");
        }
        boolean started = pushTaskService.startCleanupTask(contestId);
        if (!started) {
            return Map.of("ok", false, "message", "清理任务已在运行中");
        }
        return Map.of("ok", true, "message", "清理任务已启动");
    }

    // ==================== DOMjudge Contest Creation ====================

    @PostMapping("/{contestId}/create-oj-contests")
    @Transactional
    public Map<String, Object> createOjContests(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        if ("archived".equals(contest.getStatus())) {
            throw ApiException.badRequest("已归档的比赛不能同步到 OJ");
        }
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 实例");
        }
        return syncContestToOj(contest);
    }

    /** 同步比赛到 DOMjudge（创建或更新）— 对应 _sync_contest_to_oj */
    @Transactional
    public Map<String, Object> syncContestToOj(Contest contest) {
        OjConfig ojConfig = ojConfigs.findById(contest.getOjConfigId()).orElse(null);
        if (ojConfig == null) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("contest", null);
            e.put("warmup", null);
            e.put("errors", List.of("OJ 配置不存在"));
            return e;
        }
        Map<String, Object> results = new LinkedHashMap<>();
        results.put("contest", null);
        results.put("warmup", null);
        List<String> errors = new ArrayList<>();
        results.put("errors", errors);

        if (contest.getStartTime() != null && contest.getDuration() != null) {
            Map<String, Object> contestData = domjudgeContestService.buildContestJson(contest, "contest");
            Map<String, Object> result = domjudgeContestService.createOrUpdateDomjudgeContest(ojConfig, contestData);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                contest.setOjContestId(String.valueOf(result.get("contest_id")));
                results.put("contest", result.get("contest_id"));
                applyContestWebSettings(ojConfig, String.valueOf(result.get("contest_id")), null);
            } else {
                errors.add("正赛: " + result.get("error"));
            }
        }
        if (contest.getWarmupStartTime() != null && contest.getWarmupDuration() != null) {
            Map<String, Object> warmupData = domjudgeContestService.buildContestJson(contest, "warmup");
            Map<String, Object> result = domjudgeContestService.createOrUpdateDomjudgeContest(ojConfig, warmupData);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                contest.setOjWarmupId(String.valueOf(result.get("contest_id")));
                results.put("warmup", result.get("contest_id"));
                applyContestWebSettings(ojConfig, String.valueOf(result.get("contest_id")), null);
            } else {
                errors.add("热身赛: " + result.get("error"));
            }
        }
        contests.save(contest);
        return results;
    }

    /** 创建比赛后通过 Web 界面设置 — 对应 _apply_contest_web_settings */
    private void applyContestWebSettings(OjConfig ojConfig, String contestExtId, List<String> groupIds) {
        try {
            Object data = domjudge.getJson(ojConfig.getBaseUrl(), ojConfig.getUsername(), ojConfig.getPassword(),
                    "/api/v4/contests/" + contestExtId, 10);
            String cid = null;
            if (data instanceof Map<?, ?> m && m.get("cid") != null) {
                cid = String.valueOf(m.get("cid"));
            }
            if (cid == null) return;
            var wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(), ojConfig.getUsername(), ojConfig.getPassword());
            Map<String, Object> settings = new LinkedHashMap<>();
            settings.put("openToAllTeams", false);
            settings.put("medalsEnabled", false);
            if (groupIds != null) {
                settings.put("teamCategories", groupIds);
            }
            wc.updateContestSettings(Integer.parseInt(cid), settings);
        } catch (Exception ignored) {
        }
    }

    // ==================== Export ====================

    @GetMapping("/{contestId}/export-check")
    public Map<String, Object> checkExportReadiness(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        RegistrationForm form = forms.findById(contest.getFormId()).orElse(null);
        Map<String, Object> sourceGroups = form == null ? new LinkedHashMap<>() : form.getSourceGroups();
        long totalRegistrations = registrations.countByFormId(contest.getFormId());
        List<SeatAssignment> assignments = seatAssignments.findByContestId(contestId);
        long assignedCount = assignments.stream().filter(a -> a.getRegistrationId() != null).count();
        long unassignedCount = totalRegistrations - assignedCount;

        List<String> warnings = new ArrayList<>();
        Map<String, Integer> groupUnassigned = new LinkedHashMap<>();
        if (unassignedCount > 0) {
            Set<Long> assignedRegIds = new HashSet<>();
            for (SeatAssignment a : assignments) {
                if (a.getRegistrationId() != null) {
                    assignedRegIds.add(a.getRegistrationId());
                }
            }
            List<Registration> unassignedRegs = registrations.findByFormIdOrderByIdAsc(contest.getFormId());
            for (Registration reg : unassignedRegs) {
                if (assignedRegIds.contains(reg.getId())) continue;
                String group = sourceGroups == null || sourceGroups.isEmpty()
                        ? "__default__"
                        : String.valueOf(sourceGroups.getOrDefault(reg.getSource(), "__default__"));
                groupUnassigned.merge(group, 1, Integer::sum);
            }
            for (Map.Entry<String, Integer> e : groupUnassigned.entrySet()) {
                String label = "__default__".equals(e.getKey()) ? "未分组" : e.getKey();
                warnings.add("「" + label + "」有 " + e.getValue() + " 人未分配座位");
            }
        }
        List<Map<String, Object>> roomStats = new ArrayList<>();
        for (ContestRoom cr : contestRooms.findByContestId(contestId)) {
            Room room = rooms.findById(cr.getRoomId()).orElse(null);
            if (room == null) continue;
            List<Seat> roomSeats = seats.findByRoomIdOrderBySortOrder(room.getId());
            Set<Long> seatIds = new HashSet<>();
            for (Seat s : roomSeats) {
                seatIds.add(s.getId());
            }
            long peopleInRoom = assignments.stream()
                    .filter(a -> a.getSeatId() != null && seatIds.contains(a.getSeatId())).count();
            Map<String, Object> rs = new LinkedHashMap<>();
            rs.put("room_id", room.getId());
            rs.put("room_name", room.getName());
            rs.put("total_seats", roomSeats.size());
            rs.put("assigned", peopleInRoom);
            roomStats.add(rs);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("total_registrations", totalRegistrations);
        out.put("assigned_count", assignedCount);
        out.put("unassigned_count", unassignedCount);
        out.put("warnings", warnings);
        out.put("room_stats", roomStats);
        return out;
    }

    @PostMapping("/{contestId}/export")
    public void exportPrintTable(@PathVariable Long contestId, @Valid @RequestBody ExportRequest data,
                                 HttpServletResponse response) throws Exception {
        Contest contest = requireContest(contestId);
        byte[] content;
        String mediaType;
        String filename;
        if ("excel".equals(data.getFormat())) {
            content = contestExportService.exportPrintTableExcel(contestId, data.getFields(), data.getRoomIds());
            filename = contest.getName() + "_打印表.xlsx";
            mediaType = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        } else {
            content = contestExportService.exportPrintTablePdf(contestId, data.getFields(), data.getRoomIds());
            filename = contest.getName() + "_打印表.pdf";
            mediaType = "application/pdf";
        }
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType(mediaType);
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        response.getOutputStream().write(content);
    }

    @PutMapping("/{contestId}/export-fields")
    @Transactional
    public Map<String, Object> updateExportFields(@PathVariable Long contestId, @RequestBody List<String> fields) {
        Contest contest = requireContest(contestId);
        contest.setExportFields(new ArrayList<Object>(fields));
        contest.setUpdatedAt(LocalDateTime.now());
        contests.save(contest);
        return Map.of("ok", true);
    }

    // ==================== Scoreboard ====================

    @GetMapping("/{contestId}/scoreboard")
    public Map<String, Object> getScoreboard(@PathVariable Long contestId,
                                             @RequestParam(defaultValue = "false") boolean refresh) {
        requireContest(contestId);
        try {
            Map<String, Object> data = scoreboardService.buildScoreboardData(contestId);
            applyMedalsToScoreboard(contestId, data);
            return data;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (Exception e) {
            throw new ApiException(502, "OJ API 请求失败: " + e.getMessage());
        }
    }

    /** 对 scoreboard 数据应用奖牌计算 — 对应 _apply_medals_to_scoreboard */
    private void applyMedalsToScoreboard(Long contestId, Map<String, Object> data) {
        Contest contest = requireContest(contestId);
        Object medalConfig = contest.getMedalConfig();
        if (medalConfig instanceof Map<?, ?> mc && mc.get("groups") != null) {
            List<Map<String, Object>> rows = castRows(data.get("rows"));
            List<String> teamIds = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                teamIds.add(String.valueOf(row.get("team_id")));
            }
            ScoreboardService.TeamGroupMapping mapping = scoreboardService.buildTeamGroupMapping(contest, teamIds);
            List<String> groupNames = mapping.groupNames();
            Map<String, String> teamGroupMap = mapping.teamGroupMap();
            boolean anyGroup = teamGroupMap.values().stream().anyMatch(v -> v != null && !v.isBlank());
            if (groupNames != null && !groupNames.isEmpty() && anyGroup) {
                for (Map<String, Object> row : rows) {
                    row.put("group", teamGroupMap.get(String.valueOf(row.get("team_id"))));
                }
            }
        }
        data.put("rows", scoreboardService.calculateMedals(castRows(data.get("rows")),
                medalConfig instanceof Map<?, ?> m ? (Map<String, Object>) m : null));
        data.put("medal_config", medalConfig);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> castRows(Object o) {
        return (List<Map<String, Object>>) o;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
    }

    @PostMapping("/{contestId}/scoreboard/fetch")
    public Map<String, Object> fetchRealScoreboard(@PathVariable Long contestId) {
        requireContest(contestId);
        try {
            OjScoreboardBase.RawScoreboardData raw = scoreboardService.fetchScoreboardFromOj(contestId, false);
            Map<String, Object> payload = scoreboardService.buildScoreboardData(contestId, false, raw);
            applyMedalsToScoreboard(contestId, payload);
            Map<String, Object> rendered = eventFeedService.renderEventFeed(contestId, raw);
            @SuppressWarnings("unchecked")
            List<String> warnings = rendered.get("warnings") instanceof List<?> l
                    ? (List<String>) l : new ArrayList<>();
            scoreboardCacheService.saveDraft(contestId, payload, String.valueOf(rendered.get("content")), warnings);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("source", "draft");
            out.put("scoreboard", payload);
            out.put("warnings", warnings);
            return out;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (Exception e) {
            throw new ApiException(502, "OJ API 请求失败: " + e.getMessage());
        }
    }

    @GetMapping("/{contestId}/scoreboard/cache")
    public Map<String, Object> getScoreboardCache(@PathVariable Long contestId) {
        return scoreboardCacheService.loadCacheStatus(contestId);
    }

    @PostMapping("/{contestId}/scoreboard/restore-last-good")
    public Map<String, Object> restoreLastGood(@PathVariable Long contestId) {
        try {
            return scoreboardCacheService.restoreLastGoodScoreboard(contestId);
        } catch (Exception e) {
            throw ApiException.notFound("无可用的上次成功数据");
        }
    }

    @GetMapping("/{contestId}/scoreboard/resolver-data")
    public Map<String, Object> getResolverData(@PathVariable Long contestId) {
        requireContest(contestId);
        try {
            return scoreboardService.buildResolverData(contestId);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (Exception e) {
            throw new ApiException(502, "OJ API 请求失败: " + e.getMessage());
        }
    }

    @PostMapping("/{contestId}/scoreboard/export")
    public void exportScoreboard(@PathVariable Long contestId, @RequestBody(required = false) ScoreboardExportRequest data,
                                 HttpServletResponse response) throws Exception {
        Contest contest = requireContest(contestId);
        Map<String, Object> scoreboardData;
        try {
            scoreboardData = scoreboardService.buildScoreboardData(contestId);
        } catch (Exception e) {
            throw new ApiException(502, "OJ API 请求失败: " + e.getMessage());
        }
        Object medalCfg = (data != null && data.getMedalConfig() != null)
                ? medalToMap(data.getMedalConfig()) : contest.getMedalConfig();
        List<Map<String, Object>> rowsWithMedals = scoreboardService.calculateMedals(castRows(scoreboardData.get("rows")),
                medalCfg instanceof Map<?, ?> m ? (Map<String, Object>) m : null);
        byte[] content = scoreboardService.exportScoreboardExcel(rowsWithMedals,
                castListOfMaps(scoreboardData.get("problems")), contest.getName());
        String filename = contest.getName() + "_榜单.xlsx";
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        response.getOutputStream().write(content);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> castListOfMaps(Object o) {
        return o instanceof List<?> l ? (List<Map<String, Object>>) l : new ArrayList<>();
    }

    private Map<String, Object> medalToMap(MedalConfigRequest c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", c.getMode());
        m.put("gold", c.getGold());
        m.put("silver", c.getSilver());
        m.put("bronze", c.getBronze());
        if (c.getGroups() != null) {
            m.put("groups", c.getGroups());
        }
        return m;
    }

    @PutMapping("/{contestId}/medal-config")
    @Transactional
    public Map<String, Object> updateMedalConfig(@PathVariable Long contestId, @RequestBody MedalConfigRequest config) {
        Contest contest = requireContest(contestId);
        contest.setMedalConfig(medalToMap(config));
        contest.setUpdatedAt(LocalDateTime.now());
        contests.save(contest);
        return Map.of("ok", true, "medal_config", contest.getMedalConfig());
    }

    @GetMapping("/{contestId}/scoreboard/xcpcio")
    public Map<String, Object> getXcpcioData(@PathVariable Long contestId) {
        requireContest(contestId);
        return scoreboardService.buildXcpcioData(contestId);
    }

    // ==================== Mock 数据生成 ====================

    @PostMapping("/{contestId}/mock-generate")
    @Transactional
    public Map<String, Object> mockGenerate(@PathVariable Long contestId) {
        Contest contest = requireContest(contestId);
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 实例");
        }
        if (contest.getOjContestId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 比赛 ID");
        }
        OjConfig ojConfig = ojConfigs.findById(contest.getOjConfigId())
                .orElseThrow(() -> ApiException.badRequest("OJ 配置不存在"));

        OjScoreboardBase.OjScoreboardAdapter adapter = ojScoreboardFactory.getScoreboardAdapter(ojConfig.getOjType());
        OjScoreboardBase.RawScoreboardData raw;
        try {
            raw = adapter.fetchScoreboard(ojConfig.getBaseUrl(), ojConfig.getUsername(), ojConfig.getPassword(),
                    contest.getOjContestId(), false);
        } catch (Exception e) {
            throw new ApiException(502, "OJ API 请求失败: " + e.getMessage());
        }
        if (raw.teams().isEmpty()) {
            throw ApiException.badRequest("比赛无队伍数据");
        }
        if (raw.problems().isEmpty()) {
            throw ApiException.badRequest("比赛无题目数据");
        }

        ScoreboardService.TeamGroupMapping tgm = scoreboardService.buildTeamGroupMapping(contest,
                new ArrayList<>(raw.teams().keySet()));
        List<String> groupNames = tgm.groupNames();
        Map<String, String> teamGroupMap = tgm.teamGroupMap();

        int durationMinutes = parseDurationToMinutes(contest.getDuration());
        int freezeMinutes = parseDurationToMinutes(contest.getFreezeDuration());

        List<Map<String, Object>> mockTeams = new ArrayList<>();
        for (String tid : raw.teams().keySet()) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("id", tid);
            t.put("group", teamGroupMap.get(tid));
            mockTeams.add(t);
        }
        List<Map<String, Object>> mockProblems = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardProblem p : raw.problems()) {
            mockProblems.add(Map.of("id", p.label(), "label", p.label()));
        }
        List<Map<String, Object>> submissions = mockContestService.generateMockSubmissions(
                mockTeams, mockProblems, durationMinutes, freezeMinutes, null);

        int penaltyTime = contest.getPenaltyTime() == null ? 20 : contest.getPenaltyTime();

        // ---- _build_mock_scoreboard 逻辑 ----
        List<Map<String, Object>> problemList = new ArrayList<>();
        for (OjScoreboardBase.ScoreboardProblem p : raw.problems()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", p.label());
            pm.put("label", p.label());
            pm.put("name", p.name());
            problemList.add(pm);
        }
        List<String> problemIds = raw.problems().stream().map(OjScoreboardBase.ScoreboardProblem::label).toList();

        List<Map<String, Object>> teamResults = new ArrayList<>();
        for (Map.Entry<String, OjScoreboardBase.ScoreboardTeam> entry : raw.teams().entrySet()) {
            String tid = entry.getKey();
            OjScoreboardBase.ScoreboardTeam team = entry.getValue();
            List<Map<String, Object>> teamProblems = new ArrayList<>();
            int numSolved = 0;
            int totalTime = 0;
            for (String pid : problemIds) {
                List<Map<String, Object>> teamProbSubs = submissions.stream()
                        .filter(s -> tid.equals(s.get("team_id")) && pid.equals(s.get("problem_id")))
                        .sorted(Comparator.comparingDouble(
                                s -> contestTimeToSeconds(String.valueOf(s.get("contest_time")))))
                        .toList();
                boolean solved = false;
                int timeMin = 0;
                int numJudged = 0;
                int waBeforeAc = 0;
                for (Map<String, Object> sub : teamProbSubs) {
                    if ("AC".equals(sub.get("judgement_type_id"))) {
                        solved = true;
                        numJudged = waBeforeAc + 1;
                        timeMin = (int) (contestTimeToSeconds(String.valueOf(sub.get("contest_time"))) / 60);
                        break;
                    } else {
                        waBeforeAc++;
                    }
                }
                Map<String, Object> pp = new LinkedHashMap<>();
                if (solved) {
                    numSolved++;
                    totalTime += timeMin + penaltyTime * waBeforeAc;
                    pp.put("problem_id", pid);
                    pp.put("num_judged", numJudged);
                    pp.put("num_pending", 0);
                    pp.put("solved", true);
                    pp.put("time", timeMin);
                    pp.put("first_to_solve", false);
                } else {
                    numJudged = waBeforeAc;
                    pp.put("problem_id", pid);
                    pp.put("num_judged", numJudged);
                    pp.put("num_pending", 0);
                    pp.put("solved", false);
                    pp.put("time", 0);
                    pp.put("first_to_solve", false);
                }
                teamProblems.add(pp);
            }
            Map<String, Object> tr = new LinkedHashMap<>();
            tr.put("team_id", tid);
            String teamName = team.name() != null && !team.name().isBlank() ? team.name()
                    : (team.displayName() != null && !team.displayName().isBlank() ? team.displayName() : tid);
            tr.put("team_name", teamName);
            tr.put("organization", team.organization() == null ? "" : team.organization());
            tr.put("num_solved", numSolved);
            tr.put("total_time", totalTime);
            tr.put("problems", teamProblems);
            tr.put("group", teamGroupMap.get(tid));
            tr.put("registration_data", new LinkedHashMap<>());
            teamResults.add(tr);
        }
        // first_to_solve 标记
        for (String pid : problemIds) {
            Integer earliestTime = null;
            String earliestTeam = null;
            for (Map<String, Object> tr : teamResults) {
                for (Object ppObj : (List<?>) tr.get("problems")) {
                    Map<String, Object> pp = castMap2(ppObj);
                    if (pid.equals(pp.get("problem_id")) && Boolean.TRUE.equals(pp.get("solved"))) {
                        int t = ((Number) pp.get("time")).intValue();
                        if (earliestTime == null || t < earliestTime) {
                            earliestTime = t;
                            earliestTeam = String.valueOf(tr.get("team_id"));
                        }
                    }
                }
            }
            if (earliestTeam != null) {
                for (Map<String, Object> tr : teamResults) {
                    if (earliestTeam.equals(tr.get("team_id"))) {
                        for (Object ppObj : (List<?>) tr.get("problems")) {
                            Map<String, Object> pp = castMap2(ppObj);
                            if (pid.equals(pp.get("problem_id"))) {
                                pp.put("first_to_solve", true);
                            }
                        }
                    }
                }
            }
        }
        // 排序：num_solved DESC, total_time ASC
        teamResults.sort(Comparator.comparingInt((Map<String, Object> r) -> (int) r.get("num_solved")).reversed()
                .thenComparingInt(r -> (int) r.get("total_time")));
        // rank（同分同名次）
        for (int i = 0; i < teamResults.size(); i++) {
            Map<String, Object> row = teamResults.get(i);
            if (i > 0) {
                Map<String, Object> prev = teamResults.get(i - 1);
                if (row.get("num_solved").equals(prev.get("num_solved"))
                        && row.get("total_time").equals(prev.get("total_time"))) {
                    row.put("rank", prev.get("rank"));
                } else {
                    row.put("rank", i + 1);
                }
            } else {
                row.put("rank", 1);
            }
        }

        // ---- 奖牌计算 ----
        Map<String, Object> medalConfig = contest.getMedalConfig();
        if (medalConfig == null) {
            medalConfig = new LinkedHashMap<>();
            medalConfig.put("mode", "percent");
            medalConfig.put("gold", 10);
            medalConfig.put("silver", 20);
            medalConfig.put("bronze", 30);
        }
        boolean hasGroup = !groupNames.isEmpty()
                && teamGroupMap.values().stream().anyMatch(v -> v != null && !v.isBlank());
        if (hasGroup && !medalConfig.containsKey("groups")) {
            Map<String, Object> groupsCfg = new LinkedHashMap<>();
            for (String g : groupNames) {
                Map<String, Object> gc = new LinkedHashMap<>();
                gc.put("gold", 10);
                gc.put("silver", 20);
                gc.put("bronze", 30);
                groupsCfg.put(g, gc);
            }
            Map<String, Object> withGroups = new LinkedHashMap<>(medalConfig);
            withGroups.put("groups", groupsCfg);
            medalConfig = withGroups;
        }
        List<Map<String, Object>> rows = scoreboardService.calculateMedals(teamResults, medalConfig);

        // ---- event feed ----
        List<Map<String, Object>> groupsForFeed = null;
        Map<String, String> teamGroupsForFeed = null;
        if (!groupNames.isEmpty()) {
            groupsForFeed = new ArrayList<>();
            Map<String, String> nameToGid = new LinkedHashMap<>();
            for (int i = 0; i < groupNames.size(); i++) {
                String g = groupNames.get(i);
                String gid = "group-g" + (i + 1);
                nameToGid.put(g, gid);
                Map<String, Object> gf = new LinkedHashMap<>();
                gf.put("id", gid);
                gf.put("name", g);
                groupsForFeed.add(gf);
            }
            if (hasGroup) {
                teamGroupsForFeed = new LinkedHashMap<>();
                for (Map.Entry<String, String> e : teamGroupMap.entrySet()) {
                    if (e.getValue() != null && !e.getValue().isBlank() && nameToGid.containsKey(e.getValue())) {
                        teamGroupsForFeed.put(e.getKey(), nameToGid.get(e.getValue()));
                    }
                }
            }
        }
        List<Map<String, Object>> awards = scoreboardService.buildGroupedAwards(rows,
                groupNames.isEmpty() ? null : groupNames);

        List<OjScoreboardBase.SubmissionRun> mockSubmissionRuns = new ArrayList<>();
        for (Map<String, Object> s : submissions) {
            boolean correct = "AC".equals(s.get("judgement_type_id"));
            mockSubmissionRuns.add(new OjScoreboardBase.SubmissionRun(
                    String.valueOf(s.get("team_id")),
                    String.valueOf(s.get("problem_id")),
                    String.valueOf(s.get("contest_time")),
                    correct ? "correct" : "incorrect",
                    String.valueOf(s.get("submission_id")),
                    String.valueOf(s.get("judgement_type_id")),
                    "j-" + s.get("submission_id")));
        }
        try {
            eventFeedService.writeEventFeed(contestId, false, groupsForFeed, teamGroupsForFeed,
                    awards, mockSubmissionRuns, null);
        } catch (Exception ignored) {
            // event feed 生成失败不阻塞返回 mock scoreboard
        }

        Map<String, Object> scoreboardResult = new LinkedHashMap<>();
        scoreboardResult.put("rows", rows);
        scoreboardResult.put("problems", problemList);
        scoreboardResult.put("contest_time", contest.getDuration() == null ? "5:00:00" : contest.getDuration());
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("started", contest.getStartTime());
        state.put("frozen", null);
        state.put("ended", null);
        state.put("finalized", null);
        scoreboardResult.put("state", state);
        scoreboardResult.put("medal_config", medalConfig);
        scoreboardResult.put("mock", true);
        return scoreboardResult;
    }

    // ==================== ICPC Resolver ====================

    @PostMapping("/{contestId}/resolver/start")
    public Map<String, Object> startContestResolver(@PathVariable Long contestId,
                                                    @RequestBody(required = false) ResolverStartRequest data) {
        ResolverStartRequest req = data == null ? new ResolverStartRequest() : data;
        Map<String, Object> options = new LinkedHashMap<>();
        options.put("speed", req.getSpeed());
        options.put("display", req.getDisplay());
        options.put("test", req.getTest());
        options.put("single_step", req.getSingleStep());
        options.put("light", req.getLight());
        options.put("info", req.getInfo());
        String source = req.getSource() != null ? req.getSource() : (Boolean.TRUE.equals(req.getSkipFeed()) ? "mock" : "live");
        Map<String, Object> result = resolverService.startResolverForContest(contestId, options,
                Boolean.TRUE.equals(req.getSkipFeed()), source);
        if (!Boolean.TRUE.equals(result.get("ok"))) {
            throw new ApiException(500, String.valueOf(result.get("error")));
        }
        return result;
    }

    @PostMapping("/{contestId}/resolver/stop")
    public Map<String, Object> stopContestResolver(@PathVariable Long contestId) {
        Map<String, Object> result = resolverService.stopResolver();
        if (!Boolean.TRUE.equals(result.get("ok"))) {
            throw new ApiException(500, String.valueOf(result.get("error")));
        }
        return result;
    }

    @GetMapping("/{contestId}/resolver/status")
    public Map<String, Object> getContestResolverStatus(@PathVariable Long contestId) {
        return resolverService.getResolverStatus();
    }

    // ==================== 辅助方法 ====================

    /** 将 'H:MM:SS' 或 'H:MM' 格式的时长转为分钟数 — 对应 _parse_duration_to_minutes */
    private int parseDurationToMinutes(String duration) {
        if (duration == null || duration.isBlank()) {
            return 300;
        }
        String[] parts = duration.trim().split(":");
        try {
            if (parts.length >= 2) {
                return Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
            }
            return 300;
        } catch (NumberFormatException e) {
            return 300;
        }
    }

    /** 将 H:MM:SS.000 格式转为总秒数 — 对应 _contest_time_to_seconds */
    private double contestTimeToSeconds(String t) {
        String[] parts = t.split(":");
        int h = Integer.parseInt(parts[0]);
        int m = Integer.parseInt(parts[1]);
        String[] secParts = parts[2].split("\\.");
        int s = Integer.parseInt(secParts[0]);
        int ms = secParts.length > 1 ? Integer.parseInt(secParts[1]) : 0;
        return h * 3600 + m * 60 + s + ms / 1000.0;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> castMap2(Object o) {
        return (Map<String, Object>) o;
    }

    /** 移除实体跟踪记录 — 对应 _untrack_entity */
    private void untrack(Long contestId, String entityType, String entityId) {
        List<ContestOjEntity> entities = ojEntities.findByContestIdAndEntityType(contestId, entityType);
        for (ContestOjEntity e : entities) {
            if (entityId.equals(e.getEntityId())) {
                ojEntities.delete(e);
            }
        }
    }

    /** 修复校验问题：重置不一致账号为 pending，删除孤儿数据 — 对应 routers/contests.py fix_push */
    @Transactional
    public Map<String, Object> fixPushInternal(Long contestId, String accountType) {
        Contest contest = requireContest(contestId);
        OjConfig ojConfig = ojConfigs.findById(contest.getOjConfigId())
                .orElseThrow(() -> ApiException.badRequest("OJ 配置不存在"));

        Map<String, Object> result = pushVerifyService.verifyPushStatus(contestId, accountType);
        List<Map<String, Object>> issues = castListOfMaps(result.get("issues"));
        List<Map<String, Object>> orphans = castListOfMaps(result.get("orphans"));

        Set<String> SKIP_DETAILS = Set.of("org_name_mismatch", "group_name_mismatch",
                "missing_team_categories", "incomplete_team_categories", "wrong_team_categories");

        int fixed = 0;
        int deletedOrphans = 0;
        List<String> errors = new ArrayList<>();

        // 重置不一致账号为 pending
        for (Map<String, Object> issue : issues) {
            String detail = String.valueOf(issue.getOrDefault("detail", ""));
            if (SKIP_DETAILS.contains(detail)) {
                continue;
            }
            Object usernameObj = issue.get("username");
            if (usernameObj == null) {
                continue;
            }
            String username = String.valueOf(usernameObj);
            if (username.isBlank()) {
                continue;
            }
            untrack(contestId, "user", username);
            untrack(contestId, "team", username);
            List<ContestAccount> accs = contestAccounts.findByContestIdAndUsername(contestId, username);
            for (ContestAccount acc : accs) {
                if (!"all".equals(accountType) && !accountType.equals(acc.getAccountType())) {
                    continue;
                }
                acc.setPushStatus("pending");
                acc.setPushedAt(null);
                acc.setPushError(null);
                contestAccounts.save(acc);
            }
            fixed++;
        }

        // 处理孤儿数据
        List<String[]> orphanDeleteList = new ArrayList<>();
        for (Map<String, Object> orphan : orphans) {
            Object orphanIdObj = orphan.get("username");
            if (orphanIdObj == null) {
                continue;
            }
            String orphanId = String.valueOf(orphanIdObj);
            if (orphanId.isBlank()) {
                continue;
            }
            String detail = String.valueOf(orphan.getOrDefault("detail", ""));
            if ("orphan_team".equals(detail)) {
                orphanDeleteList.add(new String[]{"user", orphanId});
                orphanDeleteList.add(new String[]{"team", orphanId});
            } else if ("orphan_org".equals(detail)) {
                try {
                    Object orgData = domjudge.getJson(ojConfig.getBaseUrl(), ojConfig.getUsername(),
                            ojConfig.getPassword(), "/api/v4/organizations/" + orphanId, 10);
                    if (orgData instanceof Map<?, ?> om && om.get("affilid") != null) {
                        var wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(),
                                ojConfig.getUsername(), ojConfig.getPassword());
                        wc.deleteOrganization(Integer.parseInt(String.valueOf(om.get("affilid"))));
                    }
                } catch (Exception e) {
                    errors.add("删除 org " + orphanId + ": " + truncateMsg(e.getMessage()));
                }
                untrack(contestId, "organization", orphanId);
            } else if ("orphan_group".equals(detail) || "empty_group".equals(detail)) {
                if (orphanId.contains("/")) {
                    String cidPart = orphanId.split("/", 2)[0];
                    String groupExtId = orphanId.split("/", 2)[1];
                    try {
                        Object groupData = domjudge.getJson(ojConfig.getBaseUrl(), ojConfig.getUsername(),
                                ojConfig.getPassword(), "/api/v4/contests/" + cidPart + "/groups/" + groupExtId, 10);
                        if (groupData instanceof Map<?, ?> gm && gm.get("categoryid") != null) {
                            var wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(),
                                    ojConfig.getUsername(), ojConfig.getPassword());
                            wc.deleteCategory(Integer.parseInt(String.valueOf(gm.get("categoryid"))));
                        }
                    } catch (Exception e) {
                        errors.add("删除 group " + groupExtId + ": " + truncateMsg(e.getMessage()));
                    }
                }
                String orphanGroupExt = orphanId.contains("/") ? orphanId.split("/", 2)[1] : orphanId;
                Map<String, ContestOjEntity> trackedGroups = contestPushService.getTrackedEntities(contestId, "group");
                for (ContestOjEntity entity : trackedGroups.values()) {
                    if (entity.getEntityName() != null && !entity.getEntityName().isBlank()
                            && entity.getEntityName().split("\\|")[0].equals(orphanGroupExt)) {
                        ojEntities.delete(entity);
                        break;
                    }
                }
            }
            deletedOrphans++;
        }

        // 批量删除孤儿 team/user（通过 API 查询 id + Web 删除）
        for (String[] item : orphanDeleteList) {
            String type = item[0];
            String username = item[1];
            try {
                String apiPath = "user".equals(type)
                        ? "/api/v4/users/" + username : "/api/v4/teams/" + username;
                Object data = domjudge.getJson(ojConfig.getBaseUrl(), ojConfig.getUsername(),
                        ojConfig.getPassword(), apiPath, 10);
                if (data instanceof Map<?, ?> dm) {
                    Object idObj = "user".equals(type) ? dm.get("userid") : dm.get("teamid");
                    if (idObj != null) {
                        var wc = webClientFactory.get(ojConfig.getId(), ojConfig.getBaseUrl(),
                                ojConfig.getUsername(), ojConfig.getPassword());
                        if ("user".equals(type)) {
                            wc.deleteUser(Integer.parseInt(String.valueOf(idObj)));
                        } else {
                            wc.deleteTeam(Integer.parseInt(String.valueOf(idObj)));
                        }
                    }
                }
            } catch (Exception e) {
                errors.add("删除 " + type + " " + username + ": " + truncateMsg(e.getMessage()));
            }
        }

        // group_name_mismatch：重置跟踪让推送时更新
        for (Map<String, Object> issue : issues) {
            String detail = String.valueOf(issue.getOrDefault("detail", ""));
            if ("group_name_mismatch".equals(detail)) {
                Object groupRefObj = issue.get("username");
                String groupRef = groupRefObj == null ? "" : String.valueOf(groupRefObj);
                if (groupRef.contains("/")) {
                    String cidPart = groupRef.split("/", 2)[0];
                    String prefix = (contest.getOjWarmupId() != null && cidPart.equals(contest.getOjWarmupId()))
                            ? "warmup:" : "contest:";
                    Map<String, ContestOjEntity> trackedGroups = contestPushService.getTrackedEntities(contestId, "group");
                    List<ContestOjEntity> toDelete = new ArrayList<>();
                    for (Map.Entry<String, ContestOjEntity> e : trackedGroups.entrySet()) {
                        if (e.getKey().startsWith(prefix)) {
                            toDelete.add(e.getValue());
                        }
                    }
                    ojEntities.deleteAll(toDelete);
                    fixed++;
                }
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("fixed", fixed);
        out.put("deleted_orphans", deletedOrphans);
        out.put("errors", errors);
        return out;
    }

    private String truncateMsg(String msg) {
        if (msg == null) {
            return "";
        }
        return msg.length() <= 100 ? msg : msg.substring(0, 100);
    }
}
