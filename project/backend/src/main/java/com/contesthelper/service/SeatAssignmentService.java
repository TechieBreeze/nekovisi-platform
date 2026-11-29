package com.contesthelper.service;

import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.contesthelper.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 座位分配服务 — 对应 services/seat_assignment.py。
 * Hamilton 最大余数法加权分配 + 机房内随机/顺序选座。
 */
@Service
public class SeatAssignmentService {

    private final ContestRepository contests;
    private final RegistrationRepository registrations;
    private final RegistrationFormRepository forms;
    private final GroupRoomMappingRepository groupRoomMappings;
    private final ContestRoomRepository contestRooms;
    private final RoomRepository rooms;
    private final SeatRepository seats;
    private final SeatAssignmentRepository seatAssignments;
    private final ContestAccountRepository contestAccounts;

    public SeatAssignmentService(ContestRepository contests,
                                 RegistrationRepository registrations,
                                 RegistrationFormRepository forms,
                                 GroupRoomMappingRepository groupRoomMappings,
                                 ContestRoomRepository contestRooms,
                                 RoomRepository rooms,
                                 SeatRepository seats,
                                 SeatAssignmentRepository seatAssignments,
                                 ContestAccountRepository contestAccounts) {
        this.contests = contests;
        this.registrations = registrations;
        this.forms = forms;
        this.groupRoomMappings = groupRoomMappings;
        this.contestRooms = contestRooms;
        this.rooms = rooms;
        this.seats = seats;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
    }

    /**
     * 按可用座位数加权分配人数到各机房（Hamilton 最大余数法）。
     *
     * @param total          需要分配的总人数
     * @param roomCapacities {room_id: available_seat_count}
     * @return {room_id: allocated_count}，保证 sum(values) == total
     */
    public Map<Long, Integer> weightedDistribute(int total, Map<Long, Integer> roomCapacities) {
        Map<Long, Integer> zeroMap = new LinkedHashMap<>();
        for (Long rid : roomCapacities.keySet()) {
            zeroMap.put(rid, 0);
        }
        if (roomCapacities.isEmpty() || total <= 0) {
            return zeroMap;
        }
        long totalCapacity = 0;
        for (int cap : roomCapacities.values()) {
            totalCapacity += cap;
        }
        if (totalCapacity == 0) {
            return zeroMap;
        }

        // 计算精确配额
        Map<Long, Double> quotas = new LinkedHashMap<>();
        for (Map.Entry<Long, Integer> e : roomCapacities.entrySet()) {
            quotas.put(e.getKey(), (e.getValue() / (double) totalCapacity) * total);
        }

        // 取整数部分
        Map<Long, Integer> allocation = new LinkedHashMap<>();
        int sum = 0;
        for (Map.Entry<Long, Double> e : quotas.entrySet()) {
            int floor = (int) Math.floor(e.getValue());
            allocation.put(e.getKey(), floor);
            sum += floor;
        }

        // 用最大余数法分配剩余名额
        int remainder = total - sum;
        if (remainder > 0) {
            List<Map.Entry<Long, Double>> fractional = new ArrayList<>(quotas.entrySet());
            fractional.sort(Comparator.comparingDouble((Map.Entry<Long, Double> e) -> e.getValue() - Math.floor(e.getValue()))
                    .reversed());
            for (int i = 0; i < remainder && i < fractional.size(); i++) {
                Long rid = fractional.get(i).getKey();
                allocation.put(rid, allocation.get(rid) + 1);
            }
        }
        return allocation;
    }

    /**
     * 统一实现：从报名记录中过滤掉已分配（账号/座位）的记录 — 对应 Python get_unassigned_registrations。
     * AccountGenerator 与 SeatAssignmentService 共用此过滤逻辑，避免重复实现。
     */
    public static List<Registration> filterExcluded(List<Registration> all, Collection<Long> excludedIds) {
        if (all == null || all.isEmpty()) {
            return new ArrayList<>();
        }
        Set<Long> excluded = excludedIds == null ? Set.of() : new HashSet<>(excludedIds);
        List<Registration> result = new ArrayList<>();
        for (Registration r : all) {
            if (!excluded.contains(r.getId())) {
                result.add(r);
            }
        }
        return result;
    }

