package com.contesthelper.controller;

import com.contesthelper.dto.*;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.contesthelper.service.*;
import com.contesthelper.util.*;
import jakarta.servlet.http.HttpServletResponse;
import com.contesthelper.dto.ExportFieldsUpdateRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.util.stream.Collectors;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 比赛管理路由 — 对应 routers/contests.py。
 */
@RestController
@RequestMapping("/api/contests")
public class ContestsController {

    private static final Logger log = LoggerFactory.getLogger(ContestsController.class);

    /**
     * 用于把"落库"包进独立短事务（同步 OJ 的远程 HTTP 必须在事务外）。
     * 模式与 PushTaskService 一致。
     */
    private final TransactionTemplate transactionTemplate;

    private final ContestRepository contests;
    private final RegistrationFormGuard registrationFormGuard;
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
    private final ContestRoomMappingService contestRoomMappingService;
    private final ContestResponseAssembler contestResponseAssembler;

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
                              OjScoreboardFactory ojScoreboardFactory,
                              ContestRoomMappingService contestRoomMappingService,
                              ContestResponseAssembler contestResponseAssembler,
                              RegistrationFormGuard registrationFormGuard,
                              PlatformTransactionManager txManager) {
        this.transactionTemplate = new TransactionTemplate(txManager);
        this.contests = contests;
        this.registrationFormGuard = registrationFormGuard;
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
        this.contestRoomMappingService = contestRoomMappingService;
        this.contestResponseAssembler = contestResponseAssembler;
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

    /** 构建完整比赛响应（含计算字段）— 委派给 ContestResponseAssembler */
    private ContestResponse buildContestResponse(Contest contest) {
        return contestResponseAssembler.assemble(contest);
    }

    // ==================== Contest CRUD ====================

    @GetMapping("/")
    public List<ContestListItemResponse> listContests() {
        List<Contest> all = contests.findAllByOrderByIdDesc();
        // Round 7 m2: 收集所有 form_id → findAllById 批量取 form_name（1 次 SQL）
        // 同时 registrations.countByFormIdIn(formIds) 批量取报名数（1 次 SQL）
        // 之前每个 contest 都查 1 次 form + 1 次 count → N×2 SQL
        java.util.Set<Long> formIds = all.stream()
            .map(Contest::getFormId)
            .filter(id -> id != null)
            .collect(java.util.stream.Collectors.toSet());
        java.util.Map<Long, RegistrationForm> formMap = formIds.isEmpty() ? java.util.Map.of()
            : forms.findAllById(formIds).stream()
                .collect(java.util.stream.Collectors.toMap(RegistrationForm::getId, f -> f));
        java.util.Map<Long, Long> regCountMap = formIds.isEmpty() ? java.util.Map.of()
            : registrations.countByFormIdIn(formIds);

        List<ContestListItemResponse> out = new ArrayList<>();
        for (Contest c : all) {
            RegistrationForm form = c.getFormId() != null ? formMap.get(c.getFormId()) : null;
            String formName = form == null ? "" : form.getName();
            long regCount = c.getFormId() != null ? regCountMap.getOrDefault(c.getFormId(), 0L) : 0L;
            out.add(ContestListItemResponse.fromContest(c, formName, regCount));
        }
        return out;
    }

    @PostMapping("/")
    // 不加 @Transactional：本地写入用 transactionTemplate 开短事务，
    // 同步 OJ 的远程 HTTP 必须在事务外（Round 4 B5）。
    public ContestResponse createContest(@Valid @RequestBody ContestCreate data) {
        // 校验 form 存在
        // form_id 缺失（null）必须先挡掉：forms.existsById(null) 会让 Hibernate 抛
        // "The given id must not be null"（InvalidDataAccessApiUsageException），
        // 被 GlobalExceptionHandler 兜成 **HTTP 500**。实测：POST /api/contests
        // 不传 form_id 稳定 500。
        // 语义上这是客户端漏传字段，应回 400 + 可操作提示，不能算服务端错误
        // （plan 第十二章 12.2「API 返回 500 但语义是客户端错误」= P0）。
        if (data.getFormId() == null) {
            throw ApiException.badRequest("form_id 不能为空：必须关联一张报名表");
        }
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
        // 校验 oj_config_id 存在：之前不校验，绑一个不存在的 id 建赛会 200 成功，
        // 之后每次同步才发现「OJ 配置不存在」——错误被推迟到很后面才暴露。
        // 实测：oj_config_id=999997 建赛返回 200（ADV14）。
        if (data.getOjConfigId() != null && !ojConfigs.existsById(data.getOjConfigId())) {
            throw ApiException.badRequest("OJ 配置 " + data.getOjConfigId() + " 不存在");
        }
        // 一表一比赛：报名表不能同时被两场比赛用，否则改表会同时影响两边。
        //
        // ⚠️ 校验**必须落在写库事务内**（B6）。原先在校验与 transactionTemplate
        // 之间没有边界：两个并发 POST 同 form_id 都能查到"无人占用"并双双通过，
        // 然后各自建赛成功 —— 一表两比赛。应用层校验只能"大概率不并发"，
        // 硬保证靠 V8 的 uq_contests_form_id 部分唯一索引；把校验放进同一事务
        // 是为了让两个请求尽量共用同一个快照，让索引冲突而不是"双通过"成为结局。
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
        final Contest toSave = contest;
        // 短事务：只包本地写库（比赛 + 机房关联），立刻提交后释放连接。
        // 远程 HTTP 同步必须在此之外 —— 原先 @Transactional 覆盖整个方法，
        // 导致同步期间一直持有 Hikari 连接（Round 4 B5）。
        try {
            contest = transactionTemplate.execute(tx -> {
                // 占用校验放进事务：与 INSERT 同一事务，冲突由唯一索引兜底。
                registrationFormGuard.assertNotUsedByOccupyingContest(data.getFormId(), null);
                Contest saved = contests.save(toSave);
                if (data.getRoomIds() != null) {
                    for (Long roomId : data.getRoomIds()) {
                        ContestRoom cr = new ContestRoom();
                        cr.setContestId(saved.getId());
                        cr.setRoomId(roomId);
                        contestRooms.save(cr);
                    }
                }
                return saved;
            });
        } catch (DataIntegrityViolationException e) {
            // 唯一索引 uq_contests_form_id 冲突：并发建赛，两个请求同时查到"无人占用"。
            // 语义上是客户端业务冲突（这张表已被别人抢了），不是服务端错误 ——
            // 不能落到 GlobalExceptionHandler 的 500 兜底里。
            log.info("[Contests] 建赛唯一约束冲突 formId={} cause={}", data.getFormId(), e.getMessage());
            throw ApiException.conflict(
                    "该报名表正被另一场比赛使用（并发建赛冲突），一张报名表只能被一场比赛使用。"
                            + "请刷新后查看已存在的比赛，或为本次比赛另建一张报名表");
        }
        if (contest == null) {
            throw ApiException.badRequest("创建比赛失败：本地事务未返回结果");
        }

        // 自动同步到 DOMjudge（如果有 OJ 配置和时间信息）—— 事务已提交，此处无事务包裹。
        // 失败只记录不影响创建：本地比赛已落库，用户可稍后手动 create-oj-contests 重试。
        if (contest.getOjConfigId() != null && contest.getStartTime() != null && contest.getDuration() != null) {
            try {
                syncContestToOj(contest);
            } catch (Exception e) {
                // 静默吞掉会导致"比赛建好了却没同步到 OJ"这类问题无法排查，
                // 且 create-oj-contests 的 errors 字段被绕过，调用方看不到任何线索。
                log.warn("[Contests] 创建比赛后同步 DOMjudge 失败 contestId={} name={} cause={}",
                        contest.getId(), contest.getName(), e.getMessage(), e);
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
    public ContestResponse getContest(@PathVariable Long contestId) {
        return buildContestResponse(requireContest(contestId));
    }

    @PutMapping("/{contestId}")
    @Transactional
    public ContestResponse updateContest(@PathVariable Long contestId, @Valid @RequestBody ContestUpdate data) {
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
        // 与 createContest 同样校验 oj_config_id 存在（ADV14 同源）。
        // 放在状态守卫**之后**：finished/archived 比赛改 OJ 应该是「已结束不允许
        // 修改」而不是「OJ 配置不存在」—— 顺序反了会给出误导性的错误信息。
        if (data.getOjConfigId() != null && !ojConfigs.existsById(data.getOjConfigId())) {
            throw ApiException.badRequest("OJ 配置 " + data.getOjConfigId() + " 不存在");
        }
        // 注：ContestUpdate 没有 formId 字段，即比赛**不支持改绑报名表**，
        // 所以 updateContest 不需要一表一比赛校验（form_id 建后不变，
        // 归档/删除时的冻结逻辑不受影响）。若将来加 formId，这里要补
        // assertNotUsedByActiveContest(formId, contestId)。
        if (data.getName() != null) contest.setName(data.getName());
        if (data.getPrefix() != null) contest.setPrefix(data.getPrefix());
        // 注意：显式传 {"oj_config_id": null} 目前无法表达「解绑」—— Jackson
        // 无法区分「显式 null」与「字段缺省」，两者都让 data.getOjConfigId() 为 null，
        // 于是这里保持不动（返回 200 但没解绑）。
        // 这是已知的语义缺口，需要解绑时应走 PUT {"oj_config_id": ""} 之类的显式约定，
        // 或给 ContestUpdate 加一个 Boolean ojConfigIdPresent 标志位区分二者。
        // 当前不擅自改语义（会影响现有前端调用），仅记录在此。
        if (data.getOjConfigId() != null) {
            contest.setOjConfigId(data.getOjConfigId());
        }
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
    // 不加 @Transactional：cleanupOjBeforeDelete 里的 ContestPushService
    // .cleanupContestEntities 是一串远程 HTTP（DJ 侧删 user/team/category/
    // organization/contest，各自还有重试），照 B5（Round 4）的既定模式必须排在
    // 事务外，否则整个清理期间一直占着 Hikari 连接。真正的删除放进
    // transactionTemplate 短事务，模式与 createContest / syncContestToOj 一致。
    public ContestResponse deleteContest(@PathVariable Long contestId) {
        // ── 1. 只读 + 守卫（无事务，不持连接）──
        Contest snapshot = requireContest(contestId);
        if ("archiving".equals(snapshot.getStatus())) {
            // 这条守卫与 OJ 残留无关，必须保留：archiving 意味着 PushTaskService
            // 的后台 cleanup 任务正在跑（startCleanupTask 只认 archiving），
            // 此刻删比赛会和那个任务抢同一批实体、也会抢它要冻结的报名表。
            throw ApiException.badRequest("比赛正在归档清理中，请等待归档完成后再删除");
        }
        // ── 2. 「先清后删」：声称同步过 OJ 就在删之前去 DJ 上再删一遍 ──
        // 判据与 updateContestStatus 里的 claimsOj 同一套三条件（id / warmup id /
        // entities 清单），任一成立就走清理。清理走**同步**调用而不是
        // startCleanupTask：后者对 archived 直接 return false（"清理已由归档流程
        // 完成"），于是 archived + oj_contest_id 还在的比赛永远清不掉 OJ 数据。
        // 这里必须直调 ContestPushService.cleanupContestEntities —— 它的第 4 步
        // 直接按 contest.getOjContestId()/getOjWarmupId() 去 DJ 删比赛，不依赖
        // contest_oj_entities 清单，所以「entities 空但 id 还在」也清得掉。
        boolean claimsOj = snapshot.getOjContestId() != null
                || snapshot.getOjWarmupId() != null
                || ojEntities.countByContestId(contestId) > 0;
        if (claimsOj) {
            cleanupOjBeforeDelete(snapshot);
        }
        // ── 3. 短事务：删比赛 + flush + 解冻报名表 ──
        // 重新读一次：cleanupContestEntities 结尾会 save(contest) 把
        // oj_contest_id / oj_warmup_id 置 null，用清理前的旧实体回响应会把已经
        // 清掉的 OJ id 又报回去。
        return transactionTemplate.execute(tx -> {
            Contest contest = requireContest(contestId);
            contests.delete(contest);
            // 解冻报名表：**必须放在 delete 之后**。反了的话守卫查「还有没有非终态
            // 比赛引用这张表」时，当前这场（自己）还没被删，会判定"仍被引用"而
            // 拒绝解冻 —— 实测就是这个 bug：删掉复用表的新比赛后，表仍是冻结的。
            // contests.delete 只删比赛本身，不删报名表，所以要显式解冻。
            // 同理需要 flush 让删除对后续查询可见。
            contests.flush();
            registrationFormGuard.unfreezeIfUnreferenced(contest.getFormId());
            return buildContestResponse(contest);
        });
    }

    /**
     * 删除比赛前把该场在 DOMjudge 上的残留清掉（"先清后删"）。
     *
     * <p><b>为什么清理失败也照样删</b>：这个方法只影响 DJ 侧，本地数据该不该被
     * 删除是另一件事。三种失败一律"记 WARN + 放行删除"，理由分别是——
     * <ul>
     *   <li><b>OJ 配置不存在</b>（{@code ojConfigId} 为 null 或配置行已删）：
     *       cleanupContestEntities 在开头就 {@code return cleanupResult("OJ 配置不存在")}
     *       且**不抛异常**，一个远端请求都没发、也不清 id。此时物理上无从删起
     *       （没有 base_url/凭据），拦下来只会让比赛永远删不掉 —— 正是本次要
     *       消灭的死局换个形式复活。残留的 oj_contest_id 随比赛行一起消失，
     *       所以日志必须把 id/prefix 一起打出来，运维要手工清 DJ 时还能找得到。</li>
     *   <li><b>部分失败</b>（user/team 删了但 contest 删失败，failed&gt;0 或
     *       errors 非空）：DJ 侧残留不影响本地这行数据的删除价值，而拦着会让
     *       用户再也删不掉这场比赛，权衡下来放行 + 记 errors 更合理。</li>
     *   <li><b>cleanup 抛异常</b>（网络不可达、序列化炸了等）：同上，放行。</li>
     * </ul>
     * 三种情形的兜底都是日志 —— 与 createContest 里"同步 OJ 失败不影响建赛"
     * 同一个约定：**本地主数据归用户决定，外部系统只留告警**。
     */
    private void cleanupOjBeforeDelete(Contest contest) {
        Map<String, Object> result;
        try {
            result = contestPushService.cleanupContestEntities(contest.getId());
        } catch (Exception e) {
            log.warn("[Contests] 删除比赛前清理 OJ 数据抛异常，已放行删除（DOMjudge 侧可能残留）"
                            + " contestId={} name={} prefix={} ojConfigId={} ojContestId={} ojWarmupId={} cause={}",
                    contest.getId(), contest.getName(), contest.getPrefix(), contest.getOjConfigId(),
                    contest.getOjContestId(), contest.getOjWarmupId(), e.toString(), e);
            return;
        }
        if (result == null) {
            log.warn("[Contests] 删除比赛前清理 OJ 数据未返回结果，已放行删除（DOMjudge 侧可能残留）"
                            + " contestId={} name={} prefix={} ojContestId={} ojWarmupId={}",
                    contest.getId(), contest.getName(), contest.getPrefix(),
                    contest.getOjContestId(), contest.getOjWarmupId());
            return;
        }
        int failed = toInt(result.get("failed"));
        List<?> errors = result.get("errors") instanceof List<?> l ? l : List.of();
        // 判据是"有 failed 或有 errors"，不是 deleted==0：deleted==0 在
        // 「OJ 配置不存在」和「本就没有可删的东西」两种完全相反的情形下都成立。
        if (failed > 0 || !errors.isEmpty()) {
            log.warn("[Contests] 删除比赛前清理 OJ 数据未完全成功，已放行删除（DOMjudge 侧有残留）"
                            + " contestId={} name={} prefix={} ojConfigId={} ojContestId={} ojWarmupId={}"
                            + " deleted={} failed={} errors={}",
                    contest.getId(), contest.getName(), contest.getPrefix(), contest.getOjConfigId(),
                    contest.getOjContestId(), contest.getOjWarmupId(),
                    toInt(result.get("deleted")), failed, errors);
        }
    }

    private static int toInt(Object o) {
        return (o instanceof Number n) ? n.intValue() : 0;
    }

    // ==================== Status ====================

    @PutMapping("/{contestId}/status")
    @Transactional
    public ContestResponse updateContestStatus(@PathVariable Long contestId,
                                                   @Valid @RequestBody ContestStatusUpdate data) {
        Contest contest = requireContest(contestId);
        List<String> allowed = VALID_TRANSITIONS.getOrDefault(contest.getStatus(), List.of());
        if (!allowed.contains(data.getStatus())) {
            throw ApiException.badRequest("不允许从「" + contest.getStatus() + "」切换到「" + data.getStatus() + "」");
        }
        if ("archived".equals(data.getStatus())) {
            // 归档的唯一入口在 PushTaskService.doArchive（状态 archived + 冻结报名表
            // 同一事务）。原先这里只做 freeze、状态改动散在两个方法里（B2），
            // 于是 POST /{id}/cleanup 那条后门路径只改状态不冻结。
            //
            // 守卫（表被其他未归档比赛占用 → 409）也在入口内，抛异常时状态与
            // 冻结一起回滚。注意 updateContestStatus 自身是 @Transactional，
            // 走代理调 archiveContest 会加入当前事务（REQUIRED），行为一致。
            long ojEntityCount = ojEntities.countByContestId(contestId);
            // 判据是「**或**」而不是单看 entities。
            //
            // 单看 ojEntityCount > 0 会漏掉两类真实存在的脏数据：手写/导入的比赛、
            // 以及同步静默失败的比赛 —— 它们 contest_oj_entities 是空的，但
            // oj_contest_id 仍留在库里。此时走 else 直接 archiveContest，
            // 结果是「库里声称同步过、DOMjudge 上的比赛与队伍永远不会被删」，
            // 而且 deleteContest 又因为 ojContestId != null 永久拒绝删除
            // （VALID_TRANSITIONS 里 archived → 空，状态也回不去）—— 死局。
            //
            // 反过来单看 ojContestId 也不够：entities 表才是"到底要删哪些
            // user/team"的唯一清单，历史上 entities 有行而 id 已被清掉的比赛
            // 仍需要走清理才能删掉账号。两个条件任一满足就走清理路径，
            // 由 cleanupContestEntities 自己判断远端到底可不可达。
            boolean claimsOj = contest.getOjContestId() != null
                    || contest.getOjWarmupId() != null
                    || ojEntityCount > 0;
            if (claimsOj) {
                // 边界：声称同步过、但 OJ 配置已被删（DELETE /api/oj-configs/{id}
                // 不检查是否有比赛在用它，且 contests.oj_config_id 上没有外键，
                // 所以这个状态是真实可达的）。此时**拒绝归档**而不是静默归档。
                //
                // 理由：cleanupContestEntities 在 ojConfigId 缺失/配置行不存在时
                // 返回 {"deleted":0,"failed":0,"errors":["OJ 配置不存在"]} 且**不抛异常**，
                // runCleanup 于是照常把比赛置 archived —— 而它的清库副作用
                // （清 entities、清 oj_contest_id）全在那个提前 return 之后，
                // 一次都没执行。结果是「archived + oj_contest_id 还在」，
                // 既没清掉 OJ 数据，又因为 deleteContest 见到 ojContestId != null
                // 永久拒绝删除（VALID_TRANSITIONS 里 archived → 空，状态也回不去）
                // —— 正是本次修复要消灭的死局，换个入口复活而已。
                //
                // 拒绝归档让用户仍停在 finished（可重试、可改配置），报错里直接给出
                // 恢复动作：重建该 OJ 配置后重新归档；确实不需要了就手动清空
                // oj_contest_id 再归档。与 deleteContest 的「先归档清 OJ 再删」
                // 是同一套"不制造半吊子状态"的约定。
                String missingOjConfig = describeUnreachableOjConfig(contest.getOjConfigId());
                if (missingOjConfig != null) {
                    throw ApiException.badRequest(missingOjConfig);
                }
                // 有 OJ 数据要清：先置中间态 archiving 并启动异步 cleanup。
                // 冻结由 cleanup 成功后经同一入口完成 —— 中间态期间**不冻结**，
                // 否则清理失败回滚时要先解冻（这正是 B1 的成因）。
                contest.setStatus("archiving");
                contest.setUpdatedAt(LocalDateTime.now());
                contests.save(contest);
                pushTaskService.startCleanupTask(contestId);
                return buildContestResponse(contest);
            } else {
                pushTaskService.archiveContest(contestId);
                return buildContestResponse(requireContest(contestId));
            }
        }
        contest.setStatus(data.getStatus());
        contest.setUpdatedAt(LocalDateTime.now());
        contests.save(contest);
        return buildContestResponse(contest);
    }

    /**
     * 「声称同步过 OJ、但配置已不可达」的可执行报错；配置可用时返回 null。
     *
     * <p>与 {@code syncContestToOj} 里那个纯兜底的 {@code "OJ 配置不存在"} 分开：
     * 那个只是防止 findById(null) 炸在持久层；这里是在**写状态之前**拦住一次
     * 注定失败的归档，所以文案必须给恢复动作。
     */
    private String describeUnreachableOjConfig(Long ojConfigId) {
        if (ojConfigId != null && ojConfigs.existsById(ojConfigId)) {
            return null;
        }
        String reason = ojConfigId == null
                ? "该比赛记录了 OJ 比赛 ID，但未关联 OJ 实例（OJ 配置已被删除或解绑）"
                : "该比赛记录了 OJ 比赛 ID，但它关联的 OJ 配置（id=" + ojConfigId + "）已不存在";
        return "无法归档：" + reason
                + "，OJ 数据无法清理（归档会留下 oj_contest_id 脏数据且比赛再也删不掉）。"
                + "请先在「账号 → OJ 配置」中重建该 OJ 配置后重新归档；"
                + "若确认 OJ 侧已无残留，请在比赛概览中手动清空 oj_contest_id / oj_warmup_id 后再归档。";
    }

    // ==================== Room Association ====================

    @PutMapping("/{contestId}/rooms")
    @Transactional
    public ContestResponse updateContestRooms(@PathVariable Long contestId,
                                                  @Valid @RequestBody List<@NotNull Long> roomIds) {
        Contest updated = contestRoomMappingService.updateContestRooms(contestId, roomIds);
        return buildContestResponse(updated);
    }

    // ==================== Group-Room Mappings ====================

    @GetMapping("/{contestId}/group-mappings")
    public List<Map<String, Object>> getGroupMappings(@PathVariable Long contestId) {
        return contestRoomMappingService.getGroupMappings(contestId);
    }

    @PutMapping("/{contestId}/group-mappings")
    @Transactional
    public ContestResponse updateGroupMappings(@PathVariable Long contestId,
                                                   @Valid @RequestBody GroupRoomMappingUpdate data) {
        Contest updated = contestRoomMappingService.updateGroupMappings(contestId, data);
        return buildContestResponse(updated);
    }

    // ==================== Seat Assignment ====================

    @PostMapping("/{contestId}/assign-seats")
    @Transactional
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

        // N+1 修复：批量查所有 seat/room/registration（避免 N×3 次 findById）
        Set<Long> seatIds = new HashSet<>();
        Set<Long> regIds = new HashSet<>();
        for (SeatAssignment a : assignments) {
            if (a.getSeatId() != null) seatIds.add(a.getSeatId());
            if (a.getRegistrationId() != null) regIds.add(a.getRegistrationId());
        }
        Map<Long, Seat> seatMap = seatIds.isEmpty() ? Map.of()
            : seats.findAllById(seatIds).stream().collect(Collectors.toMap(Seat::getId, s -> s));
        Map<Long, Registration> regMap = regIds.isEmpty() ? Map.of()
            : registrations.findAllById(regIds).stream().collect(Collectors.toMap(Registration::getId, r -> r));
        // 补充：contest_rooms 关联的房间也需要单独查（不在 assignment 中）
        Set<Long> allRoomIds = new HashSet<>(contestRoomIds);
        allRoomIds.addAll(
            seatMap.values().stream().map(Seat::getRoomId).distinct().toList()
        );
        Map<Long, Room> roomMap = allRoomIds.isEmpty() ? Map.of()
            : rooms.findAllById(allRoomIds).stream()
                .collect(Collectors.toMap(Room::getId, r -> r));

        Map<Long, List<Map<String, Object>>> roomGroups = new LinkedHashMap<>();
        for (SeatAssignment a : assignments) {
            if (a.getSeatId() == null) continue;
            Seat seat = seatMap.get(a.getSeatId());
            if (seat == null) continue;
            Room room = roomMap.get(seat.getRoomId());
            if (room == null) continue;
            Map<String, Object> regData = new LinkedHashMap<>();
            if (a.getRegistrationId() != null) {
                Registration reg = regMap.get(a.getRegistrationId());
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
            Room room = roomMap.get(roomId);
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
            // 机房可用性元信息（与 RoomResponse.assignable 同源）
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


    // ==================== DOMjudge Contest Creation ====================

    /**
     * 启动账号推送任务 — 对应 routers/contests.py push_to_oj。
     *
     * <p>恢复说明：e6c7bab（拆 ContestAccountPushController）删除了本端点，
     * 其 commit message 声称"复杂端点保留在 ContestsController"但实际漏掉，
     * 导致 push-to-oj / fix-push 路由消失（405），而 frontend-vue/src/api/contests.ts
     * 仍在调用 —— 账号推送功能整体断裂。此处按原实现恢复。
     */
    @PostMapping("/{contestId}/push-to-oj")
    public Map<String, Object> pushToOj(@PathVariable Long contestId,
                                        @RequestParam(name = "account_type", defaultValue = "all") String accountType,
                                        @RequestParam(defaultValue = "false") boolean force) {
        Contest contest = requireContest(contestId);
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 实例");
        }
        if (List.of("finished", "archiving", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("已结束/归档的比赛不能推送");
        }
        if (List.of("contest", "all").contains(accountType) && contest.getOjContestId() == null) {
            throw ApiException.badRequest("请先设置正赛比赛 ID（在比赛概览中同步到 DOMjudge）");
        }
        if ("warmup".equals(accountType) && contest.getOjWarmupId() == null) {
            throw ApiException.badRequest("请先设置热身赛比赛 ID（在比赛概览中同步到 DOMjudge）");
        }
        boolean started = pushTaskService.startPushTask(contestId, accountType, force);
        if (!started) {
            throw ApiException.conflict("推送任务正在进行中");
        }
        return Map.of("ok", true, "message", "推送任务已启动");
    }

    /** 修复推送不一致：重置问题账号为 pending + 删除 OJ 端孤儿 — 对应 routers/contests.py fix_push */
    @PostMapping("/{contestId}/fix-push")
    // Round 11 / R11-A-008：去掉 @Transactional。
    // fixPushInternal 内含远程 HTTP（DOMjudge Web 重置 + 删除孤儿），长事务
    // 长时间持有 Hikari 连接 + 跨资源原子性失效（Round 4 B5 复发点）。
    // 本地写入（重置 pending / 标记孤儿）走 transactionTemplate 短事务，与
    // createOjContests / syncContestToOj 同口径。
    public Map<String, Object> fixPush(@PathVariable Long contestId,
                                       @RequestParam(name = "account_type", defaultValue = "contest") String accountType) {
        return fixPushInternal(contestId, accountType);
    }

    @PostMapping("/{contestId}/create-oj-contests")
    // 不加 @Transactional：内含两次远程 HTTP（create/update + Web 设置），
    // 长事务会一直占着 Hikari 连接（Round 4 B5）。落库走短事务。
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
    // 不加 @Transactional：此方法内含多次远程 HTTP（createOrUpdate + applyContestWebSettings），
    // 加事务会长时间持有连接。且它由 create-oj-contests / createContest 内部自调用，
    // 自调用本就绕过 Spring 代理，@Transactional 本就是空标注（Round 4 B5 复发点）。
    public Map<String, Object> syncContestToOj(Contest contest) {
        // findById(null) 会抛 Hibernate 的 InvalidDataAccessApiUsageException → 500。
        // 未关联 OJ 的比赛是正常业务状态（建比赛时可以不选 OJ），必须当"没有配置"
        // 处理而不是让它炸在持久层。
        if (contest.getOjConfigId() == null) {
            // 目前两个调用方（createContest L251、createOjContests）都提前判过
            // ojConfigId != null，所以这里是防御性兜底，不会被走到。
            // 保留的原因：syncContestToOj 是 public 方法，将来新增调用点时
            // findById(null) 会抛 Hibernate 异常 → 500。返回体必须带 errors 键，
            // 与下面所有分支的 schema 保持一致（下游会读 resp.errors）。
            Map<String, Object> noOj = new LinkedHashMap<>();
            noOj.put("contest", null);
            noOj.put("warmup", null);
            noOj.put("errors", List.of("比赛未关联 OJ 实例，跳过同步"));
            return noOj;
        }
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

        // 本次同步是否真的拿到了新的 OJ id —— 用局部变量记录，
        // 不能用 contest.getOjContestId() 判断：那是实体上的值，
        // 同步全部失败时读到的仍是数据库里的旧值，会白白多发一次写库。
        boolean syncedContest = false;
        boolean syncedWarmup = false;

        // 判定「时间配全了没」统一走 isSet：不是只查 != null。
        // updateContest 会把 "" 归一成 null，但 createContest 是原样透传
        // （ContestCreate.startTime 无规范化），所以库里确实可能存着 ""。
        // 拿 "" 去 formatTimeForDj 会生成一个非法的 start_time 发给 DOMjudge，
        // 报出来的是 DJ 侧的 400，跟「用户根本没配时间」完全是两回事。
        boolean contestTimeReady = isSet(contest.getStartTime()) && isSet(contest.getDuration());
        boolean warmupTimeReady = isSet(contest.getWarmupStartTime()) && isSet(contest.getWarmupDuration());

        // 时间没配全的分支**必须在这里就把缺什么说清楚**。原先是两个 if 静默跳过：
        // 比赛没配时间时两个 if 都不进、不写库，直接返回 200 + errors:[]，
        // 调用方完全看不出同步根本没发生（oj_contest_id 仍是 NULL，
        // DOMjudge 上什么都没有），而 create-oj-contests 的全部价值就是这一步。
        // 抛 400 不行 —— syncContestToOj 也被 createContest 内部调用
        // （建赛时给 oj_config_id 但还没定时间是正常用法），抛异常会打断建赛；
        // errors 才是本方法既有的、下游已经在读的失败通道。
        String missingContestTime = describeMissingTimeFields("正赛", contest.getStartTime(), contest.getDuration(),
                "start_time", "duration", true);
        if (missingContestTime != null) {
            errors.add(missingContestTime);
        }
        String missingWarmupTime = describeMissingTimeFields("热身赛",
                contest.getWarmupStartTime(), contest.getWarmupDuration(),
                "warmup_start_time", "warmup_duration", false);
        if (missingWarmupTime != null) {
            errors.add(missingWarmupTime);
        }

        if (contestTimeReady) {
            Map<String, Object> contestData = domjudgeContestService.buildContestJson(contest, "contest");
            Map<String, Object> result = domjudgeContestService.createOrUpdateDomjudgeContest(ojConfig, contestData);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                contest.setOjContestId(String.valueOf(result.get("contest_id")));
                results.put("contest", result.get("contest_id"));
                applyContestWebSettings(ojConfig, String.valueOf(result.get("contest_id")), null);
                syncedContest = true;
            } else {
                errors.add("正赛: " + result.get("error"));
            }
        }
        if (warmupTimeReady) {
            Map<String, Object> warmupData = domjudgeContestService.buildContestJson(contest, "warmup");
            Map<String, Object> result = domjudgeContestService.createOrUpdateDomjudgeContest(ojConfig, warmupData);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                contest.setOjWarmupId(String.valueOf(result.get("contest_id")));
                results.put("warmup", result.get("contest_id"));
                applyContestWebSettings(ojConfig, String.valueOf(result.get("contest_id")), null);
                syncedWarmup = true;
            } else {
                errors.add("热身赛: " + result.get("error"));
            }
        }
        // 定向 UPDATE：只写 oj_contest_id / oj_warmup_id 两列。
        // 不能用 contests.save(contest) —— Contest 无 @DynamicUpdate，merge 是全列
        // UPDATE，会把远程 HTTP 期间（最长 30s）的并发修改（改名/改时间/改状态）
        // 用旧快照覆盖回去。定向 UPDATE 无论快照多旧都只碰这两列。
        if (syncedContest || syncedWarmup) {
            transactionTemplate.execute(tx -> {
                contests.updateOjIds(contest.getId(), contest.getOjContestId(),
                        contest.getOjWarmupId(), LocalDateTime.now());
                return null;
            });
        }
        return results;
    }

    /**
     * 字段是否「有值」：null 与空白串都算没值。
     *
     * <p>只查 {@code != null} 是不够的：ContestUpdate 会把 "" 归一成 null，
     * 但 ContestCreate 是原样透传的（无规范化），所以库里真可能存着 ""。
     */
    private boolean isSet(String value) {
        return value != null && !value.isBlank();
    }

    /**
     * 描述「同步时间没配全」这件事，缺哪个字段要一个一个点名。
     *
     * <p>{@code required} 区分「必配」与「选配」：正赛时间必配（不配就同步不出
     * 正赛比赛），热身赛时间选配（很多比赛就没有热身赛）。
     * **选配项两个字段都为空时必须沉默** —— 报了就是噪音：用户什么都没做错，
     * 却在"同步到 DOMjudge"后收到一条"缺 warmup_start_time"的告警，
     * 而他并不需要热身赛。只有选配项**配了一半**（说明用户本来就想同步它）
     * 才提示"没配全"，否则那次同步是坏的、但没人知道。
     *
     * @return 缺字段时的可执行提示（去比赛概览的哪个字段补什么）；
     *         配齐、或选配项整体未启用时返回 null
     */
    private String describeMissingTimeFields(String label, String startTime, String duration,
                                             String startFieldName, String durationFieldName,
                                             boolean required) {
        boolean startMissing = !isSet(startTime);
        boolean durationMissing = !isSet(duration);
        if (!startMissing && !durationMissing) {
            return null;
        }
        if (!required && startMissing && durationMissing) {
            return null;   // 选配项整体没启用 = 不打算同步它，沉默
        }
        String missing;
        if (startMissing && durationMissing) {
            missing = startFieldName + " 与 " + durationFieldName;
        } else if (startMissing) {
            missing = startFieldName;
        } else {
            missing = durationFieldName;
        }
        // 文案要点明：① 缺什么字段（用 API 字段名，前端表单能对上）
        //        ② 这个比赛本来就没被同步（所以 DOMjudge 上什么都没有）
        //        ③ 去哪配。
        return label + ": 未同步到 OJ —— 缺少比赛时间配置（缺 " + missing
                + "）。请在比赛概览的时间配置中补齐后重新点击「同步到 DOMjudge」。";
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
        } catch (Exception e) {
            // Web 设置失败不影响比赛创建/同步（比赛已在 DJ 侧建好），
            // 但必须留痕：openToAllTeams / medals 没关掉是真实的安全与业务问题。
            log.warn("[Contests] 同步后设置 DOMjudge Web 选项失败 contestExtId={} cause={}",
                    contestExtId, e.getMessage(), e);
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
    public Map<String, Object> updateExportFields(@PathVariable Long contestId,
                                                 @Valid @RequestBody ExportFieldsUpdateRequest req) {
        Contest contest = requireContest(contestId);
        // 走 DTO 的写入侧校验（双保险：Bean Validation 只在 MVC 层生效）
        contest.setExportFields(req.toEntityFields());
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
        } catch (ApiException e) {
            // 业务异常（未关联 OJ / OJ 比赛 ID 为空 / 比赛不存在…）必须原样透出。
            // 它本身就是 RuntimeException，会被下面这个 catch (Exception) 吃掉并
            // 统一转成 "OJ 服务不可用" —— 而「没配 OJ 比赛 ID」和「OJ 连不上」
            // 是两件完全不同的事，前者被报成后者会让人白排查网络（实测：颁奖页
            // oj_contest_id 为空却提示 "OJ 服务不可用"，而 OJ 本身完全正常）。
            throw e;
        } catch (Exception e) {
            throw ApiException.badGateway(e, log);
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
            // A 修复：回传冻结期诊断信息。
            // freeze_enabled=false 且 hidden_for_resolve_count=0 意味着 Resolver 会报
            // "Resolving 0 pending submissions"（滚榜空转）—— 前端据此提示用户设置 freeze_duration，
            // 而不是让操作者对着不动的榜单猜原因。
            out.put("freeze_enabled", rendered.get("freeze_enabled"));
            out.put("freeze_at_contest_time_sec", rendered.get("freeze_at_contest_time_sec"));
            out.put("hidden_for_resolve_count", rendered.get("hidden_for_resolve_count"));
            return out;
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (ApiException e) {
            // 同 getScoreboard：业务异常原样透出，不被泛化的 502 掩盖
            throw e;
        } catch (Exception e) {
            throw ApiException.badGateway(e, log);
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
        } catch (ApiException e) {
            // 同 getScoreboard：业务异常原样透出
            throw e;
        } catch (Exception e) {
            throw ApiException.badGateway(e, log);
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
            throw ApiException.badGateway(e, log);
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
    public Map<String, Object> updateMedalConfig(@PathVariable Long contestId, @Valid @RequestBody MedalConfigRequest config) {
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
    // Round 11 / R11-A-009：去掉 @Transactional。
    // mockGenerate 内含 fetchScoreboard（远程 HTTP）+ writeEventFeed（DB 写），
    // 长事务会一直占 Hikari 连接（Round 4 B5）。DB 写入用 transactionTemplate。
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
            throw ApiException.badGateway(e, log);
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

        // Round 12.5 修复：mock-generate 与 fetchRealScoreboard (ContestsController:1085) 行为对齐，
        // 把 mock scoreboard + event feed 写到 draft 缓存，否则后续 /scoreboard/cache 读到空。
        // 关键：fetchRealScoreboard 用 renderEventFeed（拿 content 字符串） + saveDraft；
        // 原 mockGenerate 用 writeEventFeed（直接写文件） —— 不返回 content，无法 saveDraft。
        // 改用 renderEventFeed 拿到 content；文件由 saveDraft 一并写入。
        try {
            EventFeedService.RenderResult rendered = eventFeedService.renderEventFeed(
                    contestId, false, groupsForFeed, teamGroupsForFeed,
                    awards, mockSubmissionRuns, null);
            scoreboardCacheService.saveDraft(contestId, scoreboardResult, rendered.content());
        } catch (Exception ignored) {
            // draft 缓存失败不阻塞返回 mock scoreboard
        }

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

    /**
     * 外部 ICPC Resolver 的环境诊断（2026-10-04）。
     *
     * <p>供滚榜配置页判断「外部 Resolver」入口是否可用、以及为什么不可用。
     * Resolver 是 Java/SWT 桌面程序，在无头服务器/容器里有三个已实测的阻塞点
     * （无 X 显示、google.com 探测无超时、缺 GUI 共享库），本端点把它们显式化，
     * 避免用户点了「启动滚榜」只看到空窗口却在猜原因。
     *
     * <p>注意：这是<b>全局</b>诊断（依赖运行环境而非某场比赛），路径挂在 contest 下
     * 只是为了复用既有路由前缀。
     */
    @GetMapping("/{contestId}/resolver/environment")
    public Map<String, Object> getResolverEnvironment(@PathVariable Long contestId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("installed", resolverService.isInstalled());
        out.put("blockers", resolverService.diagnoseEnvironment());
        out.put("font", resolverService.resolveFont());
        out.put("usable", resolverService.isInstalled()
                && resolverService.diagnoseEnvironment().isEmpty());
        return out;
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
        // 归档守卫（ADV40）：与 push-to-oj / syncContestToOj / fix-push 同口径——
        // 已归档的比赛不允许再调用任何会改动账号状态的端点。归档时 cleanup
        // 已经把 OJ 数据清掉（9796418）、表已冻结（10d1ef5），再 fix 是 no-op。
        if ("archived".equals(contest.getStatus())) {
            throw ApiException.badRequest("已归档的比赛不能修复推送不一致");
        }
        // 必须先挡 ojConfigId == null：findById(null) 会让 Hibernate 抛
        // InvalidDataAccessApiUsageException("The given id must not be null")，
        // 被 GlobalExceptionHandler 兜成 500。
        // 实测：未关联 OJ 的比赛调 fix-push 稳定 500（ADV40）。
        // 同 mockGenerate 的做法：缺关联是客户端/业务状态问题，回 400。
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 实例");
        }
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
