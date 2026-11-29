package com.contesthelper.controller;

import com.contesthelper.dto.RoomCreate;
import com.contesthelper.dto.RoomResponse;
import com.contesthelper.dto.RoomUpdate;
import com.contesthelper.dto.SeatBatchCreate;
import com.contesthelper.dto.SeatResponse;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestRoom;
import com.contesthelper.model.Room;
import com.contesthelper.model.Seat;
import com.contesthelper.model.SeatAssignment;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.ContestRoomRepository;
import com.contesthelper.repository.GroupRoomMappingRepository;
import com.contesthelper.repository.RoomRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import com.contesthelper.repository.SeatRepository;
import jakarta.validation.Valid;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 机房管理路由 — 对应 routers/rooms.py。
 */
@RestController
@RequestMapping("/api/rooms")
public class RoomsController {

    private final RoomRepository rooms;
    private final SeatRepository seats;
    private final ContestRoomRepository contestRooms;
    private final ContestRepository contests;
    private final SeatAssignmentRepository seatAssignments;
    private final GroupRoomMappingRepository groupMappings;

    public RoomsController(RoomRepository rooms, SeatRepository seats,
                           ContestRoomRepository contestRooms, ContestRepository contests,
                           SeatAssignmentRepository seatAssignments) {
        this(rooms, seats, contestRooms, contests, seatAssignments, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public RoomsController(RoomRepository rooms, SeatRepository seats,
                           ContestRoomRepository contestRooms, ContestRepository contests,
                           SeatAssignmentRepository seatAssignments,
                           GroupRoomMappingRepository groupMappings) {
        this.rooms = rooms;
        this.seats = seats;
        this.contestRooms = contestRooms;
        this.contests = contests;
        this.seatAssignments = seatAssignments;
        this.groupMappings = groupMappings;
    }

    // ---------- helpers ----------

    private RoomResponse toResponse(Room room) {
        List<Seat> seatList = seats.findByRoomIdOrderBySortOrder(room.getId());
        List<SeatResponse> sr = new ArrayList<>();
        for (Seat s : seatList) {
            SeatResponse x = new SeatResponse();
            x.setId(s.getId());
            x.setRoomId(s.getRoomId());
            x.setLabel(s.getLabel());
            x.setSortOrder(s.getSortOrder());
            x.setX(s.getX());
            x.setY(s.getY());
            x.setSeatNo(s.getSeatNo());
            sr.add(x);
        }
        return RoomResponse.fromSeatSelections(room.getId(), room.getName(), sr.size(),
                sr, room.getCreatedAt(), room.getUpdatedAt());
    }

    /** 规则生成座位号列表，自动补零 — 对应 generate_seat_labels */
    public static List<String> generateSeatLabels(String prefix, int start, int end) {
        if (end < start) {
            throw new IllegalArgumentException("结束编号不能小于起始编号");
        }
        int count = end - start + 1;
        if (count > 500) {
            throw new IllegalArgumentException("单次最多生成 500 个座位");
        }
        int width = String.valueOf(end).length();
        List<String> labels = new ArrayList<>();
        for (int i = start; i <= end; i++) {
            labels.add(prefix + String.format("%0" + width + "d", i));
        }
        return labels;
    }

    private List<String> resolveLabels(SeatBatchCreate data) {
        if ("rule".equals(data.getMode())) {
            if (data.getPrefix() == null || data.getStart() == null || data.getEnd() == null) {
                throw ApiException.badRequest("规则模式需要 prefix, start, end");
            }
            try {
                return generateSeatLabels(data.getPrefix(), data.getStart(), data.getEnd());
            } catch (IllegalArgumentException e) {
                throw ApiException.badRequest(e.getMessage());
            }
        } else {
            if (data.getLabels() == null || data.getLabels().isEmpty()) {
                throw ApiException.badRequest("手动模式需要 labels 列表");
            }
            return data.getLabels();
        }
    }

    // ---------- 机房 CRUD ----------

    @GetMapping("/")
    public List<RoomResponse> listRooms() {
        List<Room> all = rooms.findAllByOrderByIdAsc();
        List<RoomResponse> out = new ArrayList<>();
        for (Room r : all) {
            out.add(toResponse(r));
        }
        return out;
    }

    @PostMapping("/")
    @Transactional
    public RoomResponse createRoom(@Valid @RequestBody RoomCreate data) {
        if (rooms.findByName(data.getName()).isPresent()) {
            throw ApiException.conflict("机房名称「" + data.getName() + "」已存在");
        }
        Room room = new Room();
        room.setName(data.getName());
        room.setCreatedAt(LocalDateTime.now());
        room.setUpdatedAt(LocalDateTime.now());
        room = rooms.save(room);
        return toResponse(room);
    }

    @PutMapping("/{roomId}")
    @Transactional
    public RoomResponse updateRoom(@PathVariable Long roomId, @Valid @RequestBody RoomUpdate data) {
        Room room = rooms.findById(roomId)
                .orElseThrow(() -> ApiException.notFound("机房不存在"));
        if (rooms.findByName(data.getName()).filter(r -> !r.getId().equals(roomId)).isPresent()) {
            throw ApiException.conflict("机房名称「" + data.getName() + "」已存在");
        }
        room.setName(data.getName());
        room.setUpdatedAt(LocalDateTime.now());
        room = rooms.save(room);
        return toResponse(room);
    }

    @DeleteMapping("/{roomId}")
    @Transactional
    public Object deleteRoom(@PathVariable Long roomId) {
        Room room = rooms.findById(roomId)
                .orElseThrow(() -> ApiException.notFound("机房不存在"));
        // 检查是否有活跃比赛引用该机房
        List<Contest> activeRefs = contestRooms.findActiveContestsByRoomId(roomId);
        if (!activeRefs.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (Contest c : activeRefs) {
                names.add(c.getName());
            }
            throw ApiException.badRequest("该机房被以下活跃比赛引用，无法删除: " + String.join(", ", names));
        }
        // 同步删除机房下座位以及已归档比赛的历史机房/分组关联，避免孤儿记录残留（W13）
        contestRooms.deleteByRoomId(roomId);
        if (groupMappings != null) {
            groupMappings.deleteByRoomId(roomId);
        }
        seats.deleteByRoomId(roomId);
        rooms.delete(room);
        return java.util.Map.of("ok", true);
    }

    // ---------- 座位管理 ----------

    @PostMapping("/{roomId}/seats")
    @Transactional
    public List<SeatResponse> addSeats(@PathVariable Long roomId, @Valid @RequestBody SeatBatchCreate data) {
        Room room = rooms.findById(roomId)
                .orElseThrow(() -> ApiException.notFound("机房不存在"));
        List<String> labels = resolveLabels(data);

        // 获取当前最大 sort_order 与最大 seat_no（画布编排后的 seat_no 可能大于 sort_order）
        Integer maxOrder = seats.findMaxSortOrder(roomId);
        if (maxOrder == null) {
            maxOrder = 0;
        }
        int maxSeatNo = seats.findByRoomIdOrderBySortOrder(roomId).stream()
                .map(Seat::getSeatNo)
                .filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0);
        int baseSeatNo = Math.max(maxOrder, maxSeatNo);

        Set<String> existing = new HashSet<>(seats.findLabelsByRoomId(roomId));
        List<Seat> newSeats = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            String label = labels.get(i);
            if (existing.contains(label)) {
                throw ApiException.conflict("座位号「" + label + "」在该机房中已存在");
            }
            Seat seat = new Seat();
            seat.setRoomId(roomId);
            seat.setLabel(label);
            applyLegacyCoordinates(seat, label);
            seat.setSeatNo(baseSeatNo + i + 1);
            seat.setSortOrder(maxOrder + i + 1);
            seat.setCreatedAt(LocalDateTime.now());
            newSeats.add(seat);
            existing.add(label);
        }
        newSeats = seats.saveAll(newSeats);
        room.setUpdatedAt(LocalDateTime.now());
        rooms.save(room);
        return toSeatResponses(newSeats);
    }

