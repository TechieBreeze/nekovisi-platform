package com.contesthelper.service;

import com.contesthelper.dto.ContestResponse;
import com.contesthelper.model.Contest;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRoomRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ContestResponse 聚合字段组装器（替代 ContestsController.buildContestResponse 私有 22 行聚合查询）。
 *
 * Round 7 m1：factory 抽取 + store 聚合字段下沉。
 * 与 SeatAvailabilityCalculator、AccountAssembler 同模式（聚合计算/字段映射独立 service）。
 */
@Service
public class ContestResponseAssembler {

    private final ContestRoomRepository contestRooms;
    private final GroupRoomMappingRepository groupMappings;
    private final RegistrationRepository registrations;
    private final RegistrationFormRepository forms;
    private final SeatAssignmentRepository seatAssignments;
    private final ContestAccountRepository contestAccounts;

    public ContestResponseAssembler(ContestRoomRepository contestRooms,
                                   GroupRoomMappingRepository groupMappings,
                                   RegistrationRepository registrations,
                                   RegistrationFormRepository forms,
                                   SeatAssignmentRepository seatAssignments,
                                   ContestAccountRepository contestAccounts) {
        this.contestRooms = contestRooms;
        this.groupMappings = groupMappings;
        this.registrations = registrations;
        this.forms = forms;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
    }

    /** 完整组装（含原子字段 + 6 个聚合字段） */
    public ContestResponse assemble(Contest contest) {
        ContestResponse r = ContestResponse.fromContest(contest);
        // 聚合字段：room_ids / group_mappings / 3 个 count + form_name
        List<Long> roomIds = new ArrayList<>();
        for (var cr : contestRooms.findByContestId(contest.getId())) {
            roomIds.add(cr.getRoomId());
        }
        r.setRoomIds(roomIds);

        Map<String, List<Long>> mappingsRaw = new LinkedHashMap<>();
        for (var gm : groupMappings.findByContestId(contest.getId())) {
            mappingsRaw.computeIfAbsent(gm.getGroupName(), k -> new ArrayList<>()).add(gm.getRoomId());
        }
        List<Map<String, Object>> groupMappingsOut = new ArrayList<>();
        for (var e : mappingsRaw.entrySet()) {
            Map<String, Object> g = new LinkedHashMap<>();
            g.put("group_name", e.getKey());
            g.put("room_ids", e.getValue());
            groupMappingsOut.add(g);
        }
        r.setGroupMappings(groupMappingsOut);

        r.setRegistrationCount(contest.getFormId() != null
            ? registrations.countByFormId(contest.getFormId()) : 0L);
        r.setAssignedCount((long) seatAssignments.findByContestId(contest.getId()).size());
        var allAccounts = contestAccounts.findByContestId(contest.getId());
        r.setAccountCount((long) allAccounts.size());
        r.setContestAccountCount(allAccounts.stream().filter(a -> "contest".equals(a.getAccountType())).count());
        if (contest.getFormId() != null) {
            forms.findById(contest.getFormId()).ifPresent(form -> r.setFormName(form.getName()));
        }
        return r;
    }
}