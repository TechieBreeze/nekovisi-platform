package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRepository;
import lombok.Getter;
import lombok.Setter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 推送任务后台管理 — 对应 services/push_task.py。
 * 用后台线程执行推送/归档清理，前端轮询状态。
 *
 * <p>推送与清理的具体 OJ 操作委托给 {@link ContestPushService}（对应 contest_push.py 的 Java 移植）；
 * 本类的任务调度逻辑（线程管理、进度回调、状态跟踪）是 OJ 无关的。
 */
@Service
public class PushTaskService {

    private static final DateTimeFormatter ISO_LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSS");

    /** 推送任务状态 — 对应 PushTaskStatus（idle / running / completed / failed） */
    @Getter
    @Setter
    public static class PushTaskStatus {
        private Long contestId;
        private String accountType;
        private String status = "idle";
        private int total;
        private int success;
        private int failed;
        private List<String> errors = new ArrayList<>();
        private String startedAt;
        private String finishedAt;
    }

    /** 归档清理任务状态 — 对应 CleanupTaskStatus（idle / running / completed / failed） */
    @Getter
    @Setter
    public static class CleanupTaskStatus {
        private Long contestId;
        private String status = "idle";
        private int deleted;
        private int failed;
        private List<String> errors = new ArrayList<>();
        private String startedAt;
        private String finishedAt;
    }

    // 全局任务状态存储
    private final Map<String, PushTaskStatus> tasks = new ConcurrentHashMap<>();
    private final Map<Long, CleanupTaskStatus> cleanupTasks = new ConcurrentHashMap<>();

    private final ContestPushService contestPushService;
    private final ContestRepository contests;
    private final ContestAccountRepository contestAccounts;
    private final TransactionTemplate transactionTemplate;

    public PushTaskService(ContestPushService contestPushService,
                           ContestRepository contests,
                           ContestAccountRepository contestAccounts,
                           PlatformTransactionManager txManager) {
        this.contestPushService = contestPushService;
        this.contests = contests;
        this.contestAccounts = contestAccounts;
        this.transactionTemplate = new TransactionTemplate(txManager);
    }

    // ==================== 推送任务 ====================

    private String taskKey(Long contestId, String accountType) {
        return contestId + ":" + accountType;
    }

    /** 获取推送任务状态（不存在则创建 idle 任务）— 对应 get_push_status */
    public PushTaskStatus getPushStatus(Long contestId, String accountType) {
        String key = taskKey(contestId, accountType);
        return tasks.computeIfAbsent(key, k -> {
            PushTaskStatus t = new PushTaskStatus();
            t.setContestId(contestId);
            t.setAccountType(accountType);
            return t;
        });
    }

