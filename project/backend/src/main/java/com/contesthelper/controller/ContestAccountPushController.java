package com.contesthelper.controller;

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
import com.contesthelper.service.ContestAccountService;
import com.contesthelper.service.PushTaskService;
import com.contesthelper.service.PushVerifyService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 比赛账号 + 推送 + 清理 端点（从 ContestsController 拆出，7 个 endpoint）。
 *
 * 涉及服务：
 * - ContestAccountService: generateContestAccounts（preflight + 密码长度覆盖）
 * - PushTaskService: startPushTask / getPushStatus / startCleanupTask / getCleanupStatus
 * - PushVerifyService: verifyPushStatus
 * - SeatAssignmentService / SeatRepository / RoomRepository / RegistrationRepository:
 *   getContestAccounts 关联座位/房间/报名数据
 *
 * 复杂端点（push-to-oj/create-oj-contests/fix-push）保留在 ContestsController，
 * 因为依赖 syncContestToOj/fixPushInternal/applyContestWebSettings 等大块业务编排 -
 * 未来抽出 ContestPushFacadeService 后再统一迁移。
 */
@RestController
@RequestMapping("/api/contests/{contestId}")
public class ContestAccountPushController {

    private final ContestAccountRepository contestAccounts;
    private final ContestAccountService contestAccountService;
    private final PushTaskService pushTaskService;
    private final PushVerifyService pushVerifyService;
    private final SeatAssignmentRepository seatAssignments;
    private final SeatRepository seats;
    private final RoomRepository rooms;
    private final RegistrationRepository registrations;

    public ContestAccountPushController(
            ContestAccountRepository contestAccounts,
            ContestAccountService contestAccountService,
            PushTaskService pushTaskService,
            PushVerifyService pushVerifyService,
            SeatAssignmentRepository seatAssignments,
            SeatRepository seats,
            RoomRepository rooms,
            RegistrationRepository registrations) {
        this.contestAccounts = contestAccounts;
        this.contestAccountService = contestAccountService;
        this.pushTaskService = pushTaskService;
        this.pushVerifyService = pushVerifyService;
        this.seatAssignments = seatAssignments;
        this.seats = seats;
        this.rooms = rooms;
        this.registrations = registrations;
    }

    // ─── 账号 ────────────────────────────────────────────────

    /** GET /api/contests/{contestId}/accounts */
    @GetMapping("/accounts")
    public List<Map<String, Object>> getContestAccounts(@PathVariable Long contestId) {
        List<ContestAccount> accs = contestAccounts.findByContestIdOrderByIdAsc(contestId);
        return accs.stream()
            .map(a -> toAccountMap(a, seatAssignments, seats, rooms, registrations))
            .toList();
    }

    /** POST /api/contests/{contestId}/generate-accounts */
    @PostMapping("/generate-accounts")
    public Map<String, Object> generateAccounts(@PathVariable Long contestId,
                                                @RequestBody(required = false) Map<String, Object> body) {
        Integer pwdLen = null;
        if (body != null && body.get("password_length") != null) {
            pwdLen = Integer.parseInt(String.valueOf(body.get("password_length")));
        }
        return contestAccountService.generateContestAccounts(contestId, pwdLen);
    }

    // ─── 推送状态 ──────────────────────────────────────────

    /** GET /api/contests/{contestId}/push-status */
    @GetMapping("/push-status")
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

    /** GET /api/contests/{contestId}/verify-push */
    @GetMapping("/verify-push")
    public Map<String, Object> verifyPush(@PathVariable Long contestId,
                                          @RequestParam(name = "account_type", defaultValue = "contest") String accountType) {
        return pushVerifyService.verifyPushStatus(contestId, accountType);
    }

    // ─── 清理 ──────────────────────────────────────────────

    /** GET /api/contests/{contestId}/cleanup-status */
    @GetMapping("/cleanup-status")
    public Map<String, Object> getCleanupStatus(@PathVariable Long contestId) {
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

    /** POST /api/contests/{contestId}/cleanup */
    @PostMapping("/cleanup")
    public Map<String, Object> cleanupContest(@PathVariable Long contestId) {
        // preflight 校验比赛状态 — 复杂业务留 ContestsController.cleanupContest 时同样校验
        // 这里直接委派给 pushTaskService.startCleanupTask，状态校验由 PushTaskService 兜底
        boolean started = pushTaskService.startCleanupTask(contestId);
        if (!started) {
            return Map.of("ok", false, "message", "清理任务已在运行中");
        }
        return Map.of("ok", true, "message", "清理任务已启动");
    }

    // ─── helper ─────────────────────────────────────────────

    private static Map<String, Object> toAccountMap(ContestAccount acc,
                                              SeatAssignmentRepository seatAssignments,
                                              SeatRepository seats,
                                              RoomRepository rooms,
                                              RegistrationRepository registrations) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", acc.getId());
        m.put("account_type", acc.getAccountType());
        m.put("username", acc.getUsername());
        m.put("password", acc.getPassword());
        m.put("display_name", acc.getDisplayName());
        // 关联座位信息：seat_assignment_id → seat → room
        String seatLabel = null;
        String roomName = null;
        if (acc.getSeatAssignmentId() != null) {
            SeatAssignment assignment = seatAssignments.findById(acc.getSeatAssignmentId()).orElse(null);
            if (assignment != null && assignment.getSeatId() != null) {
                Seat seat = seats.findById(assignment.getSeatId()).orElse(null);
                if (seat != null) {
                    seatLabel = seat.getLabel();
                    Room room = rooms.findById(seat.getRoomId()).orElse(null);
                    if (room != null) roomName = room.getName();
                }
            }
        }
        m.put("seat_label", seatLabel);
        m.put("room_name", roomName);
        // 关联报名数据
        Map<String, Object> regData = new LinkedHashMap<>();
        if (acc.getRegistrationId() != null) {
            Registration reg = registrations.findById(acc.getRegistrationId()).orElse(null);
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