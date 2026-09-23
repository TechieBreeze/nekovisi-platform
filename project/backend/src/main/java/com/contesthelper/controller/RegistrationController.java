package com.contesthelper.controller;

import com.contesthelper.dto.*;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.*;
import com.contesthelper.repository.*;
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

    public RegistrationController(RegistrationFormRepository forms,
                                  RegistrationRepository records,
                                  FieldTemplateRepository templates,
                                  ContestRepository contests,
                                  SeatAssignmentRepository seatAssignments,
                                  ContestAccountRepository contestAccounts,
                                  GroupRoomMappingRepository groupMappings) {
        this.forms = forms;
        this.records = records;
        this.templates = templates;
        this.contests = contests;
        this.seatAssignments = seatAssignments;
        this.contestAccounts = contestAccounts;
        this.groupMappings = groupMappings;
    }

    // ============ 内置模板种子数据 ============

    private static final List<Map<String, Object>> BUILTIN_TEMPLATES = List.of(
            Map.of(
                    "name", "ICPC 三人队伍",
                    "fields", List.of(
                            field("team_name", "队名", "text", true),
                            field("member1_name", "队员1姓名", "text", true),
                            field("member1_id", "队员1学号", "text", true),
                            field("member1_school", "队员1学校", "text", true),
                            field("member2_name", "队员2姓名", "text", true),
                            field("member2_id", "队员2学号", "text", true),
                            field("member2_school", "队员2学校", "text", true),
                            field("member3_name", "队员3姓名", "text", true),
                            field("member3_id", "队员3学号", "text", true),
                            field("member3_school", "队员3学校", "text", true))),
            Map.of(
                    "name", "个人赛",
                    "fields", List.of(
                            field("name", "姓名", "text", true),
                            field("student_id", "学号", "text", true),
                            field("school", "学校", "text", true),
                            field("grade", "年级", "number", false),
                            field("contact", "联系方式", "text", false))));

    private static Map<String, Object> field(String key, String label, String type, boolean required) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("key", key);
        m.put("label", label);
        m.put("type", type);
        m.put("required", required);
        return m;
    }

    /** 确保内置模板存在 — 对应 seed_builtin_templates。
     *  注意：此方法由同类内 listTemplates() 自调用，@Transactional 经 Spring AOP 代理不生效，
     *  故不加注解（S5）；依赖 Repository 的独立事务即可。 */
    public void seedBuiltinTemplates() {
        long existing = templates.countByIsBuiltinTrue();
        if (existing == 0) {
            for (Map<String, Object> tpl : BUILTIN_TEMPLATES) {
                FieldTemplate t = new FieldTemplate();
                t.setName((String) tpl.get("name"));
                t.setFields((List<Object>) tpl.get("fields"));
                t.setIsBuiltin(true);
                t.setCreatedAt(LocalDateTime.now());
                templates.save(t);
            }
        }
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
        r.setSourceCounts(sourceCounts == null ? new HashMap<>() : sourceCounts);
        r.setCreatedAt(form.getCreatedAt());
        r.setUpdatedAt(form.getUpdatedAt());
        r.setRecordCount(recordCount);
        r.setSources(sources == null ? new ArrayList<>() : sources);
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
            if (Boolean.TRUE.equals(required) && (value == null || "".equals(value))) {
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
        int seatsCleared = seatAssignments.deleteByContestIdInAndRegistrationIdIn(contestIds, registrationIds);
        int accountsCleared = contestAccounts.deleteByContestIdInAndRegistrationIdIn(contestIds, registrationIds);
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
            out.add(formToResponse(form, count, sources, null));
        }
        return out;
    }

    @GetMapping("/forms/{formId}")
    public FormResponse getForm(@PathVariable Long formId) {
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
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
        if (payload.getName() != null) {
            form.setName(payload.getName());
        }
        if (payload.getFields() != null) {
            List<String> keys = payload.getFields().stream().map(FieldDefSchema::getKey).toList();
            if (new HashSet<>(keys).size() != keys.size()) {
                throw ApiException.badRequest("字段 key 不能重复");
            }
            form.setFields(new ArrayList<>(payload.getFields()));
        }
        form.setUpdatedAt(LocalDateTime.now());
        form = forms.save(form);
        long count = records.countByFormId(form.getId());
        return formToResponse(form, count, null, null);
    }

    @DeleteMapping("/forms/{formId}")
    @Transactional
    public void deleteForm(@PathVariable Long formId) {
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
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
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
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
        Registration rec = records.findByFormIdAndId(formId, recordId)
                .orElseThrow(() -> ApiException.notFound("记录不存在"));
        Map<String, Object> merged = new HashMap<>(rec.getData());
        if (payload.getData() != null) {
            merged.putAll(payload.getData());
        }
        rec.setData(merged);
        rec.setUpdatedAt(LocalDateTime.now());
        rec = records.save(rec);
        return recordToResponse(rec);
    }

    @DeleteMapping("/forms/{formId}/records")
    @Transactional
    public Map<String, Object> deleteRecords(@PathVariable Long formId, @RequestBody BulkDeleteRequest payload) {
        Map<String, Object> cleanup = cascadeCleanupRegistrations(formId, payload.getIds());
        int deleted = records.deleteByFormIdAndIdIn(formId, payload.getIds());
        Map<String, Object> out = new HashMap<>();
        out.put("deleted_records", deleted);
        out.putAll(cleanup);
        return out;
    }

    @DeleteMapping("/forms/{formId}/source/{source}")
    @Transactional
    public Map<String, Object> deleteBySource(@PathVariable Long formId, @PathVariable String source) {
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
        List<Long> regIds = records.findIdsByFormIdAndSource(formId, source);
        Map<String, Object> cleanup = cascadeCleanupRegistrations(formId, regIds);
        records.deleteByFormIdAndSource(formId, source);
        if (form.getSourceGroups() != null && form.getSourceGroups().containsKey(source)) {
            Map<String, Object> newGroups = new HashMap<>(form.getSourceGroups());
            newGroups.remove(source);
            form.setSourceGroups(newGroups);
        }
        cleanupEmptyGroupMappings(formId);
        forms.save(form);
        Map<String, Object> out = new HashMap<>();
        out.put("deleted_records", regIds.size());
        out.putAll(cleanup);
        return out;
    }

    @PutMapping("/forms/{formId}/source-group")
    @Transactional
    public FormResponse setSourceGroup(@PathVariable Long formId, @RequestBody Map<String, Object> payload) {
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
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
        form.setSourceGroups(groups);
        form.setUpdatedAt(LocalDateTime.now());
        cleanupEmptyGroupMappings(formId);
        form = forms.save(form);
        long count = records.countByFormId(form.getId());
        List<String> sources = records.findDistinctNonEmptySourceByFormId(form.getId());
        return formToResponse(form, count, sources, null);
    }

    @PostMapping("/forms/{formId}/import")
    @Transactional
    public BulkImportResponse importRecords(@PathVariable Long formId, @Valid @RequestBody BulkImportRequest payload) {
        RegistrationForm form = forms.findById(formId)
                .orElseThrow(() -> ApiException.notFound("报名表不存在"));
        List<Long> oldIds = records.findIdsByFormIdAndSource(formId, payload.getSource());
        int oldCount = oldIds.size();
        if (oldCount > 0) {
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
        resp.setReplaced(oldCount > 0);
        resp.setOldCount(oldCount);
        resp.setErrors(errors);
        return resp;
    }

    @GetMapping("/forms/{formId}/export")
    public void exportRecords(@PathVariable Long formId,
                              @RequestParam(required = false) String source,
                              HttpServletResponse response) throws Exception {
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
        seedBuiltinTemplates();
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
