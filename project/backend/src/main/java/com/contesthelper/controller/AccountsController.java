package com.contesthelper.controller;

import com.contesthelper.dto.*;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.service.RegistrationFormGuard;
import com.contesthelper.repository.*;
import com.contesthelper.service.AccountGenerator;
import com.contesthelper.service.DomjudgeClient;
import com.contesthelper.service.DomjudgeWebClientFactory;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 账号管理路由 — 对应 routers/accounts.py。
 */
@RestController
@RequestMapping("/api")
public class AccountsController {

    private static final Logger log = LoggerFactory.getLogger(AccountsController.class);

    /** 502 响应体里给客户端看的固定文案 —— 绝不回显 e.getMessage()（见 badGateway）。 */
    private static final String OJ_UNAVAILABLE = "OJ 服务不可用，请检查网络与 OJ 配置后重试";

    private final OjConfigRepository ojConfigs;
    private final AccountBatchRepository batches;
    private final AccountRepository accounts;
    private final RegistrationFormRepository forms;
    private final AccountGenerator accountGenerator;
    private final DomjudgeClient domjudge;
    private final DomjudgeWebClientFactory webClientFactory;
    private final RegistrationFormGuard formGuard;
    private final ContestRepository contests;

    public AccountsController(OjConfigRepository ojConfigs,
                              AccountBatchRepository batches,
                              AccountRepository accounts,
                              RegistrationFormRepository forms,
                              AccountGenerator accountGenerator,
                              DomjudgeClient domjudge,
                              DomjudgeWebClientFactory webClientFactory,
                              RegistrationFormGuard formGuard) {
        this(ojConfigs, batches, accounts, forms, accountGenerator, domjudge, webClientFactory, formGuard, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public AccountsController(OjConfigRepository ojConfigs,
                              AccountBatchRepository batches,
                              AccountRepository accounts,
                              RegistrationFormRepository forms,
                              AccountGenerator accountGenerator,
                              DomjudgeClient domjudge,
                              DomjudgeWebClientFactory webClientFactory,
                              RegistrationFormGuard formGuard,
                              ContestRepository contests) {
        this.ojConfigs = ojConfigs;
        this.batches = batches;
        this.accounts = accounts;
        this.forms = forms;
        this.accountGenerator = accountGenerator;
        this.domjudge = domjudge;
        this.webClientFactory = webClientFactory;
        this.formGuard = formGuard;
        this.contests = contests;
    }

    /**
     * 把远程调用异常翻成 502，且**不回显 e.getMessage()**。
     *
     * <p>为什么：catch 的是宽泛 Exception，里面混着 IOException / ConnectException /
     * HttpTimeoutException，它们的 getMessage() 形如
     * {@code Connection refused: /127.0.0.1:8080} 或
     * {@code HTTP 401 from https://internal-judge.corp:12345/api/users}。
     * 原实现直接塞进响应体，经 GlobalExceptionHandler:39-40 原样返回客户端 ——
     * 这等于把内网拓扑、OJ 内部主机名、端口全部暴露出去（SSRF 信息泄露）。
     *
     * <p>对照：同方法里的 HttpStatusException 分支只回 truncate(e.body, 300)，
     * 是 DJ 自己的业务报错（可控内容 + 有长度上限），不需要像这里这样藏。
     *
     * <p>完整异常（含堆栈）只进后端日志。
     */
    private static ApiException badGateway(Exception e) {
        log.warn("OJ 远程调用失败，转 502: {}", e.toString(), e);
        return new ApiException(502, OJ_UNAVAILABLE);
    }

    /**
     * 把 OJ 返回的 HTTP 状态码翻译成本服务的响应码。
     *
     * <p>为什么不能原样透传 401/403：前端 {@code http.ts} 的全局 401 处理器
     * （{@code setUnauthorizedHandler}）把**任何** 401 都当成「本系统会话过期」，
     * 于是清空会话并跳 /login；而 /login 的路由守卫又会 {@code fetchMe()} 复查，
     * 发现 httpOnly cookie 仍在 → 已登录 → 重定向回 {@code /}。
     * 于是「OJ 密码错了」被渲染成「莫名其妙被踢回首页」——
     * 这正是 OJ 概览页（默认视图就是 teams）连不上时自动跳转首页的成因。
     *
     * <p>本服务自己的 401 只由 {@link AuthSessionFilter} 产生（路径 {@code /api/auth/*}
     * 与 {@code /api/health} 之外），而这条 proxy 链路在过滤器之后执行，
     * 因此「到达这里的上游 401」必然来自 OJ，与本系统会话无关。
     *
     * <p>其余 4xx（404 / 400 / 409 …）是 DJ 明确告诉调用方「该改什么」的业务错误，
     * 继续透传（保留 truncate 限长），别把它们也吞成 502。
     */
    private ApiException upstreamHttpError(DomjudgeClient.HttpStatusException e) {
        if (e.statusCode == 401 || e.statusCode == 403) {
            log.warn("OJ 认证失败（上游 {}），转 502: {}", e.statusCode, e.body);
            return new ApiException(502, "OJ 认证失败，请检查 OJ 配置中的账号与密码");
        }
        return new ApiException(e.statusCode, truncate(e.body, 300));
    }

    // ==================== OJ 配置 CRUD ====================

    private OjConfigResponse toOjResponse(OjConfig c) {
        OjConfigResponse r = new OjConfigResponse();
        r.setId(c.getId());
        r.setName(c.getName());
        r.setBaseUrl(c.getBaseUrl());
        r.setUsername(c.getUsername());
        r.setOjType(c.getOjType());
        r.setActive(Boolean.TRUE.equals(c.getIsActive()));
        r.setCreatedAt(c.getCreatedAt());
        r.setUpdatedAt(c.getUpdatedAt());
        return r;
    }

    @PostMapping("/oj-configs/")
    @Transactional
    public OjConfigResponse createOjConfig(@Valid @RequestBody OjConfigCreate data) {
        OjConfig c = new OjConfig();
        c.setName(data.getName());
        c.setBaseUrl(stripSlash(requireHttpUrl(data.getBaseUrl())));
        c.setUsername(data.getUsername());
        c.setPassword(data.getPassword());
        c.setOjType(data.getOjType() == null ? "domjudge" : data.getOjType());
        c.setCreatedAt(LocalDateTime.now());
        c.setUpdatedAt(LocalDateTime.now());
        c = ojConfigs.save(c);
        return toOjResponse(c);
    }

    private String stripSlash(String v) {
        String s = v;
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 校验 baseUrl 必须为 http(s) 协议（W2：防止配置任意协议使后端成为 SSRF 代理） */
    private String requireHttpUrl(String v) {
        if (v == null || !(v.startsWith("http://") || v.startsWith("https://"))) {
            throw ApiException.badRequest("base_url 必须以 http:// 或 https:// 开头");
        }
        return v;
    }

    @GetMapping("/oj-configs/")
    public List<OjConfigResponse> listOjConfigs() {
        List<OjConfigResponse> out = new ArrayList<>();
        for (OjConfig c : ojConfigs.findAllByOrderByCreatedAtDesc()) {
            out.add(toOjResponse(c));
        }
        return out;
    }

    @GetMapping("/oj-configs/active")
    public ResponseEntity<Object> getActiveOjConfig() {
        Optional<OjConfig> config = ojConfigs.findFirstByIsActiveTrue();
        if (config.isEmpty()) {
            // 与 FastAPI 一致：200 + JSON 字面量 null（前端 res.json() 解析为 null，而非空 body 抛错）（W6）
            return ResponseEntity.ok().contentType(org.springframework.http.MediaType.APPLICATION_JSON).body("null");
        }
        OjConfig c = config.get();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.getId());
        m.put("name", c.getName());
        m.put("base_url", c.getBaseUrl());
        m.put("username", c.getUsername());
        m.put("oj_type", c.getOjType());
        m.put("is_active", c.getIsActive());
        return ResponseEntity.ok(m);
    }

    @GetMapping("/oj-configs/{configId}")
    public OjConfigResponse getOjConfig(@PathVariable Long configId) {
        return toOjResponse(requireConfig(configId));
    }

    @PutMapping("/oj-configs/{configId}")
    @Transactional
    public OjConfigResponse updateOjConfig(@PathVariable Long configId, @Valid @RequestBody OjConfigUpdate data) {
        OjConfig c = requireConfig(configId);
        if (data.getName() != null) {
            c.setName(data.getName());
        }
        if (data.getBaseUrl() != null) {
            c.setBaseUrl(stripSlash(requireHttpUrl(data.getBaseUrl())));
        }
        if (data.getUsername() != null) {
            c.setUsername(data.getUsername());
        }
        if (data.getPassword() != null) {
            c.setPassword(data.getPassword());
        }
        if (data.getOjType() != null) {
            c.setOjType(data.getOjType());
        }
        c.setUpdatedAt(LocalDateTime.now());
        c = ojConfigs.save(c);
        return toOjResponse(c);
    }

    @DeleteMapping("/oj-configs/{configId}")
    @Transactional
    public Map<String, Object> deleteOjConfig(@PathVariable Long configId) {
        OjConfig c = requireConfig(configId);
        if (contests != null) {
            List<Contest> blocking = contests.findByOjConfigId(configId).stream()
                    .filter(ct -> !"archived".equals(ct.getStatus())
                            || ct.getOjContestId() != null
                            || ct.getOjWarmupId() != null)
                    .toList();
            if (!blocking.isEmpty()) {
                String names = blocking.stream().map(Contest::getName).collect(java.util.stream.Collectors.joining("、"));
                throw ApiException.conflict("该 OJ 配置仍被比赛「" + names + "」引用，无法删除；请先解绑、归档清理或删除相关比赛");
            }
        }
        ojConfigs.delete(c);
        return Map.of("ok", true);
    }

    @PostMapping("/oj-configs/{configId}/activate")
    @Transactional
    public Map<String, Object> activateOjConfig(@PathVariable Long configId) {
        OjConfig c = requireConfig(configId);
        // R11-A-014 修复：findAllForUpdate 加 PESSIMISTIC_WRITE 锁，
        // 防止并发激活导致多个 active 配置同时存在
        List<OjConfig> all = ojConfigs.findAllForUpdate();
        for (OjConfig oc : all) {
            if (Boolean.TRUE.equals(oc.getIsActive())) {
                oc.setIsActive(false);
                ojConfigs.save(oc);
            }
        }
        c.setIsActive(true);
        ojConfigs.save(c);
        return Map.of("ok", true, "id", c.getId());
    }

    @PostMapping("/oj-configs/{configId}/test")
    public Map<String, Object> testOjConnection(@PathVariable Long configId) {
        OjConfig c = requireConfig(configId);
        return domjudge.testConnection(c.getBaseUrl(), c.getUsername(), c.getPassword());
    }

    // ==================== 账号管理 ====================

    private AccountBatchResponse toBatchResponse(AccountBatch b, List<Account> accs) {
        AccountBatchResponse r = new AccountBatchResponse();
        r.setId(b.getId());
        r.setFormId(b.getFormId());
        r.setPrefix(b.getPrefix());
        r.setPasswordLength(b.getPasswordLength());
        r.setCreatedAt(b.getCreatedAt());
        r.setAccountCount(accs.size());
        r.setPushedCount((int) accs.stream().filter(a -> "pushed".equals(a.getStatus())).count());
        r.setFailedCount((int) accs.stream().filter(a -> "failed".equals(a.getStatus())).count());
        return r;
    }

    private AccountResponse toAccountResponse(Account a) {
        AccountResponse r = new AccountResponse();
        r.setId(a.getId());
        r.setBatchId(a.getBatchId());
        r.setRegistrationId(a.getRegistrationId());
        r.setUsername(a.getUsername());
        r.setPassword(a.getPassword());
        r.setDisplayName(a.getDisplayName());
        r.setStatus(a.getStatus());
        r.setOjConfigId(a.getOjConfigId());
        r.setPushError(a.getPushError());
        r.setPushedAt(a.getPushedAt());
        r.setCreatedAt(a.getCreatedAt());
        return r;
    }

    @GetMapping("/accounts/batches")
    public List<AccountBatchResponse> listBatches(@RequestParam("form_id") Long formId) {
        List<AccountBatchResponse> out = new ArrayList<>();
        for (AccountBatch b : batches.findByFormIdOrderByCreatedAtDesc(formId)) {
            out.add(toBatchResponse(b, accounts.findByBatchIdOrderByIdAsc(b.getId())));
        }
        return out;
    }

    @PostMapping("/accounts/generate")
    @Transactional
    public AccountBatchResponse generateAccounts(@Valid @RequestBody GenerateRequest data) {
        // 存在性 + 冻结双重校验。requireWritable 一并做两件事：
        //   1. 表不存在 → 404（GenerateRequest 的 @NotNull 只挡 null，指向一张已删除的
        //      报名表同样必须拒 —— 否则生成的 batch 关联不到任何报名数据，
        //      运营拿到一个"成功"但永远为空的批次）
        //   2. 表已冻结（随归档比赛冻结）→ 400
        //
        // 第 2 条是 E2E 阶段 5 ADV37 逼出来的：同一张冻结表上
        // POST /api/registrations/forms/{id}/records 和 /import 都正确 400，
        // 比赛级 generate-accounts 也正确 400（ContestAccountService:118-120），
        // 只有这个按 formId 直连的入口漏了守卫 —— 绕过归档冻结批量造账号，
        // 造完还能继续 push 到 OJ。
        RegistrationForm form = formGuard.requireWritable(data.getFormId());
        AccountBatch batch = new AccountBatch();
        batch.setFormId(form.getId());
        batch.setPrefix(data.getPrefix());
        batch.setPasswordLength(data.getPasswordLength());
        batch.setCreatedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        batch = batches.save(batch);

        List<Registration> regs = accountGenerator.getUnassignedRegistrations(form.getId(), batch.getId());
        if (regs.isEmpty()) {
            return toBatchResponse(batch, List.of());
        }
        List<Account> accs = accountGenerator.generateAccountsForBatch(batch, regs);
        return toBatchResponse(batch, accs);
    }

    @GetMapping("/accounts/batch/{batchId}")
    public Map<String, Object> getBatchDetail(@PathVariable Long batchId) {
        AccountBatch batch = batches.findById(batchId)
                .orElseThrow(() -> ApiException.notFound("Batch not found"));
        List<Account> accs = accounts.findByBatchIdOrderByIdAsc(batchId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("batch", toBatchResponse(batch, accs));
        m.put("accounts", accs.stream().map(this::toAccountResponse).toList());
        return m;
    }

    @PostMapping("/accounts/batch/{batchId}/push")
    // 注意：不能加 @Transactional —— 循环内逐账号远程推送，需增量提交。
    // 一旦整体包在事务里，中途 401/403 抛 ApiException 会回滚全部已推送账号状态（B1）。
    public Map<String, Object> pushBatch(@PathVariable Long batchId, @RequestBody PushRequest data) {
        AccountBatch batch = batches.findById(batchId)
                .orElseThrow(() -> ApiException.notFound("Batch not found"));
        OjConfig oj = requireConfig(data.getOjConfigId());
        List<Account> accs = accounts.findByBatchIdAndStatusInOrderByIdAsc(batchId, List.of("pending", "failed"));
        Map<String, Object> results = new LinkedHashMap<>();
        results.put("total", accs.size());
        results.put("pushed", 0);
        results.put("failed", 0);
        results.put("errors", new ArrayList<>());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> errors = (List<Map<String, Object>>) results.get("errors");

        for (Account account : accs) {
            Map<String, Object> result = domjudge.pushSingleAccount(oj.getBaseUrl(), oj.getUsername(), oj.getPassword(), account);
            if (Boolean.TRUE.equals(result.get("ok"))) {
                account.setStatus("pushed");
                account.setPushedAt(LocalDateTime.now());
                account.setPushError(null);
                account.setOjConfigId(oj.getId());
                results.put("pushed", (int) results.get("pushed") + 1);
            } else {
                String err = String.valueOf(result.get("error"));
                account.setStatus("failed");
                account.setPushError(err);
                account.setOjConfigId(oj.getId());
                results.put("failed", (int) results.get("failed") + 1);
                Map<String, Object> e = new LinkedHashMap<>();
                e.put("account_id", account.getId());
                e.put("username", account.getUsername());
                e.put("error", err);
                errors.add(e);
                if (err.contains("HTTP 401") || err.contains("HTTP 403")) {
                    accounts.saveAll(accs);
                    throw new ApiException(401,
                            "Authentication failed: " + err + ". Pushed " + results.get("pushed") + " before failure.");
                }
            }
            accounts.save(account);
        }
        return results;
    }

    @PostMapping("/accounts/{accountId}/push")
    // 远程推送 + 本地落库混合操作，不包长事务（与 pushBatch 同理）
    public Map<String, Object> pushSingle(@PathVariable Long accountId, @RequestBody PushRequest data) {
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        OjConfig oj = requireConfig(data.getOjConfigId());
        Map<String, Object> result = domjudge.pushSingleAccount(oj.getBaseUrl(), oj.getUsername(), oj.getPassword(), account);
        if (Boolean.TRUE.equals(result.get("ok"))) {
            account.setStatus("pushed");
            account.setPushedAt(LocalDateTime.now());
            account.setPushError(null);
            account.setOjConfigId(oj.getId());
        } else {
            account.setStatus("failed");
            account.setPushError(String.valueOf(result.get("error")));
            account.setOjConfigId(oj.getId());
        }
        account = accounts.save(account);
        return Map.of("ok", result.get("ok"), "account", toAccountResponse(account));
    }

    @PostMapping("/accounts/{accountId}/abandon")
    @Transactional
    public Map<String, Object> abandonAccount(@PathVariable Long accountId) {
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> ApiException.notFound("Account not found"));
        // 归档冻结守卫：账号所属批次绑定到一张已被归档比赛引用的表单时，
        // 不允许 abandon —— 与 generate/push-to-oj 同口径（frozen 表不可派生账号，
        // 同样不可改账号状态）。运维清理需要先删比赛（自动解冻）再操作。
        //
        // 为什么不查 contestId 直接关联：Account 没有 contestId 字段，比赛状态
        // 要从 batch.formId 透过来；这里「batch 可能为 null（手写导入数据）」
        // 是另一个边界，本守卫先按 batch.formId 拿值，batch 缺失时按 allow 放行
        // —— 该路径本身没有 frozen 表约束（手写数据不入 freeze 流程）。
        if (account.getBatchId() != null) {
            var batch = batches.findById(account.getBatchId()).orElse(null);
            if (batch != null && batch.getFormId() != null) {
                // formGuard.requireWritable 在 frozen 表上抛 400，与 records/import/generate 同口径
                formGuard.requireWritable(batch.getFormId());
            }
        }
        account.setStatus("abandoned");
        account.setUpdatedAt(LocalDateTime.now());
        accounts.save(account);
        return Map.of("ok", true);
    }

    @GetMapping("/accounts/batch/{batchId}/export")
    public void exportBatchCsv(@PathVariable Long batchId, HttpServletResponse response) throws Exception {
        AccountBatch batch = batches.findById(batchId)
                .orElseThrow(() -> ApiException.notFound("Batch not found"));
        List<Account> accs = accounts.findByBatchIdOrderByIdAsc(batchId);
        StringBuilder sb = new StringBuilder("\uFEFF"); // UTF-8 BOM
        sb.append("username,password,display_name,status\n");
        for (Account a : accs) {
            sb.append(csv(a.getUsername())).append(',')
              .append(csv(a.getPassword())).append(',')
              .append(csv(a.getDisplayName())).append(',')
              .append(csv(a.getStatus())).append('\n');
        }
        response.setContentType("text/csv; charset=utf-8");
        response.setHeader("Content-Disposition", "attachment; filename=accounts_batch_" + batchId + ".csv");
        response.getOutputStream().write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private String csv(String v) {
        String s = v == null ? "" : v;
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }

    // ==================== DOMjudge Proxy API ====================

    private OjConfig requireConfig(Long configId) {
        return ojConfigs.findById(configId)
                .orElseThrow(() -> ApiException.notFound("OJ config not found"));
    }

    private Object proxyGet(Long configId, String path) {
        OjConfig c = requireConfig(configId);
        try {
            return domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(), path, 30);
        } catch (DomjudgeClient.HttpStatusException e) {
            throw upstreamHttpError(e);
        } catch (Exception e) {
            throw badGateway(e);
        }
    }

    @GetMapping("/oj-proxy/{configId}/users")
    public Object proxyUsers(@PathVariable Long configId) {
        return proxyGet(configId, "/api/users");
    }

    @GetMapping("/oj-proxy/{configId}/teams")
    public Object proxyTeams(@PathVariable Long configId,
                             @RequestParam(value = "contest_id", required = false) String contestId) {
        if (contestId != null && !contestId.isBlank()) {
            return proxyGet(configId, "/api/contests/" + contestId + "/teams");
        }
        return proxyGet(configId, "/api/teams");
    }

    @DeleteMapping("/oj-proxy/{configId}/users/{userId}")
    @Transactional
    public Map<String, Object> proxyDeleteUser(@PathVariable Long configId, @PathVariable String userId) {
        OjConfig c = requireConfig(configId);
        // 获取数字 userid
        String userid = userId;
        try {
            Object data = domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(), "/api/users/" + userId, 30);
            if (data instanceof Map<?, ?> m && m.get("userid") != null) {
                userid = String.valueOf(m.get("userid"));
            }
        } catch (Exception e) {
            throw badGateway(e);
        }
        var client = webClientFactory.get(configId, c.getBaseUrl(), c.getUsername(), c.getPassword());
        int uid;
        try {
            uid = Integer.parseInt(userid);
        } catch (NumberFormatException ex) {
            throw ApiException.badRequest("userId 必须是数字: " + userid);
        }
        Map<String, Object> result = client.deleteUser(uid);
        if (!Boolean.TRUE.equals(result.get("ok"))) {
            throw new ApiException(500, String.valueOf(result.getOrDefault("error", "Delete failed")));
        }
        return Map.of("ok", true);
    }

    @DeleteMapping("/oj-proxy/{configId}/teams/{teamId}")
    @Transactional
    public Map<String, Object> proxyDeleteTeam(@PathVariable Long configId, @PathVariable String teamId) {
        OjConfig c = requireConfig(configId);
        String teamid = teamId;
        try {
            Object data = domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(), "/api/teams/" + teamId, 30);
            if (data instanceof Map<?, ?> m && m.get("teamid") != null) {
                teamid = String.valueOf(m.get("teamid"));
            }
        } catch (Exception e) {
            throw badGateway(e);
        }
        var client = webClientFactory.get(configId, c.getBaseUrl(), c.getUsername(), c.getPassword());
        int teamidInt;
        try {
            teamidInt = Integer.parseInt(teamid);
        } catch (NumberFormatException ex) {
            throw ApiException.badRequest("teamId 必须是数字: " + teamid);
        }
        Map<String, Object> result = client.deleteTeam(teamidInt);
        if (!Boolean.TRUE.equals(result.get("ok"))) {
            throw new ApiException(500, String.valueOf(result.getOrDefault("error", "Delete failed")));
        }
        return Map.of("ok", true);
    }

