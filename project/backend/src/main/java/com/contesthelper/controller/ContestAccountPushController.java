package com.contesthelper.controller;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.ContestAccount;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.service.AccountAssembler;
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
    private final AccountAssembler accountAssembler;
    private final ContestAccountService contestAccountService;
    private final PushTaskService pushTaskService;
    private final PushVerifyService pushVerifyService;

    public ContestAccountPushController(
            ContestAccountRepository contestAccounts,
            AccountAssembler accountAssembler,
            ContestAccountService contestAccountService,
            PushTaskService pushTaskService,
            PushVerifyService pushVerifyService) {
        this.contestAccounts = contestAccounts;
        this.accountAssembler = accountAssembler;
        this.contestAccountService = contestAccountService;
        this.pushTaskService = pushTaskService;
        this.pushVerifyService = pushVerifyService;
    }

    // ─── 账号 ────────────────────────────────────────────────

    /** GET /api/contests/{contestId}/accounts */
    @GetMapping("/accounts")
    public List<Map<String, Object>> getContestAccounts(@PathVariable Long contestId) {
        List<ContestAccount> accs = contestAccounts.findByContestIdOrderByIdAsc(contestId);
        return accountAssembler.toAccountMaps(accs);
    }

    /** POST /api/contests/{contestId}/generate-accounts */
    @PostMapping("/generate-accounts")
    public Map<String, Object> generateAccounts(@PathVariable Long contestId,
                                                @RequestBody(required = false) Map<String, Object> body) {
        Integer pwdLen = null;
        if (body != null && body.get("password_length") != null) {
            pwdLen = parsePasswordLength(body.get("password_length"));
        }
        return contestAccountService.generateContestAccounts(contestId, pwdLen);
    }

    /**
     * 解析 password_length，非数字 → 400 而不是 500。
     *
     * <p>原先直接 {@code Integer.parseInt(String.valueOf(...))} 无任何保护：
     * body 传 {@code {"password_length": "abc"}} 或 {@code {"password_length": {}}}
     * 会抛 NumberFormatException 落到 GlobalExceptionHandler 的兜底 handler
     * → HTTP 500。语义上这是客户端传参错误，必须 400 + 可操作提示。
     *
     * <p>注意 JSON 里数字可能被反序列化成 Integer/Long/Double，统一走
     * {@code String.valueOf} 再 parse：Double 会得到 "10.0" 也被拒（不是整数），
     * 语义正确。
     */
    private Integer parsePasswordLength(Object raw) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        String s = String.valueOf(raw).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw ApiException.badRequest(
                    "password_length 必须是整数，收到的是「" + s + "」。省略该字段则使用比赛配置的默认长度");
        }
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

    /**
     * POST /api/contests/{contestId}/cleanup
     *
     * <p>状态守卫在 {@link PushTaskService#startCleanupTask} 内（B2）：只有
     * {@code archiving} 的比赛能启动清理，{@code archived} 幂等返回 started=false，
     * 其余状态一律 400 —— 明确指出当前状态并给出正确操作路径。
     *
     * <p>原先这里无校验，且后台线程无条件 setStatus("archived")，于是这个端点
     * 成为绕过状态机 + 绕过报名表冻结的后门。
     */
    @PostMapping("/cleanup")
    public Map<String, Object> cleanupContest(@PathVariable Long contestId) {
        // Round 7 m4: 返回字段与 getCleanupStatus 对齐（status/deleted/failed/...），
        // 替代之前的 {ok, message} 模式（前端 5 个 tab 都不消费 ok/messsage 字段）
        boolean started = pushTaskService.startCleanupTask(contestId);
        PushTaskService.CleanupTaskStatus task = pushTaskService.getCleanupStatus(contestId);
        Map<String, Object> out = new LinkedHashMap<>();
        // started 必须显式返回：status 字段单独看有歧义 ——
        // 上一次 cleanup 已 completed 时，getCleanupStatus 拿到的仍是那个旧 task，
        // 这次 startCleanupTask 返回 false（没启动新任务），但 status 依然显示
        // 'completed'。调用方（含 E2E）无法区分"刚清理完"和"这次什么都没做"，
        // 会把"没启动"误读成"已清理干净"。
        out.put("started", started);
        out.put("status", task.getStatus());
        out.put("deleted", task.getDeleted());
        out.put("failed", task.getFailed());
        out.put("errors", task.getErrors());
        out.put("started_at", task.getStartedAt());
        out.put("finished_at", task.getFinishedAt());
        // 兼容旧前端：started=true 时把状态置为 'running'，false 时为 'idle'
        if (started && task.getStatus() == null) {
            out.put("status", "running");
        }
        return out;
    }

    // ─── helper ─────────────────────────────────────────────
    // （复杂组装已抽到 AccountAssembler，controller 只剩转发）
}