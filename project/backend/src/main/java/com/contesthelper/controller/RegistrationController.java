package com.contesthelper.controller;

import com.contesthelper.dto.*;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
import com.contesthelper.service.RegistrationFormGuard;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.io.ByteArrayOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

/**
 * 报名管理 API — 对应 routers/registration.py。
 */
@RestController
@RequestMapping("/api/registrations")
public class RegistrationController {

    private final RegistrationFormRepository forms;
    private final RegistrationRepository records;
    private final FieldTemplateRepository templates;
    private final ContestRepository contests;
    private final SeatAssignmentRepository seatAssignments;
    private final ContestAccountRepository contestAccounts;
    private final GroupRoomMappingRepository groupMappings;
    /** 冻结守卫：所有报名表写入口统一经它，避免逐个端点写守卫漏掉一个 */
    private final RegistrationFormGuard formGuard;
    private final com.contesthelper.service.PushTaskService pushTasks;

    public RegistrationController(RegistrationFormRepository forms,
                                  RegistrationRepository records,
                                  FieldTemplateRepository templates,
                                  ContestRepository contests,
                                  SeatAssignmentRepository seatAssignments,
                                  ContestAccountRepository contestAccounts,
                                  GroupRoomMappingRepository groupMappings,
                                  RegistrationFormGuard formGuard, com.contesthelper.service.PushTaskService pushTasks) {
        this.formGuard = formGuard;
        this.pushTasks = pushTasks;
        this.forms = forms;
        this.records = records;
        this.templates = templates;
        this.contests = contests;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
        this.groupMappings = groupMappings;
    }

    // 内置模板已下架（2026-10-03）：保留种子框架但 BUILTIN_TEMPLATES 留空，listTemplates 不再自调种子。
    private static final List<Map<String, Object>> BUILTIN_TEMPLATES = List.of();

    private static Map<String, Object> field(String key, String label, String type, boolean required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("type", type);
        m.put("required", required);
        return m;
    }

    /** 内置模板已停用 — 仅保留空实现，未来恢复时只需填充 BUILTIN_TEMPLATES 并取消 listTemplates 中的调用。 */
    public void seedBuiltinTemplates() {
        // no-op
    }

    // ============ 辅助函数 ============

    /** FieldDef 完整键集（Python FieldDef 模型声明字段，序列化时缺失置默认值） */
    private static final List<String> FIELD_DEF_KEYS =
            List.of("key", "label", "type", "required", "maxLength", "min", "max", "options");

