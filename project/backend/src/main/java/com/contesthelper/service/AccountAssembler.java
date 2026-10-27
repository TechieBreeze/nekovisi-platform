package com.contesthelper.service;

import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.Registration;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.model.SeatAssignment;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 比赛账号响应组装器（替代 ContestAccountPushController.toAccountMap 静态方法）。
 *
 * Round 6 重构原因：
 * - M3 评审：原 static 方法需传 5 个 repo 参数，调用方难单测，且嵌套 3 层 findById 是 N+1（50 账号 → 150 query）
 * - 本类批量查 seats/rooms/registrations 后组装，与 Round 5 getSeatAssignments N+1 修复保持一致
 */
@Service
public class AccountAssembler {

    private final ContestAccountRepository contestAccounts;
    private final SeatAssignmentRepository seatAssignments;
    private final SeatRepository seats;
    private final RoomRepository rooms;
    private final RegistrationRepository registrations;

    public AccountAssembler(ContestAccountRepository contestAccounts,
                            SeatAssignmentRepository seatAssignments,
                            SeatRepository seats,
                            RoomRepository rooms,
                            RegistrationRepository registrations) {
        this.contestAccounts = contestAccounts;
        this.seatAssignments = seatAssignments;
        this.seats = seats;
        this.rooms = rooms;
        this.registrations = registrations;
    }

    /** 计算机房列表端点全量响应（含 seat_label/room_name/registration_data） */
    public List<Map<String, Object>> toAccountMaps(List<ContestAccount> accs) {
        if (accs.isEmpty()) return List.of();
        // 收集所有依赖 id，一次批量查
        Set<Long> saIds = accs.stream()
            .map(ContestAccount::getSeatAssignmentId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());
        Map<Long, SeatAssignment> saMap = saIds.isEmpty() ? Map.of()
            : seatAssignments.findAllById(saIds).stream()
                .collect(Collectors.toMap(SeatAssignment::getId, sa -> sa));

        Set<Long> seatIds = saMap.values().stream()
            .map(SeatAssignment::getSeatId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());
        Map<Long, Seat> seatMap = seatIds.isEmpty() ? Map.of()
            : seats.findAllById(seatIds).stream()
                .collect(Collectors.toMap(Seat::getId, s -> s));

        Set<Long> roomIds = seatMap.values().stream()
            .map(Seat::getRoomId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());
        Map<Long, Room> roomMap = roomIds.isEmpty() ? Map.of()
            : rooms.findAllById(roomIds).stream()
                .collect(Collectors.toMap(Room::getId, r -> r));

        Set<Long> regIds = accs.stream()
            .map(ContestAccount::getRegistrationId)
            .filter(id -> id != null)
            .collect(Collectors.toSet());
        Map<Long, Registration> regMap = regIds.isEmpty() ? Map.of()
            : registrations.findAllById(regIds).stream()
                .collect(Collectors.toMap(Registration::getId, r -> r));

        List<Map<String, Object>> out = new ArrayList<>(accs.size());
        for (ContestAccount acc : accs) {
            out.add(toMap(acc, saMap, seatMap, roomMap, regMap));
        }
        return out;
    }

    /** 单账号组装（用于单测和未来可能的单条端点） */
    public Map<String, Object> toMap(ContestAccount acc) {
        // 单条路径仍走 findById（单次不构成 N+1）
        SeatAssignment sa = acc.getSeatAssignmentId() != null
            ? seatAssignments.findById(acc.getSeatAssignmentId()).orElse(null) : null;
        Seat seat = sa != null && sa.getSeatId() != null
            ? seats.findById(sa.getSeatId()).orElse(null) : null;
        Room room = seat != null
            ? rooms.findById(seat.getRoomId()).orElse(null) : null;
        Registration reg = acc.getRegistrationId() != null
            ? registrations.findById(acc.getRegistrationId()).orElse(null) : null;

        return toMap(acc,
            sa != null ? Map.of(sa.getId(), sa) : Map.of(),
            seat != null ? Map.of(seat.getId(), seat) : Map.of(),
            room != null ? Map.of(room.getId(), room) : Map.of(),
            reg != null ? Map.of(reg.getId(), reg) : Map.of());
    }

    private Map<String, Object> toMap(ContestAccount acc,
                                      Map<Long, SeatAssignment> saMap,
                                      Map<Long, Seat> seatMap,
                                      Map<Long, Room> roomMap,
                                      Map<Long, Registration> regMap) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", acc.getId());
        m.put("account_type", acc.getAccountType());
        m.put("username", acc.getUsername());
        m.put("password", acc.getPassword());
        m.put("display_name", acc.getDisplayName());

        SeatAssignment sa = acc.getSeatAssignmentId() != null
            ? saMap.get(acc.getSeatAssignmentId()) : null;
        Seat seat = sa != null && sa.getSeatId() != null
            ? seatMap.get(sa.getSeatId()) : null;
        Room room = seat != null ? roomMap.get(seat.getRoomId()) : null;

        m.put("seat_label", seat != null ? (seat.getSeatNo() != null ? seat.getSeatNo().toString() : seat.getLabel()) : null);
        m.put("seat_no", seat != null ? seat.getSeatNo() : null);
        m.put("seat_coordinate", seat != null ? seat.getLabel() : null);
        m.put("room_name", room != null ? room.getName() : null);

        Map<String, Object> regData = new LinkedHashMap<>();
        if (acc.getRegistrationId() != null) {
            Registration reg = regMap.get(acc.getRegistrationId());
            if (reg != null && reg.getData() != null) {
                regData = new LinkedHashMap<>(reg.getData());
            }
        }
        m.put("registration_data", regData);

        m.put("push_status", acc.getPushStatus());
        m.put("push_error", acc.getPushError());
        m.put("pushed_at", acc.getPushedAt());
        return m;
    }
}