    @PutMapping("/{roomId}/seats")
    @Transactional
    public List<SeatResponse> replaceSeats(@PathVariable Long roomId, @Valid @RequestBody SeatBatchCreate data) {
        Room room = rooms.findById(roomId)
                .orElseThrow(() -> ApiException.notFound("机房不存在"));
        List<String> labels = resolveLabels(data);
        if (new HashSet<>(labels).size() != labels.size()) {
            throw ApiException.badRequest("座位号列表中存在重复");
        }
        // 清空现有座位
        List<Long> occupiedCandidates = seats.findIdsByRoomId(roomId);
        if (!occupiedCandidates.isEmpty() && seatAssignments.countActiveBySeatIds(occupiedCandidates) > 0) {
            throw ApiException.conflict("机房座位已被比赛分配，不能替换。请先清除分配");
        }
        // Validate every coordinate before replacing the existing layout.
        for (String label : labels) applyLegacyCoordinates(new Seat(), label);
        seats.deleteByRoomId(roomId);
        seats.flush();
        List<Seat> newSeats = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            Seat seat = new Seat();
            seat.setRoomId(roomId);
            seat.setLabel(labels.get(i));
            applyLegacyCoordinates(seat, labels.get(i));
            seat.setSeatNo(i + 1);
            seat.setSortOrder(i + 1);
            seat.setCreatedAt(LocalDateTime.now());
            newSeats.add(seat);
        }
        newSeats = seats.saveAll(newSeats);
        room.setUpdatedAt(LocalDateTime.now());
        rooms.save(room);
        return toSeatResponses(newSeats);
    }

    @DeleteMapping("/{roomId}/seats")
    @Transactional
    public Object clearSeats(@PathVariable Long roomId) {
        Room room = rooms.findById(roomId)
                .orElseThrow(() -> ApiException.notFound("机房不存在"));
        List<Long> seatIds = seats.findIdsByRoomId(roomId);
        if (!seatIds.isEmpty()) {
            long active = seatAssignments.countActiveBySeatIds(seatIds);
            if (active > 0) {
                throw ApiException.conflict("有 " + active + " 条活跃比赛的座位分配引用了这些座位，请先清除分配");
            }
        }
        seats.deleteByRoomId(roomId);
        room.setUpdatedAt(LocalDateTime.now());
        rooms.save(room);
        return java.util.Map.of("ok", true);
    }

    private void applyLegacyCoordinates(Seat seat, String label) {
        if (label == null || !label.matches("[A-Z]{1,3}[1-9][0-9]{0,3}")) {
            throw ApiException.badRequest("旧座位接口仅接受 A1、AA2 形式的坐标，请用画布接口创建其他布局");
        }
        int split = 0, x = 0;
        while (split < label.length() && Character.isLetter(label.charAt(split))) {
            x = x * 26 + label.charAt(split++) - 'A' + 1;
        }
        if (x > 9999) throw ApiException.badRequest("座位横坐标不能超过 9999");
        seat.setX(x);seat.setY(Integer.parseInt(label.substring(split)));
    }

    private List<SeatResponse> toSeatResponses(List<Seat> seatList) {
        List<SeatResponse> out = new ArrayList<>();
        for (Seat s : seatList) {
            SeatResponse x = new SeatResponse();
            x.setId(s.getId());
            x.setRoomId(s.getRoomId());
            // label/sortOrder 已废弃，仅保留为兼容旧客户端
            x.setLabel(s.getLabel());
            x.setSortOrder(s.getSortOrder());
            x.setX(s.getX());
            x.setY(s.getY());
            x.setSeatNo(s.getSeatNo());
            out.add(x);
        }
        return out;
    }
}