    /** 启动后台推送任务。如果已在运行则返回 False — 对应 start_push_task */
    public boolean startPushTask(Long contestId, String accountType, boolean force) {
        String key = taskKey(contestId, accountType);
        synchronized (tasks) {
            PushTaskStatus existing = tasks.get(key);
            if (existing != null && "running".equals(existing.getStatus())) {
                return false; // 已在运行
            }
            PushTaskStatus task = new PushTaskStatus();
            task.setContestId(contestId);
            task.setAccountType(accountType);
            task.setStatus("running");
            task.setStartedAt(nowIso());
            tasks.put(key, task);
        }

        // 在后台线程执行
        Thread thread = new Thread(() -> runPush(contestId, accountType, key, force),
                "contest-push-" + contestId + "-" + accountType);
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    /** 后台线程执行推送 — 对应 _run_push */
    private void runPush(Long contestId, String accountType, String key, boolean force) {
        try {
            Map<String, Object> result;
            if ("all".equals(accountType)) {
                // 推送正赛 + 热身赛，累加进度
                Contest contest = contests.findById(contestId).orElse(null);
                Map<String, Object> combined = new LinkedHashMap<>();
                combined.put("success", 0);
                combined.put("failed", 0);
                combined.put("errors", new ArrayList<String>());

                // 预计算总数
                long totalPending = contestAccounts.countByContestIdAndPushStatusIn(
                        contestId, List.of("pending", "failed", "pushing"));
                synchronized (tasks) {
                    PushTaskStatus task = tasks.get(key);
                    if (task != null) {
                        task.setTotal((int) totalPending);
                    }
                }

                // 正赛
                try {
                    Map<String, Object> r = contestPushService.pushContestToDomjudge(contestId, "contest", force,
                            (success, failed, total, errors) ->
                                    updateCombinedProgress(key, combined, totalPending, success, failed, errors));
                    combined.put("success", (Integer) combined.get("success") + toInt(r.get("success")));
                    combined.put("failed", (Integer) combined.get("failed") + toInt(r.get("failed")));
                    addAllErrors(combined, r.get("errors"));
                } catch (Exception e) {
                    addError(combined, "正赛推送异常: " + truncate(e.getMessage(), 100));
                }

                // 热身赛（仅当配置了 oj_warmup_id）
                if (contest != null && contest.getOjWarmupId() != null && !contest.getOjWarmupId().isBlank()) {
                    try {
                        Map<String, Object> r = contestPushService.pushContestToDomjudge(contestId, "warmup", force,
                                (success, failed, total, errors) ->
                                        updateCombinedProgress(key, combined, totalPending, success, failed, errors));
                        combined.put("success", (Integer) combined.get("success") + toInt(r.get("success")));
                        combined.put("failed", (Integer) combined.get("failed") + toInt(r.get("failed")));
                        addAllErrors(combined, r.get("errors"));
                    } catch (Exception e) {
                        addError(combined, "热身赛推送异常: " + truncate(e.getMessage(), 100));
                    }
                } else {
                    // 热身赛未同步（无 oj_warmup_id），告知用户并把未推送的 warmup 计入失败
                    long warmupPending = contestAccounts.countByContestIdAndPushStatusInAndAccountType(
                            contestId, List.of("pending", "failed"), "warmup");
                    if (warmupPending > 0) {
                        addError(combined,
                                "热身赛未同步到 DOMjudge（oj_warmup_id 为空），" + warmupPending + " 个 warmup 账号被跳过。"
                                        + "请在比赛概览中先同步热身赛，再推送。");
                        combined.put("failed", (Integer) combined.get("failed") + (int) warmupPending);
                        updateCombinedProgress(key, combined, totalPending,
                                (Integer) combined.get("success"),
                                (Integer) combined.get("failed"),
                                (List<String>) combined.get("errors"));
                    }
                }
                result = combined;
            } else {
                result = contestPushService.pushContestToDomjudge(contestId, accountType, force,
                        (success, failed, total, errors) -> {
                            synchronized (tasks) {
                                PushTaskStatus task = tasks.get(key);
                                if (task != null) {
                                    task.setSuccess(success);
                                    task.setFailed(failed);
                                    task.setTotal(total);
                                    task.setErrors(lastN(errors, 10)); // 只保留最近10条
                                }
                            }
                        });
            }

            synchronized (tasks) {
                PushTaskStatus task = tasks.get(key);
                if (task != null) {
                    task.setStatus("completed");
                    task.setSuccess(toInt(result.get("success")));
                    task.setFailed(toInt(result.get("failed")));
                    task.setErrors(castErrors(result.get("errors")));
                    task.setTotal(task.getSuccess() + task.getFailed());
                    task.setFinishedAt(nowIso());
                }
            }
        } catch (Exception e) {
            failPush(key, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** "all" 模式下的合并进度回调（对应 combined_progress_cb） */
    private void updateCombinedProgress(String key, Map<String, Object> combined, long totalPending,
                                        int success, int failed, List<String> errors) {
        synchronized (tasks) {
            PushTaskStatus task = tasks.get(key);
            if (task != null) {
                // 已完成的子推送（combined）作为偏移量，叠加当前子推送的进度
                task.setSuccess((Integer) combined.get("success") + success);
                task.setFailed((Integer) combined.get("failed") + failed);
                task.setTotal((int) totalPending);
                task.setErrors(lastN(errors, 10)); // 只保留最近10条
            }
        }
    }

    private void failPush(String key, String message) {
        synchronized (tasks) {
            PushTaskStatus task = tasks.get(key);
            if (task != null) {
                task.setStatus("failed");
                task.setErrors(List.of(message));
                task.setFinishedAt(nowIso());
            }
        }
    }

    // ==================== 归档清理任务 ====================

    /** 获取归档清理任务状态（不存在则创建 idle 任务）— 对应 get_cleanup_status */
    public CleanupTaskStatus getCleanupStatus(Long contestId) {
        return cleanupTasks.computeIfAbsent(contestId, id -> {
            CleanupTaskStatus t = new CleanupTaskStatus();
            t.setContestId(id);
            return t;
        });
    }

    /** 启动后台归档清理任务。如果已在运行则返回 False — 对应 start_cleanup_task */
    public boolean startCleanupTask(Long contestId) {
        synchronized (cleanupTasks) {
            CleanupTaskStatus existing = cleanupTasks.get(contestId);
            if (existing != null && "running".equals(existing.getStatus())) {
                return false;
            }
            CleanupTaskStatus task = new CleanupTaskStatus();
            task.setContestId(contestId);
            task.setStatus("running");
            task.setStartedAt(nowIso());
            cleanupTasks.put(contestId, task);
        }

        Thread thread = new Thread(() -> runCleanup(contestId), "contest-cleanup-" + contestId);
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    /** 后台线程执行归档清理 — 对应 _run_cleanup */
    private void runCleanup(Long contestId) {
        try {
            Map<String, Object> result = contestPushService.cleanupContestEntities(contestId);

            // 清理完成，将比赛状态改为 archived
            transactionTemplate.executeWithoutResult(status -> {
                contests.findById(contestId).ifPresent(c -> {
                    c.setStatus("archived");
                    c.setUpdatedAt(LocalDateTime.now());
                });
            });

            synchronized (cleanupTasks) {
                CleanupTaskStatus task = cleanupTasks.get(contestId);
                if (task != null) {
                    task.setStatus("completed");
                    task.setDeleted(toInt(result.get("deleted")));
                    task.setFailed(toInt(result.get("failed")));
                    task.setErrors(castErrors(result.get("errors")));
                    task.setFinishedAt(nowIso());
                }
            }
        } catch (Exception e) {
            // 清理失败，回退状态为 finished
            try {
                transactionTemplate.executeWithoutResult(status -> {
                    contests.findById(contestId).ifPresent(c -> {
                        if ("archiving".equals(c.getStatus())) {
                            c.setStatus("finished");
                            c.setUpdatedAt(LocalDateTime.now());
                        }
                    });
                });
            } catch (Exception ignore) {
                // 回退失败忽略
            }
            failCleanup(contestId, e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    private void failCleanup(Long contestId, String message) {
        synchronized (cleanupTasks) {
            CleanupTaskStatus task = cleanupTasks.get(contestId);
            if (task != null) {
                task.setStatus("failed");
                task.setErrors(List.of(message));
                task.setFinishedAt(nowIso());
            }
        }
    }

    // ==================== 工具 ====================

    private String nowIso() {
        return OffsetDateTime.now(ZoneOffset.UTC).format(ISO_LOCAL);
    }

    @SuppressWarnings("unchecked")
    private List<String> castErrors(Object o) {
        if (o instanceof List<?> list) {
            List<String> out = new ArrayList<>();
            for (Object item : list) {
                out.add(item == null ? "" : String.valueOf(item));
            }
            return out;
        }
        return new ArrayList<>();
    }

    /** 只保留最后 N 条错误（对应 errors[-10:]） */
    private List<String> lastN(List<String> errors, int n) {
        if (errors == null) {
            return new ArrayList<>();
        }
        return errors.size() <= n ? new ArrayList<>(errors)
                : new ArrayList<>(errors.subList(errors.size() - n, errors.size()));
    }

    private int toInt(Object o) {
        if (o instanceof Number n) {
            return n.intValue();
        }
        if (o != null) {
            try {
                return Integer.parseInt(String.valueOf(o));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    @SuppressWarnings("unchecked")
    private void addAllErrors(Map<String, Object> combined, Object errors) {
        if (errors instanceof List<?> list) {
            ((List<String>) combined.get("errors")).addAll(castErrors(list));
        }
    }

    private void addError(Map<String, Object> combined, String message) {
        @SuppressWarnings("unchecked")
        List<String> errors = (List<String>) combined.get("errors");
        errors.add(message);
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
