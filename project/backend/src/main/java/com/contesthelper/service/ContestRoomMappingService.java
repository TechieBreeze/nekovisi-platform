package com.contesthelper.service;

import com.contesthelper.dto.GroupRoomMappingItem;
import com.contesthelper.dto.GroupRoomMappingUpdate;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.ContestRoom;
import com.contesthelper.model.GroupRoomMapping;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.ContestRoomRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 比赛-机房关联 + 组别-机房映射业务逻辑。
 *
 * 之前全在 ContestsController 内（96 行 updateGroupMappings + 38 行 updateContestRooms），
 * 抽到 Service 后 controller 只剩 HTTP 转发 + 委派，方便测试 + 复用。
 *
 * 与座位侧 SeatAssignmentService 对齐：service 负责业务规则，controller 只做 HTTP。
 *
 * 业务规则（与原 ContestsController 一致）：
 * - finished/archived 比赛禁止修改
 * - running 状态禁止删除已有机房，只能新增
 * - running 状态禁止删除已有组别映射（"比赛进行中不允许删除已有的组别映射"）
 * - 删除组别时级联清理被删组别选手的座位分配 + 账号关联（cleanupEmptyGroupMappings）
 * - updateContestRooms 后必须 updateUpdatedAt
 */
@Service
public class ContestRoomMappingService {

    private final ContestRepository contests;
    private final ContestRoomRepository contestRooms;
    private final RoomRepository rooms;
    private final GroupRoomMappingRepository groupMappings;
    private final RegistrationFormRepository forms;
    private final RegistrationRepository registrations;
    private final SeatAssignmentRepository seatAssignments;
    private final ContestAccountRepository contestAccounts;
    private final SeatRepository seats;

