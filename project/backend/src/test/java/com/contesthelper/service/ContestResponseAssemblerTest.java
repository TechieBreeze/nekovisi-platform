package com.contesthelper.service;

import com.contesthelper.dto.ContestResponse;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestRoom;
import com.contesthelper.model.GroupRoomMapping;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRoomRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ContestResponseAssembler 单测 — Round 7 m1 回归保护。
 *
 * buildContestResponse 之前在 ContestsController 私有 22 行聚合查询逻辑，
 * 抽出后单测覆盖 group_mappings/3 个 count/form_name 5 个聚合字段。
 */
class ContestResponseAssemblerTest {

    private ContestRoomRepository contestRooms;
    private GroupRoomMappingRepository groupMappings;
    private RegistrationRepository registrations;
    private RegistrationFormRepository forms;
    private SeatAssignmentRepository seatAssignments;
    private ContestAccountRepository contestAccounts;

    private ContestResponseAssembler assembler;

    @BeforeEach
    void setUp() {
        contestRooms = mock(ContestRoomRepository.class);
        groupMappings = mock(GroupRoomMappingRepository.class);
        registrations = mock(RegistrationRepository.class);
        forms = mock(RegistrationFormRepository.class);
        seatAssignments = mock(SeatAssignmentRepository.class);
        contestAccounts = mock(ContestAccountRepository.class);
        assembler = new ContestResponseAssembler(
            contestRooms, groupMappings, registrations, forms, seatAssignments, contestAccounts);
    }

    private Contest newContest(Long id, Long formId) {
        Contest c = new Contest();
        c.setId(id);
        c.setName("赛" + id);
        c.setPrefix("T" + id);
        c.setStatus("preparing");
        c.setFormId(formId);
        return c;
    }

    @Test
    void assemblePopulatesRoomIds() {
        Contest c = newContest(1L, 7L);
        ContestRoom cr1 = new ContestRoom(); cr1.setRoomId(10L);
        ContestRoom cr2 = new ContestRoom(); cr2.setRoomId(11L);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of(cr1, cr2));
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(registrations.countByFormId(7L)).thenReturn(0L);
        when(seatAssignments.findByContestId(1L)).thenReturn(List.of());
        when(contestAccounts.findByContestId(1L)).thenReturn(List.of());
        when(forms.findById(7L)).thenReturn(Optional.empty());

        ContestResponse r = assembler.assemble(c);
        assertEquals(List.of(10L, 11L), r.getRoomIds());
    }

    @Test
    void assembleAggregatesGroupMappingsByGroupName() {
        Contest c = newContest(1L, 7L);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of());
        GroupRoomMapping gm1 = new GroupRoomMapping(); gm1.setGroupName("g1"); gm1.setRoomId(10L);
        GroupRoomMapping gm2 = new GroupRoomMapping(); gm2.setGroupName("g1"); gm2.setRoomId(11L);
        GroupRoomMapping gm3 = new GroupRoomMapping(); gm3.setGroupName("g2"); gm3.setRoomId(20L);
        when(groupMappings.findByContestId(1L)).thenReturn(List.of(gm1, gm2, gm3));
        when(registrations.countByFormId(7L)).thenReturn(0L);
        when(seatAssignments.findByContestId(1L)).thenReturn(List.of());
        when(contestAccounts.findByContestId(1L)).thenReturn(List.of());
        when(forms.findById(7L)).thenReturn(Optional.empty());

        ContestResponse r = assembler.assemble(c);
        assertEquals(2, r.getGroupMappings().size());
        assertEquals("g1", r.getGroupMappings().get(0).get("group_name"));
        assertEquals(List.of(10L, 11L), r.getGroupMappings().get(0).get("room_ids"));
        assertEquals("g2", r.getGroupMappings().get(1).get("group_name"));
    }

    @Test
    void assemblePopulatesThreeCounts() {
        Contest c = newContest(1L, 7L);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of());
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(registrations.countByFormId(7L)).thenReturn(52L);
        when(seatAssignments.findByContestId(1L)).thenReturn(new ArrayList<>());
        when(contestAccounts.findByContestId(1L)).thenReturn(new ArrayList<>());
        when(forms.findById(7L)).thenReturn(Optional.empty());

        ContestResponse r = assembler.assemble(c);
        assertEquals(52L, r.getRegistrationCount());
        assertEquals(0L, r.getAssignedCount());
        assertEquals(0L, r.getAccountCount());
    }

    @Test
    void assemblePopulatesFormName() {
        Contest c = newContest(1L, 7L);
        RegistrationForm f = new RegistrationForm();
        f.setId(7L);
        f.setName("2025金马五校");
        when(contestRooms.findByContestId(1L)).thenReturn(List.of());
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(registrations.countByFormId(7L)).thenReturn(0L);
        when(seatAssignments.findByContestId(1L)).thenReturn(List.of());
        when(contestAccounts.findByContestId(1L)).thenReturn(List.of());
        when(forms.findById(7L)).thenReturn(Optional.of(f));

        ContestResponse r = assembler.assemble(c);
        assertEquals("2025金马五校", r.getFormName());
    }

    @Test
    void assembleWithNullFormIdHandlesGracefully() {
        Contest c = newContest(1L, null);
        when(contestRooms.findByContestId(1L)).thenReturn(List.of());
        when(groupMappings.findByContestId(1L)).thenReturn(List.of());
        when(seatAssignments.findByContestId(1L)).thenReturn(List.of());
        when(contestAccounts.findByContestId(1L)).thenReturn(List.of());
        // formId=null → registrations.countByFormId 不调（避免 NPE）
        // forms.findById 不调
        ContestResponse r = assembler.assemble(c);
        assertEquals(0L, r.getRegistrationCount());
        assertNull(r.getFormName());
        verify(registrations, never()).countByFormId(any());
        verify(forms, never()).findById(any());
    }
}