    @PostMapping("/oj-proxy/{configId}/users")
    public Object proxyCreateUser(@PathVariable Long configId, @RequestBody Map<String, Object> payload) {
        OjConfig c = requireConfig(configId);
        try {
            return domjudge.postForm(c.getBaseUrl(), c.getUsername(), c.getPassword(), "/api/users",
                    toStringMap(payload), 30);
        } catch (DomjudgeClient.HttpStatusException e) {
            throw upstreamHttpError(e);
        } catch (Exception e) {
            throw badGateway(e);
        }
    }

    @PostMapping("/oj-proxy/{configId}/teams")
    public Object proxyCreateTeam(@PathVariable Long configId, @RequestBody Map<String, Object> payload) {
        OjConfig c = requireConfig(configId);
        try {
            return domjudge.postForm(c.getBaseUrl(), c.getUsername(), c.getPassword(), "/api/teams",
                    toStringMap(payload), 30);
        } catch (DomjudgeClient.HttpStatusException e) {
            throw upstreamHttpError(e);
        } catch (Exception e) {
            throw badGateway(e);
        }
    }

    @GetMapping("/oj-proxy/{configId}/contests")
    public Object proxyContests(@PathVariable Long configId) {
        return proxyGet(configId, "/api/contests");
    }

    @GetMapping("/oj-proxy/{configId}/categories")
    public Object proxyCategories(@PathVariable Long configId,
                                  @RequestParam(value = "contest_id", required = false) String contestId) {
        OjConfig c = requireConfig(configId);
        try {
            if (contestId != null && !contestId.isBlank()) {
                Object r = domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(),
                        "/api/contests/" + contestId + "/groups", 30);
                return r;
            }
            Object contests = domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(), "/api/contests", 30);
            if (contests instanceof List<?> list) {
                for (Object contest : list) {
                    if (contest instanceof Map<?, ?> cm) {
                        String cid = String.valueOf(cm.get("id"));
                        Object r = domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(),
                                "/api/contests/" + cid + "/groups", 30);
                        return r;
                    }
                }
            }
            throw ApiException.notFound("无法获取分组数据");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw badGateway(e);
        }
    }

    @GetMapping("/oj-proxy/{configId}/organizations")
    public Object proxyOrganizations(@PathVariable Long configId,
                                     @RequestParam(value = "contest_id", required = false) String contestId) {
        OjConfig c = requireConfig(configId);
        try {
            if (contestId != null && !contestId.isBlank()) {
                return domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(),
                        "/api/contests/" + contestId + "/organizations", 30);
            }
            Object contests = domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(), "/api/contests", 30);
            if (contests instanceof List<?> list) {
                for (Object contest : list) {
                    if (contest instanceof Map<?, ?> cm) {
                        String cid = String.valueOf(cm.get("id"));
                        return domjudge.getJson(c.getBaseUrl(), c.getUsername(), c.getPassword(),
                                "/api/contests/" + cid + "/organizations", 30);
                    }
                }
            }
            throw ApiException.notFound("无法获取机构数据");
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw badGateway(e);
        }
    }

    private Map<String, String> toStringMap(Map<String, Object> payload) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : payload.entrySet()) {
            Object v = e.getValue();
            if (v instanceof List<?> list) {
                out.put(e.getKey() + "[]", list.isEmpty() ? "" : String.valueOf(list.get(0)));
            } else {
                out.put(e.getKey(), v == null ? "" : String.valueOf(v));
            }
        }
        return out;
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