    /**
     * 显式 setter（仅用于单元测试注入 mock EntityManager）。
     * Round 7 m5 修复：测试改用 setter 而非 ReflectionTestUtils.setField，
     * 避免未来重构（如构造器注入）打破"测试与实现对称"。
     */
    void setEntityManager(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @PersistenceContext
    private EntityManager entityManager;

    public ContestRoomMappingService(ContestRepository contests,
                                     ContestRoomRepository contestRooms,
                                     RoomRepository rooms,
                                     GroupRoomMappingRepository groupMappings,
                                     RegistrationFormRepository forms,
                                     RegistrationRepository registrations,
                                     SeatAssignmentRepository seatAssignments,
                                     ContestAccountRepository contestAccounts) {
        this(contests, contestRooms, rooms, groupMappings, forms, registrations, seatAssignments, contestAccounts, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public ContestRoomMappingService(ContestRepository contests,
                                     ContestRoomRepository contestRooms,
                                     RoomRepository rooms,
                                     GroupRoomMappingRepository groupMappings,
                                     RegistrationFormRepository forms,
                                     RegistrationRepository registrations,
                                     SeatAssignmentRepository seatAssignments,
                                     ContestAccountRepository contestAccounts,
                                     SeatRepository seats) {
        this.contests = contests;
        this.contestRooms = contestRooms;
        this.rooms = rooms;
        this.groupMappings = groupMappings;
        this.forms = forms;
        this.registrations = registrations;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
        this.seats = seats;
    }

    // ─── 机房关联 ──────────────────────────────────────────────

    /**
     * 替换比赛关联的机房列表。
     * 校验：
     * - finished/archived 比赛禁止修改
     * - running 比赛禁止删除已有机房（只能新增）
     * - roomIds 中所有 ID 必须存在于 rooms 表
     */
    @Transactional
    public Contest updateContestRooms(Long contestId, List<Long> roomIds) {
        Contest contest = requireContest(contestId);
        // roomIds 为 null 时下面 `removed.removeAll(roomIds)` 直接 NPE → 500。
        // 该端点签名是裸 List<Long>（没有 wrapper DTO 可挂 @NotNull），
        // 所以在 service 层挡。语义：null = 不修改关联机房（缺省），
        // 要清空请显式传空列表 []。
        if (roomIds == null) {
            return contest;
        }
        if (List.of("finished", "archiving", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("已结束/归档的比赛不允许修改机房配置");
        }
        Set<Long> removedRooms = contestRooms.findByContestId(contestId).stream()
                .map(ContestRoom::getRoomId).collect(java.util.stream.Collectors.toSet());
        removedRooms.removeAll(roomIds);
        if (!removedRooms.isEmpty()) {
            boolean removedHasMappings = groupMappings.findByContestId(contestId).stream()
                    .anyMatch(m -> removedRooms.contains(m.getRoomId()));
            boolean removedHasSeats;
            if (seats != null) {
                List<Long> removedSeatIds = seats.findIdsByRoomIdIn(removedRooms);
                removedHasSeats = !removedSeatIds.isEmpty()
                        && seatAssignments.countByContestIdAndSeatIdIn(contestId, removedSeatIds) > 0;
            } else {
                removedHasSeats = !seatAssignments.findByContestId(contestId).isEmpty();
            }
            if (removedHasSeats || removedHasMappings) {
                throw ApiException.conflict("移除机房前请先清除该机房的座位分配，并移除该机房的组别映射");
            }
        }
        if ("running".equals(contest.getStatus())) {
            Set<Long> current = new HashSet<>();
            for (ContestRoom cr : contestRooms.findByContestId(contestId)) {
                current.add(cr.getRoomId());
            }
            Set<Long> removed = new HashSet<>(current);
            removed.removeAll(roomIds);
            if (!removed.isEmpty()) {
                throw ApiException.badRequest(
                    "比赛进行中不允许移除已有机房（尝试移除: " + removed + "），只能添加新机房");
            }
        }
        if (roomIds != null && !roomIds.isEmpty()) {
            Set<Long> missing = validateRooms(roomIds);
            if (!missing.isEmpty()) {
                throw ApiException.badRequest("机房 ID " + missing + " 不存在");
            }
        }
        contestRooms.deleteByContestId(contestId);
        // 显式 flush + clear — 同 updateGroupMappings 的 unique 撞键问题
        entityManager.flush();
        entityManager.clear();
        for (Long roomId : roomIds) {
            ContestRoom cr = new ContestRoom();
            cr.setContestId(contestId);
            cr.setRoomId(roomId);
            contestRooms.save(cr);
        }
        contest.setUpdatedAt(LocalDateTime.now());
        return contests.save(contest);
    }

    // ─── 组别-机房映射 ────────────────────────────────────────

    /**
     * 读取比赛的组别-机房映射（按组名聚合 room_ids）。
     * 返回 [{group_name, room_ids:[1,2,3]}, ...]
     */
    public List<Map<String, Object>> getGroupMappings(Long contestId) {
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

    /**
     * 全量替换比赛的组别-机房映射。
     * 校验：
     * - finished/archived 比赛禁止修改
     * - running 比赛禁止删除已有映射（只能新增）
     * - roomIds 中所有 ID 必须存在于 rooms 表
     * - roomIds 必须已被比赛引用（必须在 contestRooms.findByContestId 中）
     *
     * 副作用：清理被删除组别选手的座位分配 + 账号关联。
     */
    @Transactional
    public Contest updateGroupMappings(Long contestId, GroupRoomMappingUpdate data) {
        Contest contest = requireContest(contestId);
        if (List.of("finished", "archiving", "archived").contains(contest.getStatus())) {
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
                throw ApiException.badRequest(
                    "机房 ID " + notReferenced + " 未被本比赛引用，请先在机房管理中加入本比赛");
            }
        }

        // 计算被删除的组别（cleanup 用）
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

        // 全量替换
        groupMappings.deleteByContestId(contestId);
        // 显式 flush + clear — JPQL DELETE 在事务结束前可能未真正落到 DB，
        // 立即 save() 新行会撞 unique 约束（同一事务内 INSERT 顺序竞争）。
        // repository @Modifying(flushAutomatically=true) 在嵌套事务中行为不可靠，手工刷一次保险。
        entityManager.flush();
        entityManager.clear();
        for (GroupRoomMappingItem item : data.getMappings()) {
            for (Long roomId : item.getRoomIds()) {
                GroupRoomMapping gm = new GroupRoomMapping();
                gm.setContestId(contestId);
                gm.setGroupName(item.getGroupName());
                gm.setRoomId(roomId);
                groupMappings.save(gm);
            }
        }

        // 清理被删除组别的选手座位分配 + 账号
        cleanupEmptyGroupMappings(contest, removedGroups);

        contest.setUpdatedAt(LocalDateTime.now());
        return contests.save(contest);
    }

    /**
     * 删除某组别时，清理属于该组别的 source 对应的所有选手的座位分配 + 账号关联。
     */
    private void cleanupEmptyGroupMappings(Contest contest, Set<String> removedGroups) {
        if (removedGroups.isEmpty()) return;
        RegistrationForm form = forms.findById(contest.getFormId()).orElse(null);
        if (form == null || form.getSourceGroups() == null) return;
        List<String> removedSources = new ArrayList<>();
        for (Map.Entry<String, Object> e : form.getSourceGroups().entrySet()) {
            if (removedGroups.contains(String.valueOf(e.getValue()))) {
                removedSources.add(e.getKey());
            }
        }
        if (removedSources.isEmpty()) return;
        List<Long> regIds = registrations.findIdsByFormIdAndSourceIn(contest.getFormId(), removedSources);
        if (regIds.isEmpty()) return;
        seatAssignments.deleteByContestIdInAndRegistrationIdIn(List.of(contest.getId()), regIds);
        List<ContestAccount> affected = contestAccounts.findByContestIdAndRegistrationIdIn(contest.getId(), regIds);
        for (ContestAccount acc : affected) {
            acc.setSeatAssignmentId(null);
            contestAccounts.save(acc);
        }
    }

    // ─── 共享 helper ──────────────────────────────────────────

    private Contest requireContest(Long contestId) {
        return contests.findById(contestId)
            .orElseThrow(() -> ApiException.notFound("比赛不存在"));
    }

    /** 返回 roomIds 中不存在的 ID 集合 */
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
}
