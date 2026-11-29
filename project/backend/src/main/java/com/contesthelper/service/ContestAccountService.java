package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.*;

/**
 * 比赛账号生成服务 — 对应 services/contest_account.py。
 * 为报名选手生成带前缀的账号（正赛 + 热身赛两套）。
 */
@Service
public class ContestAccountService {

    private final ContestRepository contests;
    private final RegistrationFormRepository forms;
    private final RegistrationRepository registrations;
    private final SeatAssignmentRepository seatAssignments;
    private final ContestAccountRepository contestAccounts;
    private final PushTaskService pushTasks;

    public ContestAccountService(ContestRepository contests,
                                 RegistrationFormRepository forms,
                                 RegistrationRepository registrations,
                                 SeatAssignmentRepository seatAssignments,
                                 ContestAccountRepository contestAccounts, PushTaskService pushTasks) {
        this.contests = contests;
        this.forms = forms;
        this.registrations = registrations;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
        this.pushTasks = pushTasks;
    }

    /**
     * 获取已有账号的最大序号（用于续接）— 对应 get_max_account_index。
     * 从 username 中解析序号，格式为 {prefix}{序号:03d}。
     */
    public int getMaxAccountIndex(Long contestId, String prefix) {
        return getMaxAccountIndex(contestId, prefix, null);
    }

    public int getMaxAccountIndex(Long contestId, String prefix, String accountType) {
        int maxIndex = 0;
        int prefixLen = prefix.length();
        List<ContestAccount> list = accountType == null
                ? contestAccounts.findByContestId(contestId)
                : contestAccounts.findByContestIdAndAccountType(contestId, accountType);
        for (ContestAccount acc : list) {
            String username = acc.getUsername();
            if (username != null && username.startsWith(prefix)) {
                try {
                    int idx = Integer.parseInt(username.substring(prefixLen));
                    if (idx > maxIndex) {
                        maxIndex = idx;
                    }
                } catch (NumberFormatException | IndexOutOfBoundsException e) {
                    // 跳过无法解析的序号
                }
            }
        }
        return maxIndex;
    }

    /**
     * 获取未生成指定类型账号的报名选手（不依赖座位分配）— 对应 get_ungenerated_registrations。
     */
    public List<Registration> getUngeneratedRegistrations(Long contestId, Long formId, String accountType) {
        // 已生成该类型账号的 registration_id 集合
        Set<Long> generatedRegIds =
                new HashSet<>(contestAccounts.findRegistrationIdsByContestIdAndAccountType(contestId, accountType));
        // 获取该报名表的所有报名记录
        List<Registration> registrations = this.registrations.findByFormIdOrderByIdAsc(formId);
        List<Registration> result = new ArrayList<>();
        for (Registration r : registrations) {
            if (!generatedRegIds.contains(r.getId())) {
                result.add(r);
            }
        }
        return result;
    }

    /**
     * 从报名数据中按字段 key 或 label 提取值 — 对应 extract_field。
     * formFields 格式: [{"key": "name", "label": "姓名"}, ...]，data 格式: {"name": "张三", ...}。
     */
    public static String extractField(Map<String, Object> data, List<Map<String, Object>> formFields, String fieldName) {
        for (Map<String, Object> field : formFields) {
            Object label = field.get("label");
            Object key = field.get("key");
            if (fieldName.equals(String.valueOf(label)) || fieldName.equals(String.valueOf(key))) {
                Object v = data.get(String.valueOf(key));
                return v == null ? "" : String.valueOf(v);
            }
        }
        return "";
    }

    /**
     * 为比赛中已分配座位但未生成账号的选手生成两套账号 — 对应 generate_contest_accounts。
     *
     * <p>- 正赛账号：用户名 {prefix}{序号:03d}，密码随机生成
     * <p>- 热身赛账号：用户名 {prefix}w{序号:03d}，密码=用户名
     *
     * <p>两套独立检测，已有正赛账号但没有热身赛的选手也会补生成热身赛账号。
     *
     * @return {"generated_count": int, "errors": list[str]} — 业务可恢复错误（部分账号生成失败等）走 errors list
     * @throws ApiException 404 — 比赛或关联报名表不存在（结构性错误，必须前置抛）
     */
    @Transactional
    public Map<String, Object> generateContestAccounts(Long contestId) {
        return generateContestAccounts(contestId, null);
    }