    /** 获取该比赛关联报名表中尚未分配座位的选手 — 对应 get_unassigned_registrations */
    public List<Registration> getUnassignedRegistrations(Contest contest) {
        return filterExcluded(
                registrations.findByFormIdOrderByIdAsc(contest.getFormId()),
                seatAssignments.findRegistrationIdsByContestId(contest.getId()));
    }

    /** 获取某机房中尚未被该比赛占用的座位 — 对应 get_available_seats */
    public List<Seat> getAvailableSeats(Long contestId, Long roomId) {
        // 已占用的 seat_id
        Set<Long> occupiedIds = new HashSet<>(seatAssignments.findSeatIdsByContestId(contestId));
        // 该机房所有座位
        List<Seat> allSeats = seats.findByRoomIdOrderBySortOrder(roomId);
        List<Seat> result = new ArrayList<>();
        for (Seat s : allSeats) {
            if (s.getSeatNo() != null && s.getSeatNo() > 0 && !occupiedIds.contains(s.getId())) {
                result.add(s);
            }
        }
        result.sort(Comparator.comparing(Seat::getSeatNo).thenComparing(Seat::getId));
        return result;
    }

    /**
     * 执行座位分配 — 对应 assign_seats_for_contest。
     *
     * <p>1. 如果 force_reassign=True 且状态为 preparing，清除所有现有分配
     * <p>2. 获取未分配的选手，按组别分组
     * <p>3. 对每个组别，获取映射的机房和可用座位
     * <p>4. 按容量加权分配人数，机房内随机或顺序选座
     *
     * @param mode "random" 随机选座, "sequential" 按座位顺序分配
     * @return {"assigned_count": int, "errors": list[str]}
     */
    @Transactional
    public Map<String, Object> assignSeatsForContest(Long contestId, boolean forceReassign, String mode) {
        Contest contest = contests.findLockedById(contestId).orElse(null);
        if (contest == null) {
            return result(0, List.of("比赛不存在"));
        }

        if (!List.of("preparing", "running").contains(contest.getStatus())) throw com.contesthelper.exception.ApiException.conflict("当前比赛状态不允许排位");
        if (!List.of("random", "sequential").contains(mode)) throw com.contesthelper.exception.ApiException.badRequest("无效分配方式");

        // force_reassign 只在 preparing 状态允许
        if (forceReassign) {
            if (!"preparing".equals(contest.getStatus())) {
                return result(0, List.of("只有赛前状态可以全量重分配"));
            }

        }

        // 获取报名表信息（用于提取组别字段）
        RegistrationForm form = forms.findById(contest.getFormId()).orElse(null);
        if (form == null) {
            return result(0, List.of("关联的报名表不存在"));
        }
        Map<String, Object> sourceGroups = form.getSourceGroups() == null ? new HashMap<>() : form.getSourceGroups();

        // 获取未分配的选手
        List<Registration> unassigned = forceReassign ? registrations.findByFormIdOrderByIdAsc(contest.getFormId()) : getUnassignedRegistrations(contest);
        if (unassigned.isEmpty() && !forceReassign) {
            return result(0, List.of());
        }

        // 按组别分组
        Map<String, List<Registration>> groups = new LinkedHashMap<>();
        for (Registration reg : unassigned) {
            Object gv = sourceGroups.get(reg.getSource());
            String groupValue = gv == null ? "" : String.valueOf(gv);
            if (groupValue == null || groupValue.isBlank()) {
                groupValue = "__default__";
            }
            groups.computeIfAbsent(groupValue, k -> new ArrayList<>()).add(reg);
        }

        // 获取组别-机房映射
        Map<String, List<Long>> groupRooms = new HashMap<>();
        for (GroupRoomMapping m : groupRoomMappings.findByContestId(contestId)) {
            groupRooms.computeIfAbsent(m.getGroupName(), k -> new ArrayList<>()).add(m.getRoomId());
        }

        List<String> errors = new ArrayList<>();
        int assignedCount = 0;
        List<SeatAssignment> planned = new ArrayList<>();
        Set<Long> reserved = new HashSet<>();

        for (Map.Entry<String, List<Registration>> groupEntry : groups.entrySet()) {
            String groupName = groupEntry.getKey();
            List<Registration> registrations = groupEntry.getValue();

            // 查找该组别映射的机房
            List<Long> roomIds = groupRooms.get(groupName);
            if (roomIds == null || roomIds.isEmpty()) {
                if ("__default__".equals(groupName) && sourceGroups.isEmpty()) {
                    // 没有 source_groups 配置时，使用所有比赛关联的机房
                    roomIds = new ArrayList<>();
                    for (ContestRoom cr : contestRooms.findByContestId(contestId)) {
                        roomIds.add(cr.getRoomId());
                    }
                } else if ("__default__".equals(groupName)) {
                    // 有 source_groups 配置但某些选手的数据源不在配置中
                    errors.add(String.format("有 %d 名选手的数据源未配置组别，无法分配", registrations.size()));
                    continue;
                } else {
                    errors.add(String.format("组别「%s」未配置机房映射，%d 名选手未分配", groupName, registrations.size()));
                    continue;
                }
            }

            // 校验机房可用性：空/无编号/有重号 → 不参与本次分配（用 SeatAvailabilityCalculator 统一规则）
            List<Long> problematicRoomIds = new ArrayList<>();
            for (Long roomId : roomIds) {
                com.contesthelper.model.Room room = rooms.findById(roomId).orElse(null);
                if (room == null) {
                    problematicRoomIds.add(roomId);
                    errors.add(String.format("机房 #%d 不存在", roomId));
                    continue;
                }
                List<Seat> roomSeats = seats.findByRoomIdOrderBySortOrder(roomId);
                SeatAvailabilityCalculator.AvailabilityResult av =
                    SeatAvailabilityCalculator.compute(roomSeats);
                if (!av.assignable) {
                    problematicRoomIds.add(roomId);
                    String reason = switch (av.assignableIssue) {
                        case "empty" -> String.format("机房「%s」没有座位，无法用于比赛座位分配", room.getName());
                        case "no_numbers" -> String.format("机房「%s」有座位但均未编号，无法用于比赛座位分配", room.getName());
                        case "duplicate_numbers" -> String.format("机房「%s」存在重复座位编号，无法用于比赛座位分配", room.getName());
                        default -> String.format("机房「%s」不可用于比赛座位分配", room.getName());
                    };
                    errors.add(reason);
                }
            }
            // 剔除有问题机房后再分配
            if (!problematicRoomIds.isEmpty()) {
                roomIds = new ArrayList<>(roomIds);
                roomIds.removeAll(problematicRoomIds);
            }

            if (roomIds.isEmpty()) {
                errors.add(String.format("组别「%s」没有可用机房，%d 名选手未分配", groupName, registrations.size()));
                continue;
            }

            // 获取各机房可用座位数
            Map<Long, Integer> roomCapacities = new LinkedHashMap<>();
            Map<Long, List<Seat>> roomAvailableSeats = new HashMap<>();
            for (Long roomId : roomIds) {
                List<Seat> available = forceReassign
                        ? seats.findByRoomIdOrderBySortOrder(roomId).stream()
                                .filter(s -> s.getSeatNo() != null && s.getSeatNo() > 0)
                                .sorted(Comparator.comparing(Seat::getSeatNo).thenComparing(Seat::getId))
                                .toList()
                        : getAvailableSeats(contestId, roomId);
                available = available.stream().filter(s -> !reserved.contains(s.getId())).toList();
                roomCapacities.put(roomId, available.size());
                roomAvailableSeats.put(roomId, available);
            }

            int totalAvailable = 0;
            for (int cap : roomCapacities.values()) {
                totalAvailable += cap;
            }
            int need = registrations.size();

            if (totalAvailable < need) {
                int shortage = need - totalAvailable;
                errors.add(String.format("座位不足：「%s」组还需 %d 个座位。请为该组别追加机房后重试。", groupName, shortage));
                // 分配能分配的部分
                need = totalAvailable;
                if (need == 0) {
                    continue;
                }
            }

            // Hamilton 加权分配
            Map<Long, Integer> allocation = weightedDistribute(need, roomCapacities);

            // 选手顺序
            List<Registration> toAssign = new ArrayList<>(registrations.subList(0, need));
            if ("random".equals(mode)) {
                Collections.shuffle(toAssign);
            }

            int idx = 0;
            for (Map.Entry<Long, Integer> allocEntry : allocation.entrySet()) {
                int count = allocEntry.getValue();
                if (count == 0) {
                    continue;
                }
                List<Seat> availableSeats = roomAvailableSeats.get(allocEntry.getKey());
                // 选座方式
                List<Seat> selectedSeats;
                if ("sequential".equals(mode)) {
                    selectedSeats = availableSeats.subList(0, Math.min(count, availableSeats.size()));
                } else {
                    selectedSeats = randomSample(availableSeats, Math.min(count, availableSeats.size()));
                }

                for (Seat seat : selectedSeats) {
                    if (idx >= toAssign.size()) {
                        break;
                    }
                    Registration reg = toAssign.get(idx);
                    SeatAssignment assignment = SeatAssignment.builder()
                            .contestId(contestId)
                            .registrationId(reg.getId())
                            .seatId(seat.getId())
                            .createdAt(LocalDateTime.now())
                            .build();
                    planned.add(assignment);
                    reserved.add(seat.getId());
                    idx++;
                    assignedCount++;
                }
            }
        }

        // A failed full plan must leave the old seating untouched.
        if (forceReassign && !errors.isEmpty()) return result(0, errors);
        if (forceReassign) {
            contestAccounts.clearSeatAssignmentIds(contestId);
            seatAssignments.deleteByContestId(contestId);
            seatAssignments.flush();
        }
        for (SeatAssignment assignment : planned) seatAssignments.save(assignment);

        // 重新关联已有账号的 seat_assignment_id（通过 registration_id 匹配）
        // Relink every push status; pushed/failed accounts retain the same credentials.
        List<ContestAccount> existingAccounts =
                contestAccounts.findByContestId(contestId);
        if (!existingAccounts.isEmpty()) {
            Set<Long> regIds = existingAccounts.stream()
                .map(ContestAccount::getRegistrationId)
                .collect(Collectors.toSet());
            // 只查需要的 registration_ids
            Map<Long, Long> regToAssignment = new HashMap<>();
            for (SeatAssignment a : seatAssignments.findByContestIdAndRegistrationIdIn(contestId, regIds)) {
                regToAssignment.put(a.getRegistrationId(), a.getId());
            }
            for (ContestAccount acc : existingAccounts) {
                Long newSaId = regToAssignment.get(acc.getRegistrationId());
                if (newSaId != null) {
                    acc.setSeatAssignmentId(newSaId);
                    contestAccounts.save(acc);
                }
            }
        }

        return result(assignedCount, errors);
    }

    /** 无放回随机取样（对应 random.sample） */
    private List<Seat> randomSample(List<Seat> source, int k) {
        List<Seat> copy = new ArrayList<>(source);
        Collections.shuffle(copy);
        return copy.subList(0, Math.min(k, copy.size()));
    }

    private Map<String, Object> result(int assignedCount, List<String> errors) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("assigned_count", assignedCount);
        m.put("errors", errors);
        return m;
    }
}