    /**
     * 补齐字段定义的完整键集（缺失置默认值），与 Python FieldDef 模型序列化行为一致。
     * 存储层（Hibernate JSON / 种子 Map）可能缺少可选键，读取时必须规范化。
     */
    @SuppressWarnings("unchecked")
    private List<Object> normalizeFieldDefs(List<Object> fields) {
        if (fields == null) {
            return new ArrayList<>();
        }
        List<Object> out = new ArrayList<>(fields.size());
        for (Object f : fields) {
            if (f instanceof Map<?, ?> raw) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.putAll((Map<String, Object>) raw);
                m.putIfAbsent("key", null);
                m.putIfAbsent("label", null);
                m.putIfAbsent("type", null);
                m.putIfAbsent("required", false);
                m.putIfAbsent("maxLength", null);
                m.putIfAbsent("min", null);
                m.putIfAbsent("max", null);
                m.putIfAbsent("options", null);
                out.add(m);
            } else {
                out.add(f);
            }
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private FormResponse formToResponse(RegistrationForm form, long recordCount,
                                        List<String> sources, Map<String, Object> sourceCounts) {
        FormResponse r = new FormResponse();
        r.setId(form.getId());
        r.setName(form.getName());
        r.setFields(normalizeFieldDefs(form.getFields()));
        r.setSourceGroups(form.getSourceGroups() == null ? new HashMap<>() : new HashMap<>(form.getSourceGroups()));
        r.setStarredGroups(normalizeStarredGroups(form.getStarredGroups()));
        r.setSourceCounts(sourceCounts == null ? new HashMap<>() : sourceCounts);
        r.setCreatedAt(form.getCreatedAt());
        r.setUpdatedAt(form.getUpdatedAt());
        r.setRecordCount(recordCount);
        r.setSources(sources == null ? new ArrayList<>() : sources);
        // 冻结状态透出，前端据此禁用编辑入口。
        //
        // 必须走 findFrozenFlag 标量投影（DB 真值），**不能**用 form.isFrozen()：
        // 定向 UPDATE（freezeIfNotFrozen）不刷新 Hibernate 一级缓存，
        // 同一事务/同一 session 里先归档冻结再走本映射时，实体上的 frozen
        // 仍是冻结前的 false → 已冻结的表被报成未冻结，前端不禁用编辑入口，
        // 用户点进去才吃 400。守卫 requireWritable 早就改用标量投影了，
        // 响应映射这里曾漏掉，是同一个坑的另一半。
        r.setFrozen(Boolean.TRUE.equals(forms.findFrozenFlag(form.getId())));
        return r;
    }

    private RegistrationResponse recordToResponse(Registration rec) {
        RegistrationResponse r = new RegistrationResponse();
        r.setId(rec.getId());
        r.setFormId(rec.getFormId());
        r.setSource(rec.getSource() == null ? "" : rec.getSource());
        r.setData(rec.getData() == null ? new HashMap<>() : rec.getData());
        r.setCreatedAt(rec.getCreatedAt());
        r.setUpdatedAt(rec.getUpdatedAt());
        return r;
    }

    /** 验证记录数据是否符合字段定义 — 对应 _validate_record_data */
    @SuppressWarnings("unchecked")
    private List<String> validateRecordData(List<Object> fields, Map<String, Object> data) {
        List<String> errors = new ArrayList<>();
        for (Object f : fields) {
            Map<String, Object> field = (Map<String, Object>) f;
            String key = (String) field.get("key");
            Object required = field.getOrDefault("required", false);
            Object value = data.get(key);
            if (Boolean.TRUE.equals(required) && (value == null || String.valueOf(value).isBlank())) {
                errors.add("字段 '" + field.get("label") + "' 为必填项");
            }
        }
        return errors;
    }

    /** 删除报名记录前，清理关联比赛中的座位分配和账号 — 对应 _cascade_cleanup_registrations */
    @Transactional
    public Map<String, Object> cascadeCleanupRegistrations(Long formId, List<Long> registrationIds) {
        if (registrationIds == null || registrationIds.isEmpty()) {
            return Map.of("contests_affected", 0, "seats_cleared", 0, "accounts_cleared", 0);
        }
        List<Contest> contestList = contests.findByFormId(formId);
        if (contestList.isEmpty()) {
            return Map.of("contests_affected", 0, "seats_cleared", 0, "accounts_cleared", 0);
        }
        List<Long> contestIds = contestList.stream().map(Contest::getId).toList();
        int accountsCleared = contestAccounts.deleteByContestIdInAndRegistrationIdIn(contestIds, registrationIds);
        int seatsCleared = seatAssignments.deleteByContestIdInAndRegistrationIdIn(contestIds, registrationIds);
        return Map.of("contests_affected", contestList.size(),
                "seats_cleared", seatsCleared, "accounts_cleared", accountsCleared);
    }

    /** 清理不再有报名人的 GroupRoomMapping — 对应 _cleanup_empty_group_mappings */
    @Transactional
    public void cleanupEmptyGroupMappings(Long formId) {
        List<Contest> contestList = contests.findByFormId(formId);
        if (contestList.isEmpty()) {
            return;
        }
        RegistrationForm form = forms.findById(formId).orElse(null);
        if (form == null) {
            return;
        }
        Map<String, Object> sourceGroups = form.getSourceGroups();
        Set<String> activeGroups = sourceGroups == null ? Set.of()
                : sourceGroups.values().stream().map(String::valueOf).collect(Collectors.toSet());
        if (activeGroups.isEmpty()) {
            activeGroups = Set.of("__default__");
        }
        for (Contest c : contestList) {
            groupMappings.deleteByContestIdAndGroupNameNotIn(c.getId(), activeGroups);
        }
    }

    // ============ 报名表 CRUD ============

    @PostMapping("/forms")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public FormResponse createForm(@Valid @RequestBody FormCreate payload) {
        List<String> keys = payload.getFields().stream().map(FieldDefSchema::getKey).toList();
        if (new HashSet<>(keys).size() != keys.size()) {
            throw ApiException.badRequest("字段 key 不能重复");
        }
        RegistrationForm form = new RegistrationForm();
        form.setName(payload.getName());
        form.setFields(new ArrayList<>(payload.getFields()));
        form.setCreatedAt(LocalDateTime.now());
        form.setUpdatedAt(LocalDateTime.now());
        form = forms.save(form);
        return formToResponse(form, 0, null, null);
    }

    @GetMapping("/forms")
    public List<FormResponse> listForms() {
        List<RegistrationForm> all = forms.findAllByOrderByIdDesc();
        List<FormResponse> out = new ArrayList<>();
        for (RegistrationForm form : all) {
            long count = records.countByFormId(form.getId());
            List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
            Map<String, Object> sourceCounts = records.countBySource(form.getId());
            out.add(formToResponse(form, count, sources, sourceCounts));
        }
        return out;
    }

    @GetMapping("/forms/{formId}")
    public FormResponse getForm(@PathVariable Long formId) {
        // 读端点：冻结表**允许读**（冻结只挡写）。冻结后仍要能查看/导出历史。
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
        long count = records.countByFormId(form.getId());
        List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
        Map<String, Object> sourceCounts = records.countBySource(form.getId());
        return formToResponse(form, count, sources, sourceCounts);
    }

    @PutMapping("/forms/{formId}")
    @Transactional
    public FormResponse updateForm(@PathVariable Long formId, @Valid @RequestBody FormUpdate payload) {
        // 冻结守卫：表被归档比赛冻结时拒绝一切写操作
        RegistrationForm form = formGuard.requireWritable(formId);
        formGuard.assertDestructiveChangeAllowed(formId);
        if (payload.getName() != null) {
            form.setName(payload.getName());
        }
        if (payload.getFields() != null) {
            List<String> keys = payload.getFields().stream().map(FieldDefSchema::getKey).toList();
            if (new HashSet<>(keys).size() != keys.size()) {
                throw ApiException.badRequest("字段 key 不能重复");
            }
            List<Registration> existingRows = records.findByFormIdOrderByIdAsc(formId);
            Set<String> newKeys = new HashSet<>(keys);
            var fieldMapper = new com.fasterxml.jackson.databind.ObjectMapper();
            List<Object> definitions = payload.getFields().stream()
                    .map(f -> fieldMapper.convertValue(f, Map.class)).map(f -> (Object) f).toList();
            for (Registration row : existingRows) {
                if (!newKeys.containsAll(row.getData().keySet())) {
                    throw ApiException.conflict("已有报名数据的字段不能删除或改 key，请先迁移记录");
                }
                if (!validateRecordData(definitions, row.getData()).isEmpty()) {
                    throw ApiException.conflict("新字段规则不兼容已有报名记录，请先补齐数据");
                }
            }
            form.setFields(new ArrayList<>(payload.getFields()));
        }
        form.setUpdatedAt(LocalDateTime.now());
        form = forms.save(form);
        long count = records.countByFormId(form.getId());
        List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
        Map<String, Object> sourceCounts = records.countBySource(form.getId());
        return formToResponse(form, count, sources, sourceCounts);
    }

    @DeleteMapping("/forms/{formId}")
    @Transactional
    public void deleteForm(@PathVariable Long formId) {
        // 冻结守卫：表被归档比赛冻结时拒绝一切写操作（含删除）
        RegistrationForm form = formGuard.requireWritable(formId);
        // 删除前必须确认没有比赛在用这张表。原先的过滤条件把 finished 当成
        // "不占用"，与现在的占用语义 {preparing,running,finished,archiving} 冲突：
        // finished 比赛还在读这张表（报表/报名数），删掉等于让它的历史失真。
        var users = formGuard.findOccupyingContests(formId);
        if (!users.isEmpty()) {
            throw ApiException.badRequest("该报名表正被比赛使用（" + formGuard.describe(users)
                    + "），不能删除");
        }
        records.deleteByFormId(formId);
        forms.delete(form);
    }

    // ============ 报名记录 CRUD ============

    @GetMapping("/forms/{formId}/records")
    public List<RegistrationResponse> listRecords(@PathVariable Long formId) {
        forms.findById(formId).orElseThrow(() -> ApiException.notFound("报名表不存在"));
        return records.findByFormIdOrderByIdAsc(formId).stream().map(this::recordToResponse).toList();
    }

    @PostMapping("/forms/{formId}/records")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public RegistrationResponse createRecord(@PathVariable Long formId, @Valid @RequestBody RegistrationCreate payload) {
        // 冻结守卫：表被归档比赛冻结时拒绝一切写操作
        RegistrationForm form = formGuard.requireWritable(formId);
        List<String> errors = validateRecordData(form.getFields(), payload.getData());
        if (!errors.isEmpty()) {
            throw ApiException.badRequest(String.join("; ", errors));
        }
        Registration rec = new Registration();
        rec.setFormId(formId);
        rec.setData(payload.getData());
        rec.setSource(payload.getSource() == null ? "" : payload.getSource());
        rec.setCreatedAt(LocalDateTime.now());
        rec.setUpdatedAt(LocalDateTime.now());
        rec = records.save(rec);
        return recordToResponse(rec);
    }

    @PatchMapping("/forms/{formId}/records/{recordId}")
    @Transactional
    public RegistrationResponse updateRecord(@PathVariable Long formId, @PathVariable Long recordId,
                                             @RequestBody RegistrationUpdate payload) {
        // 冻结守卫：原实现直接按 recordId 查，不经过 forms，冻结表也拦不住
        RegistrationForm form = formGuard.requireWritable(formId);
        Registration rec = records.findByFormIdAndId(formId, recordId)
                .orElseThrow(() -> ApiException.notFound("记录不存在"));
        Map<String, Object> merged = new HashMap<>(rec.getData());
        if (payload.getData() != null) {
            merged.putAll(payload.getData());
        }
        List<String> errors = validateRecordData(form.getFields(), merged);
        if (!errors.isEmpty()) throw ApiException.badRequest(String.join("; ", errors));
        String display = com.contesthelper.service.ContestAccountService.displayName(merged, form.getFields());
        String previousDisplay = com.contesthelper.service.ContestAccountService.displayName(rec.getData(), form.getFields());
        String schoolKey = com.contesthelper.service.ContestPushService.findSchoolKey(form.getFields());
        boolean remoteChanged = !Objects.equals(display, previousDisplay)
                || (schoolKey != null && !Objects.equals(merged.get(schoolKey), rec.getData().get(schoolKey)));
        // Serialize dirtying the account with reservation of a background synchronization.
        for (Contest contest : contests.findByFormId(formId)) {
            contests.findLockedById(contest.getId()).orElseThrow(() -> ApiException.notFound("比赛不存在"));
            if (remoteChanged && pushTasks.hasRunningPush(contest.getId())) throw ApiException.conflict("账号正在同步，请完成后再修改姓名或学校");
            if (!remoteChanged) continue;
            for (ContestAccount account : contestAccounts.findByContestIdAndRegistrationIdIn(contest.getId(), List.of(recordId))) {
                account.setPushStatus("pending");
                account.setPushError(null);
                account.setDisplayName(display);
                contestAccounts.save(account);
            }
        }
        rec.setData(merged);
        rec.setUpdatedAt(LocalDateTime.now());
        rec = records.save(rec);
        return recordToResponse(rec);
    }

    @DeleteMapping("/forms/{formId}/records")
    @Transactional
    public Map<String, Object> deleteRecords(@PathVariable Long formId, @Valid @RequestBody BulkDeleteRequest payload) {
        // 冻结守卫：原实现直接删 records，完全绕过 forms，冻结表也拦不住
        formGuard.requireWritable(formId);
        formGuard.assertDestructiveChangeAllowed(formId);
        assertSafeToRemoveRegistrations(formId, payload.getIds());
        Map<String, Object> cleanup = cascadeCleanupRegistrations(formId, payload.getIds());
        int deleted = records.deleteByFormIdAndIdIn(formId, payload.getIds());
        Map<String, Object> out = new HashMap<>();
        out.put("deleted_records", deleted);
        out.putAll(cleanup);
        return out;
    }

    @DeleteMapping("/forms/{formId}/source/{source}")
    @Transactional
    public FormResponse deleteBySource(@PathVariable Long formId, @PathVariable String source) {
        // 冻结守卫：表被归档比赛冻结时拒绝一切写操作
        RegistrationForm form = formGuard.requireWritable(formId);
        formGuard.assertDestructiveChangeAllowed(formId);
        List<Long> regIds = records.findIdsByFormIdAndSource(formId, source);
        assertSafeToRemoveRegistrations(formId, regIds);
        cascadeCleanupRegistrations(formId, regIds);
        records.deleteByFormIdAndSource(formId, source);
        if (form.getSourceGroups() != null && form.getSourceGroups().containsKey(source)) {
            Map<String, Object> newGroups = new HashMap<>(form.getSourceGroups());
            newGroups.remove(source);
            form.setSourceGroups(newGroups);
            pruneStarredGroups(form);
        }
        cleanupEmptyGroupMappings(formId);
        form = forms.save(form);
        long count = records.countByFormId(form.getId());
        List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
        Map<String, Object> sourceCounts = records.countBySource(form.getId());
        return formToResponse(form, count, sources, sourceCounts);
    }

    /**
     * 校验待删除的报名记录不会撞上正在运行的 OJ 推送，也不会在 OJ 侧留下孤儿账号。
     */
    private void assertSafeToRemoveRegistrations(Long formId, List<Long> registrationIds) {
        if (registrationIds == null || registrationIds.isEmpty()) {
            return;
        }
        for (Contest owner : contests.findByFormId(formId)) {
            contests.findLockedById(owner.getId());
            if (pushTasks != null && pushTasks.hasRunningPush(owner.getId())) {
                throw ApiException.conflict("比赛「" + owner.getName() + "」正在推送账号，请等待推送结束后再删除报名记录");
            }
            List<ContestAccount> linked = contestAccounts.findByContestIdAndRegistrationIdIn(owner.getId(), registrationIds);
            boolean hasRemoteAccount = linked.stream()
                    .anyMatch(a -> "pushed".equals(a.getPushStatus()) || "pushing".equals(a.getPushStatus()));
            if (hasRemoteAccount) {
                throw ApiException.conflict("所选记录已在比赛「" + owner.getName() + "」中推送到 OJ，不能直接删除报名记录（否则 OJ 会残留孤儿队伍）；请先清理 OJ 账号或原地修改信息");
            }
        }
    }

    @PutMapping("/forms/{formId}/source-group")
    @Transactional
    public FormResponse setSourceGroup(@PathVariable Long formId, @RequestBody Map<String, Object> payload) {
        // 冻结守卫：表被归档比赛冻结时拒绝一切写操作
        RegistrationForm form = formGuard.requireWritable(formId);
        String source = String.valueOf(payload.getOrDefault("source", ""));
        String group = String.valueOf(payload.getOrDefault("group", ""));
        if (source.isEmpty()) {
            throw ApiException.badRequest("source 不能为空");
        }
        Map<String, Object> groups = new HashMap<>(form.getSourceGroups());
        if (!group.isEmpty()) {
            groups.put(source, group);
        } else {
            groups.remove(source);
        }
        if (!java.util.Objects.equals(groups.get(source), form.getSourceGroups().get(source))) {
            Set<Long> affected = records.findByFormIdAndSourceOrderByIdAsc(formId, source).stream()
                    .map(Registration::getId).collect(Collectors.toSet());
            for (Contest owner : contests.findByFormId(formId)) {
                if (contestAccounts.findByContestId(owner.getId()).stream().anyMatch(a -> affected.contains(a.getRegistrationId()))
                        || seatAssignments.findByContestId(owner.getId()).stream().anyMatch(a -> affected.contains(a.getRegistrationId()))) {
                    throw ApiException.conflict("该来源已生成账号或排座，不能直接改变分组，请先清理派生数据");
                }
            }
        }
        form.setSourceGroups(groups);
        pruneStarredGroups(form);
        form.setUpdatedAt(LocalDateTime.now());
        cleanupEmptyGroupMappings(formId);
        form = forms.save(form);
        long count = records.countByFormId(form.getId());
        List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
        Map<String, Object> sourceCounts = records.countBySource(form.getId());
        return formToResponse(form, count, sources, sourceCounts);
    }

    /** 设置报名表中某个组别是否为打星组（不计正式排名与奖牌，DOMjudge 同步为独立 sortorder） */
    @PutMapping("/forms/{formId}/group-starred")
    @Transactional
    public FormResponse setGroupStarred(@PathVariable Long formId, @RequestBody Map<String, Object> payload) {
        RegistrationForm form = formGuard.requireWritable(formId);
        String group = String.valueOf(payload.getOrDefault("group", "")).trim();
        if (group.isEmpty()) {
            throw ApiException.badRequest("group 不能为空");
        }
        Set<String> existingGroups = form.getSourceGroups() == null ? Set.of()
                : form.getSourceGroups().values().stream()
                .filter(Objects::nonNull)
                .map(v -> String.valueOf(v).trim())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        if (!existingGroups.contains(group)) {
            throw ApiException.badRequest("组别「" + group + "」不存在于当前报名表的来源分组中");
        }
        boolean starred = Boolean.TRUE.equals(payload.get("starred"))
                || "true".equalsIgnoreCase(String.valueOf(payload.get("starred")));
        LinkedHashSet<String> next = new LinkedHashSet<>(normalizeStarredGroups(form.getStarredGroups()));
        if (starred) {
            next.add(group);
        } else {
            next.remove(group);
        }
        form.setStarredGroups(new ArrayList<>(next));
        form.setUpdatedAt(LocalDateTime.now());
        form = forms.save(form);
        long count = records.countByFormId(form.getId());
        List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
        Map<String, Object> sourceCounts = records.countBySource(form.getId());
        return formToResponse(form, count, sources, sourceCounts);
    }

    private static List<String> normalizeStarredGroups(List<String> raw) {
        if (raw == null || raw.isEmpty()) return new ArrayList<>();
        LinkedHashSet<String> dedup = new LinkedHashSet<>();
        for (String s : raw) {
            if (s != null && !s.isBlank()) {
                dedup.add(s.trim());
            }
        }
        return new ArrayList<>(dedup);
    }

    private static void pruneStarredGroups(RegistrationForm form) {
        List<String> current = normalizeStarredGroups(form.getStarredGroups());
        if (current.isEmpty()) {
            form.setStarredGroups(new ArrayList<>());
            return;
        }
        Set<String> active = form.getSourceGroups() == null ? Set.of()
                : form.getSourceGroups().values().stream()
                .filter(Objects::nonNull)
                .map(v -> String.valueOf(v).trim())
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
        current.removeIf(g -> !active.contains(g));
        form.setStarredGroups(current);
    }

    @PostMapping("/forms/{formId}/import")
    @Transactional
    public BulkImportResponse importRecords(@PathVariable Long formId, @Valid @RequestBody BulkImportRequest payload) {
        // 冻结守卫：表被归档比赛冻结时拒绝一切写操作
        RegistrationForm form = formGuard.requireWritable(formId);
        // Validate the entire candidate import BEFORE any destructive replacement.
        List<String> importErrors = new ArrayList<>();
        int rowNumber = 0;
        for (Map<String, Object> row : payload.getRecords()) {
            rowNumber++;
            for (String error : validateRecordData(form.getFields(), row)) {
                importErrors.add("第 " + rowNumber + " 行：" + error);
            }
        }
        if (!importErrors.isEmpty()) throw ApiException.badRequest(String.join("; ", importErrors));
        List<Long> oldIds = records.findIdsByFormIdAndSource(formId, payload.getSource());
        int oldCount = oldIds.size();
        if (!"append".equals(payload.getMode()) && oldCount > 0) {
            formGuard.assertDestructiveChangeAllowed(formId);
            Set<Long> oldIdSet = new HashSet<>(oldIds);
            for (Contest owner : contests.findByFormId(formId)) {
                contests.findLockedById(owner.getId());
                if (pushTasks != null && pushTasks.hasRunningPush(owner.getId())) {
                    throw ApiException.conflict("比赛「" + owner.getName() + "」正在推送账号，请完成后再覆盖导入");
                }
                boolean usedByAccount = contestAccounts.findByContestId(owner.getId()).stream()
                        .anyMatch(a -> a.getRegistrationId() != null && oldIdSet.contains(a.getRegistrationId()));
                boolean usedBySeat = seatAssignments.findByContestId(owner.getId()).stream()
                        .anyMatch(s -> s.getRegistrationId() != null && oldIdSet.contains(s.getRegistrationId()));
                if (usedByAccount || usedBySeat) {
                    throw ApiException.conflict("此来源已经用于账号或排位，不能覆盖重建报名身份；请在原记录上修正信息或追加新选手");
                }
            }
            cascadeCleanupRegistrations(formId, oldIds);
            records.deleteByFormIdAndSource(formId, payload.getSource());
        }
        int success = 0;
        int failed = 0;
        List<Map<String, Object>> errors = new ArrayList<>();
        int idx = 1;
        for (Map<String, Object> recordData : payload.getRecords()) {
            List<String> validationErrors = validateRecordData(form.getFields(), recordData);
            if (!validationErrors.isEmpty()) {
                failed++;
                Map<String, Object> e = new HashMap<>();
                e.put("row", idx);
                e.put("message", String.join("; ", validationErrors));
                errors.add(e);
            } else {
                Registration rec = new Registration();
                rec.setFormId(formId);
                rec.setSource(payload.getSource());
                rec.setData(recordData);
                rec.setCreatedAt(LocalDateTime.now());
                rec.setUpdatedAt(LocalDateTime.now());
                records.save(rec);
                success++;
            }
            idx++;
        }
        BulkImportResponse resp = new BulkImportResponse();
        resp.setSuccessCount(success);
        resp.setErrorCount(failed);
        resp.setReplaced(!"append".equals(payload.getMode()) && oldCount > 0);
        resp.setOldCount(oldCount);
        resp.setErrors(errors);
        return resp;
    }

    @GetMapping("/forms/{formId}/export")
    public void exportRecords(@PathVariable Long formId,
                              @RequestParam(required = false) String source,
                              HttpServletResponse response) throws Exception {
        // 读端点：导出冻结表的历史数据是归档比赛的正常用途，必须允许
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
        List<Registration> recs;
        if (source != null && !source.isBlank()) {
            recs = records.findByFormIdAndSourceOrderByIdAsc(formId, source);
        } else {
            recs = records.findByFormIdOrderByIdAsc(formId);
        }
        Workbook wb = new XSSFWorkbook();
        String sheetName = (source != null && !source.isBlank() ? source : form.getName());
        if (sheetName.length() > 31) {
            sheetName = sheetName.substring(0, 31);
        }
        Sheet ws = wb.createSheet(sheetName);
        List<Object> fields = form.getFields();
        Row header = ws.createRow(0);
        int col = 0;
        for (Object f : fields) {
            @SuppressWarnings("unchecked")
            Map<String, Object> field = (Map<String, Object>) f;
            header.createCell(col++).setCellValue(String.valueOf(field.getOrDefault("label", "")));
        }
        int rowIdx = 1;
        for (Registration rec : recs) {
            Row r = ws.createRow(rowIdx++);
            col = 0;
            for (Object f : fields) {
                @SuppressWarnings("unchecked")
                Map<String, Object> field = (Map<String, Object>) f;
                Object val = rec.getData().get(String.valueOf(field.get("key")));
                r.createCell(col++).setCellValue(val == null ? "" : String.valueOf(val));
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        wb.write(out);
        wb.close();
        String filename = (source != null && !source.isBlank() ? source : form.getName()) + ".xlsx";
        String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        response.setContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        response.setHeader("Content-Disposition", "attachment; filename*=UTF-8''" + encoded);
        response.getOutputStream().write(out.toByteArray());
    }

    @GetMapping("/forms/{formId}/records/by-source/{source}")
    public List<RegistrationResponse> listRecordsBySource(@PathVariable Long formId, @PathVariable String source) {
        forms.findById(formId).orElseThrow(() -> ApiException.notFound("报名表不存在"));
        return records.findByFormIdAndSourceOrderByIdAsc(formId, source).stream()
                .map(this::recordToResponse).toList();
    }

    // ============ 模板 CRUD ============

    @GetMapping("/templates")
    public List<TemplateResponse> listTemplates() {
        // 内置模板已下架（2026-10-03）：不再自动种子，仅返回用户自建模板
        return templates.findAllByOrderByIsBuiltinDescIdAsc().stream().map(t -> {
            TemplateResponse r = new TemplateResponse();
            r.setId(t.getId());
            r.setName(t.getName());
            r.setFields(normalizeFieldDefs(t.getFields()));
            r.setBuiltin(Boolean.TRUE.equals(t.getIsBuiltin()));
            r.setCreatedAt(t.getCreatedAt());
            return r;
        }).toList();
    }

    @PostMapping("/templates")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public TemplateResponse createTemplate(@Valid @RequestBody TemplateCreate payload) {
        FieldTemplate t = new FieldTemplate();
        t.setName(payload.getName());
        t.setFields(new ArrayList<>(payload.getFields()));
        t.setIsBuiltin(false);
        t.setCreatedAt(LocalDateTime.now());
        t = templates.save(t);
        TemplateResponse r = new TemplateResponse();
        r.setId(t.getId());
        r.setName(t.getName());
        r.setFields(normalizeFieldDefs(t.getFields()));
        r.setBuiltin(false);
        r.setCreatedAt(t.getCreatedAt());
        return r;
    }

    @PutMapping("/templates/{templateId}")
    @Transactional
    public TemplateResponse updateTemplate(@PathVariable Long templateId, @Valid @RequestBody TemplateCreate payload) {
        FieldTemplate t = templates.findById(templateId)
                .orElseThrow(() -> ApiException.notFound("模板不存在"));
        t.setName(payload.getName());
        t.setFields(new ArrayList<>(payload.getFields()));
        t = templates.save(t);
        TemplateResponse r = new TemplateResponse();
        r.setId(t.getId());
        r.setName(t.getName());
        r.setFields(normalizeFieldDefs(t.getFields()));
        r.setBuiltin(Boolean.TRUE.equals(t.getIsBuiltin()));
        r.setCreatedAt(t.getCreatedAt());
        return r;
    }

    @DeleteMapping("/templates/{templateId}")
    @Transactional
    public void deleteTemplate(@PathVariable Long templateId) {
        FieldTemplate t = templates.findById(templateId)
                .orElseThrow(() -> ApiException.notFound("模板不存在"));
        templates.delete(t);
    }
}