    /**
     * 带密码长度覆盖的版本（spec 2.4 §8.4：UI 可选 password_length 6-20）。
     * preflight 校验全部前置抛 ApiException，业务可恢复错误仍走 errors list。
     */
    @Transactional
    public Map<String, Object> generateContestAccounts(Long contestId, Integer passwordLength) {
        Contest contest = contests.findLockedById(contestId)
            .orElseThrow(() -> ApiException.notFound("比赛不存在"));
        if (pushTasks.hasRunningPush(contestId)) throw ApiException.conflict("账号正在同步，请完成后再生成增量账号");
        // Round 11 / R11-B-06 + 已知 R10/A-11 修正：守卫补 archiving + frozen 两个状态
        // - finished/archived：比赛已结束/已归档（已知）
        // - archiving：归档流程中（OJ cleanup 异步期间），状态从 finished→archived 中间态
        //   之前守卫漏 archiving 实测 generate 可返回 200（generated_count=0 假绿）
        // - frozen：比赛封榜后，应禁止派生账号改写 displayName，否则破坏已推送的
        //   user/team 对应关系，下一轮 push 会重建/删除 DOMjudge 已锁定的 user
        if (List.of("archiving", "frozen", "finished", "archived").contains(contest.getStatus())) {
            throw ApiException.badRequest("归档中/已封榜/已结束/已归档的比赛不能生成账号");
        }
        if (passwordLength != null) {
            if (passwordLength < 6 || passwordLength > 20) {
                throw ApiException.badRequest("密码长度必须在 6-20 之间");
            }
            if (passwordLength != contest.getPasswordLength()) {
                contest.setPasswordLength(passwordLength);
                contests.save(contest);
            }
        }

        // 获取报名表字段定义（用于提取学校和姓名）
        RegistrationForm form = forms.findById(contest.getFormId())
            .orElseThrow(() -> ApiException.notFound("关联的报名表不存在"));

        List<Map<String, Object>> formFields = castFieldList(form.getFields());
        List<String> errors = new ArrayList<>();
        int totalGenerated = 0;

        // 预查询座位分配映射（registration_id → SeatAssignment）
        Map<Long, SeatAssignment> seatMap = new HashMap<>();
        for (SeatAssignment sa : seatAssignments.findByContestIdAndRegistrationIdIsNotNull(contestId)) {
            seatMap.put(sa.getRegistrationId(), sa);
        }

        // --- 生成正赛账号 ---
        String contestPrefix = contest.getPrefix();
        int contestMax = getMaxAccountIndex(contestId, contestPrefix, "contest");
        List<Registration> ungeneratedContest =
                getUngeneratedRegistrations(contestId, contest.getFormId(), "contest");

        // R11-B-08 + R11-B-30 修复：构造好全部 ContestAccount 后 saveAll() 一次入库。
        // 配合 application.yml 的 hibernate.jdbc.batch_size=50，PG 把这些 INSERT
        // 合并为 ~N/50 批 JDBC 操作，避免单条循环触发 N 次 INSERT 与连接池占用。
        int counter = contestMax + 1;
        List<ContestAccount> contestBatch = new ArrayList<>();
        for (Registration registration : ungeneratedContest) {
            String displayName = buildDisplayName(registration.getData() == null ? new HashMap<>() : registration.getData(), formFields);
            String username = String.format("%s%03d", contestPrefix, counter);

            SeatAssignment seatAssignment = seatMap.get(registration.getId());

            contestBatch.add(ContestAccount.builder()
                    .contestId(contestId)
                    .registrationId(registration.getId())
                    .seatAssignmentId(seatAssignment == null ? null : seatAssignment.getId())
                    .accountType("contest")
                    .username(username)
                    .password(AccountGenerator.generatePassword(contest.getPasswordLength() == null ? 10 : contest.getPasswordLength()))
                    .displayName(displayName)
                    .pushStatus("pending")
                    .createdAt(LocalDateTime.now())
                    .build());
            counter++;
        }
        if (!contestBatch.isEmpty()) {
            contestAccounts.saveAll(contestBatch);
            totalGenerated += contestBatch.size();
        }

        // --- 生成热身赛账号 ---
        if ("running".equals(contest.getStatus()) || (contest.getWarmupStartTime() == null && contest.getOjWarmupId() == null)) return result(totalGenerated, errors);
        String warmupPrefix = contest.getPrefix() + "-";
        int warmupMax = getMaxAccountIndex(contestId, warmupPrefix, "warmup");
        List<Registration> ungeneratedWarmup =
                getUngeneratedRegistrations(contestId, contest.getFormId(), "warmup");

        counter = warmupMax + 1;
        List<ContestAccount> warmupBatch = new ArrayList<>();
        for (Registration registration : ungeneratedWarmup) {
            String displayName = buildDisplayName(registration.getData() == null ? new HashMap<>() : registration.getData(), formFields);
            String username = String.format("%s%03d", warmupPrefix, counter);

            SeatAssignment seatAssignment = seatMap.get(registration.getId());

            warmupBatch.add(ContestAccount.builder()
                    .contestId(contestId)
                    .registrationId(registration.getId())
                    .seatAssignmentId(seatAssignment == null ? null : seatAssignment.getId())
                    .accountType("warmup")
                    .username(username)
                    .password(username)
                    .displayName(displayName)
                    .pushStatus("pending")
                    .createdAt(LocalDateTime.now())
                    .build());
            counter++;
        }
        if (!warmupBatch.isEmpty()) {
            contestAccounts.saveAll(warmupBatch);
            totalGenerated += warmupBatch.size();
        }

        return result(totalGenerated, errors);
    }

    /** 从报名数据构建 display_name — 对应 _build_display_name */
    private String buildDisplayName(Map<String, Object> regData, List<Map<String, Object>> formFields) {
        return displayName(regData, new ArrayList<>(formFields));
    }

    public static String displayName(Map<String, Object> data, List<Object> fields) {
        List<Map<String, Object>> definitions = new ArrayList<>();
        for (Object field : fields) if (field instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked") Map<String, Object> definition = (Map<String, Object>) map;
            definitions.add(definition);
        }
        String school = extractField(data, definitions, "学校"), name = extractField(data, definitions, "姓名");
        if (!school.isBlank() && !name.isBlank()) return school + "-" + name;
        if (!name.isBlank()) return name;
        if (!school.isBlank()) return school;
        return definitions.stream().map(f -> data.get(String.valueOf(f.get("key"))))
                .filter(Objects::nonNull).map(String::valueOf).findFirst().orElse("");
    }

    /** 将 JSON 存储的字段定义（List<Object> of Map）转为 List<Map<String,Object>> */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> castFieldList(List<Object> fields) {
        if (fields == null) {
            return List.of();
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Object o : fields) {
            if (o instanceof Map) {
                out.add((Map<String, Object>) o);
            }
        }
        return out;
    }

    private Map<String, Object> result(int generatedCount, List<String> errors) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("generated_count", generatedCount);
        m.put("errors", errors);
        return m;
    }
}
