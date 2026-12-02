package com.contesthelper.service;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestProblem;
import com.contesthelper.model.OjConfig;
import com.contesthelper.repository.ContestProblemRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 比赛题目管理服务：支持本地 ZIP 压缩包（Polygon / DOMjudge）上传与 Polygon API 拉取，
 * 自动转换为目标 OJ 格式（如 DOMjudge ICPC Problem Package）并支持一键推送至 OJ。
 */
@Service
public class ContestProblemService {

    private static final Logger log = LoggerFactory.getLogger(ContestProblemService.class);

    /** 经典 ICPC 气球配色循环表 */
    private static final List<String> BALLOON_PALETTE = List.of(
            "#ef4444", "#3b82f6", "#22c55e", "#eab308", "#a855f7",
            "#f97316", "#06b6d4", "#ec4899", "#84cc16", "#6366f1",
            "#14b8a6", "#f43f5e", "#8b5cf6"
    );

    private final AppProperties appProperties;
    private final ContestRepository contests;
    private final OjConfigRepository ojConfigs;
    private final ContestProblemRepository problems;
    private final ProblemPackageConverter converter;
    private final PolygonApiClient polygonApi;
    private final DomjudgeClient domjudge;
    private final ObjectMapper mapper = new ObjectMapper();

    public ContestProblemService(AppProperties appProperties,
                                 ContestRepository contests,
                                 OjConfigRepository ojConfigs,
                                 ContestProblemRepository problems,
                                 ProblemPackageConverter converter,
                                 PolygonApiClient polygonApi,
                                 DomjudgeClient domjudge) {
        this.appProperties = appProperties;
        this.contests = contests;
        this.ojConfigs = ojConfigs;
        this.problems = problems;
        this.converter = converter;
        this.polygonApi = polygonApi;
        this.domjudge = domjudge;
    }

    public Map<String, Object> listProblems(Long contestId) {
        Contest contest = requireContest(contestId);
        String targetOj = resolveTargetOjType(contest);
        boolean canPush = contest.getOjConfigId() != null
                && contest.getOjContestId() != null && !contest.getOjContestId().isBlank()
                && !List.of("finished", "archiving", "archived").contains(contest.getStatus());

        List<ContestProblem> list = problems.findByContestIdOrderByOrdinalAscIdAsc(contestId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("target_oj_type", targetOj);
        out.put("can_push_to_oj", canPush);
        out.put("oj_contest_id", contest.getOjContestId());
        out.put("problems", list.stream().map(this::toMap).toList());
        return out;
    }

    /** 通过压缩包（单个或多个 ZIP）上传题目，自动识别 Polygon/DOMjudge 格式并转换为目标 OJ 格式。 */
    public Map<String, Object> uploadZipFiles(Long contestId, List<MultipartFile> files, boolean autoPush) {
        Contest contest = requireWritableContest(contestId);
        if (files == null || files.isEmpty()) {
            throw ApiException.badRequest("请至少选择一个题目压缩包（.zip）");
        }
        String targetOj = resolveTargetOjType(contest);
        List<Map<String, Object>> uploaded = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (MultipartFile file : files) {
            if (file == null || file.isEmpty()) continue;
            String origName = file.getOriginalFilename() == null ? "problem.zip" : file.getOriginalFilename();
            try {
                byte[] rawBytes = file.getBytes();
                ContestProblem saved = saveConvertedProblem(
                        contest, targetOj, rawBytes, null, null, null, null, null);
                if (autoPush && canPushContest(contest)) {
                    saved = pushProblemToOjInternal(contest, saved);
                }
                uploaded.add(toMap(saved));
            } catch (Exception e) {
                errors.add(origName + "：" + (e.getMessage() == null ? "上传失败" : e.getMessage()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("uploaded_count", uploaded.size());
        out.put("problems", uploaded);
        out.put("errors", errors);
        return out;
    }

    /** 预览 Polygon 比赛中的所有题目列表（contest.problems）。 */
    public List<Map<String, Object>> previewPolygonContest(Long contestId, String baseUrl,
                                                           String apiKey, String apiSecret, String polygonContestId) {
        requireContest(contestId);
        if (polygonContestId == null || polygonContestId.isBlank()) {
            throw ApiException.badRequest("请输入 Polygon 比赛 ID");
        }
        List<PolygonApiClient.PolygonContestProblemItem> items =
                polygonApi.listContestProblems(baseUrl, apiKey, apiSecret, polygonContestId);
        List<Map<String, Object>> out = new ArrayList<>(items.size());
        for (var it : items) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("label", it.label());
            m.put("problem_id", it.problemId());
            m.put("name", it.name());
            m.put("revision", it.revision());
            m.put("owner", it.owner());
            out.add(m);
        }
        return out;
    }

    /** 从 Polygon API 拉取单题或多题完整包并自动转换为目标 OJ 格式。 */
    public Map<String, Object> importFromPolygon(Long contestId, String baseUrl, String apiKey, String apiSecret,
                                                 List<Map<String, String>> items, boolean autoPush) {
        Contest contest = requireWritableContest(contestId);
        if (items == null || items.isEmpty()) {
            throw ApiException.badRequest("请至少指定一个 Polygon 题目 ID");
        }
        String targetOj = resolveTargetOjType(contest);
        List<Map<String, Object>> imported = new ArrayList<>();
        List<String> errors = new ArrayList<>();

        for (Map<String, String> item : items) {
            String pid = item.get("problem_id") == null ? "" : item.get("problem_id").trim();
            String desiredLabel = item.get("label") == null ? null : item.get("label").trim();
            if (pid.isEmpty()) continue;
            try {
                PolygonApiClient.PolygonPackageInfo pkg =
                        polygonApi.findLatestReadyPackage(baseUrl, apiKey, apiSecret, pid);
                byte[] zipBytes = polygonApi.downloadPackage(
                        baseUrl, apiKey, apiSecret, pid, pkg.packageId(), pkg.type());
                ContestProblem saved = saveConvertedProblem(
                        contest, targetOj, zipBytes, "polygon_api", pid, pkg.revision(), desiredLabel, null);
                if ("standard".equalsIgnoreCase(pkg.type())) {
                    List<String> warns = new ArrayList<>(saved.getConversionWarnings() == null ? List.of() : saved.getConversionWarnings());
                    warns.add("当前拉取的是 Polygon Standard 包（不含脚本生成的测试点），建议在 Polygon 构建 Full (Linux) 包后重新拉取");
                    saved.setConversionWarnings(warns);
                    saved = problems.save(saved);
                }
                if (autoPush && canPushContest(contest)) {
                    saved = pushProblemToOjInternal(contest, saved);
                }
                imported.add(toMap(saved));
            } catch (Exception e) {
                errors.add("Polygon #" + pid + "：" + (e.getMessage() == null ? "拉取失败" : e.getMessage()));
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("imported_count", imported.size());
        out.put("problems", imported);
        out.put("errors", errors);
        return out;
    }

    /** 更新题号/题名/气球色/时限/内存/顺序，并自动重新生成目标 OJ 题包。 */
    @Transactional
    public Map<String, Object> updateProblem(Long contestId, Long problemId, Map<String, Object> payload) {
        Contest contest = requireWritableContest(contestId);
        ContestProblem cp = problems.findByContestIdAndId(contestId, problemId)
                .orElseThrow(() -> ApiException.notFound("题目不存在"));

        boolean needRepackage = false;
        if (payload.get("label") != null) {
            String label = String.valueOf(payload.get("label")).trim();
            if (!label.isEmpty() && !label.equals(cp.getLabel())) {
                cp.setLabel(label);
                needRepackage = true;
            }
        }
        if (payload.get("title") != null) {
            String title = String.valueOf(payload.get("title")).trim();
            if (!title.isEmpty() && !title.equals(cp.getTitle())) {
                cp.setTitle(title);
                needRepackage = true;
            }
        }
        if (payload.containsKey("color")) {
            String color = payload.get("color") == null ? null : String.valueOf(payload.get("color")).trim();
            if (!Objects.equals(color, cp.getColor())) {
                cp.setColor(color == null || color.isBlank() ? null : color);
                needRepackage = true;
            }
        }
        if (payload.get("ordinal") instanceof Number n) {
            cp.setOrdinal(Math.max(1, n.intValue()));
        }
        if (payload.get("time_limit_ms") instanceof Number n && n.intValue() > 0) {
            if (!Objects.equals(n.intValue(), cp.getTimeLimitMs())) {
                cp.setTimeLimitMs(n.intValue());
                needRepackage = true;
            }
        }
        if (payload.get("memory_limit_mb") instanceof Number n && n.intValue() > 0) {
            if (!Objects.equals(n.intValue(), cp.getMemoryLimitMb())) {
                cp.setMemoryLimitMb(n.intValue());
                needRepackage = true;
            }
        }

        if (needRepackage && cp.getRawPackagePath() != null) {
            Path rawPath = resolveStoredPath(cp.getRawPackagePath());
            if (Files.exists(rawPath)) {
                String targetOj = resolveTargetOjType(contest);
                ProblemPackageConverter.ConversionResult conv = converter.parseAndConvert(
                        rawPath,
                        new ProblemPackageConverter.ConvertOptions(
                                targetOj, cp.getLabel(), cp.getTitle(), cp.getColor(),
                                cp.getTimeLimitMs(), cp.getMemoryLimitMb()));
                writeProblemArtifacts(contestId, cp.getId(), null, conv);
                cp.setConvertedFormat(conv.targetFormat());
                cp.setConversionWarnings(new ArrayList<>(conv.warnings()));
                if ("synced".equals(cp.getSyncStatus())) {
                    cp.setSyncStatus("pending");
                    cp.setSyncError(null);
                }
            }
        }
        cp.setUpdatedAt(LocalDateTime.now());
        cp = problems.save(cp);
        return toMap(cp);
    }

    /** 推送单道题目（使用已自动转换的 OJ 题包）到 DOMjudge。 */
    public Map<String, Object> pushProblemToOj(Long contestId, Long problemId) {
        Contest contest = requireWritableContest(contestId);
        ContestProblem cp = problems.findByContestIdAndId(contestId, problemId)
                .orElseThrow(() -> ApiException.notFound("题目不存在"));
        ContestProblem updated = pushProblemToOjInternal(contest, cp);
        return toMap(updated);
    }

    /** 一键推送本场所有待同步/失败题目到 OJ。 */
    public Map<String, Object> pushAllToOj(Long contestId, boolean force) {
        Contest contest = requireWritableContest(contestId);
        requirePushableOj(contest);
        List<ContestProblem> all = problems.findByContestIdOrderByOrdinalAscIdAsc(contestId);
        int synced = 0;
        int failed = 0;
        List<String> errors = new ArrayList<>();
        for (ContestProblem cp : all) {
            if (!force && "synced".equals(cp.getSyncStatus())) continue;
            ContestProblem res = pushProblemToOjInternal(contest, cp);
            if ("synced".equals(res.getSyncStatus())) {
                synced++;
            } else {
                failed++;
                errors.add(res.getLabel() + "（" + res.getTitle() + "）：" + res.getSyncError());
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("synced_count", synced);
        out.put("failed_count", failed);
        out.put("errors", errors);
        return out;
    }

    public record DownloadFile(Path path, String filename, String contentType) {}

    public DownloadFile getPackageDownload(Long contestId, Long problemId, String kind) {
        requireContest(contestId);
        ContestProblem cp = problems.findByContestIdAndId(contestId, problemId)
                .orElseThrow(() -> ApiException.notFound("题目不存在"));
        boolean wantSource = "source".equalsIgnoreCase(kind);
        String relPath = wantSource ? cp.getRawPackagePath() : cp.getConvertedPackagePath();
        if (relPath == null || relPath.isBlank()) {
            throw ApiException.notFound("未找到对应的题包文件");
        }
        Path file = resolveStoredPath(relPath);
        if (!Files.exists(file)) {
            throw ApiException.notFound("题包文件已丢失，请重新上传");
        }
        String suffix = wantSource ? "source" : (cp.getConvertedFormat() == null ? "domjudge" : cp.getConvertedFormat());
        String filename = sanitizeFilename(cp.getLabel() + "_" + cp.getShortName() + "_" + suffix) + ".zip";
        return new DownloadFile(file, filename, "application/zip");
    }

    public DownloadFile getStatementPdf(Long contestId, Long problemId) {
        requireContest(contestId);
        ContestProblem cp = problems.findByContestIdAndId(contestId, problemId)
                .orElseThrow(() -> ApiException.notFound("题目不存在"));
        Path pdf = problemDir(contestId, cp.getId()).resolve("statement.pdf");
        if (!Files.exists(pdf)) {
            throw ApiException.notFound("该题目不包含 PDF 题面");
        }
        String filename = sanitizeFilename(cp.getLabel() + "_" + cp.getShortName()) + ".pdf";
        return new DownloadFile(pdf, filename, "application/pdf");
    }

    @Transactional
    public void deleteProblem(Long contestId, Long problemId) {
        requireWritableContest(contestId);
        ContestProblem cp = problems.findByContestIdAndId(contestId, problemId)
                .orElseThrow(() -> ApiException.notFound("题目不存在"));
        problems.delete(cp);
        deleteDirectoryQuietly(problemDir(contestId, problemId));
    }

    // ==================== 内部实现 ====================

    private ContestProblem saveConvertedProblem(Contest contest, String targetOj, byte[] rawZipBytes,
                                                String explicitSourceType, String polygonProblemId,
                                                Integer polygonRevision, String desiredLabel, String desiredColor) {
        List<ContestProblem> existingList = problems.findByContestIdOrderByOrdinalAscIdAsc(contest.getId());
        ContestProblem existing = (polygonProblemId != null && !polygonProblemId.isBlank())
                ? problems.findByContestIdAndPolygonProblemId(contest.getId(), polygonProblemId).orElse(null)
                : null;

        int ordinal = existing != null ? existing.getOrdinal()
                : existingList.stream().mapToInt(p -> p.getOrdinal() == null ? 0 : p.getOrdinal()).max().orElse(0) + 1;
        String label = (desiredLabel != null && !desiredLabel.isBlank())
                ? desiredLabel
                : (existing != null ? existing.getLabel() : nextAvailableLabel(existingList));
        String color = (desiredColor != null && !desiredColor.isBlank())
                ? desiredColor
                : (existing != null && existing.getColor() != null
                    ? existing.getColor()
                    : BALLOON_PALETTE.get((ordinal - 1) % BALLOON_PALETTE.size()));

        ProblemPackageConverter.ConversionResult conv = converter.parseAndConvert(
                rawZipBytes,
                new ProblemPackageConverter.ConvertOptions(targetOj, label, null, color, null, null));

        String sourceType = explicitSourceType != null
                ? explicitSourceType
                : ("polygon".equals(conv.detectedFormat()) ? "zip_polygon" : "zip_domjudge");

        LocalDateTime now = LocalDateTime.now();
        ContestProblem cp = existing != null ? existing : new ContestProblem();
        cp.setContestId(contest.getId());
        cp.setLabel(label);
        cp.setOrdinal(ordinal);
        cp.setShortName(truncate(conv.shortName(), 100));
        cp.setTitle(truncate(conv.title(), 255));
        cp.setColor(color);
        cp.setSourceType(sourceType);
        if (polygonProblemId != null && !polygonProblemId.isBlank()) {
            cp.setPolygonProblemId(polygonProblemId);
        }
        if (polygonRevision != null) {
            cp.setPolygonRevision(polygonRevision);
        }
        cp.setTimeLimitMs(conv.timeLimitMs());
        cp.setMemoryLimitMb(conv.memoryLimitMb());
        cp.setSampleCount(conv.sampleCount());
        cp.setSecretCount(conv.secretCount());
        cp.setCheckerType(conv.checkerType());
        cp.setInteractive(conv.interactive());
        cp.setHasStatementPdf(conv.hasStatementPdf());
        cp.setConvertedFormat(conv.targetFormat());
        cp.setConversionWarnings(new ArrayList<>(conv.warnings()));
        cp.setSyncStatus("pending");
        cp.setSyncError(null);
        if (cp.getCreatedAt() == null) cp.setCreatedAt(now);
        cp.setUpdatedAt(now);
        cp = problems.saveAndFlush(cp);

        writeProblemArtifacts(contest.getId(), cp.getId(), rawZipBytes, conv);
        String relBase = contest.getId() + "/problems/" + cp.getId();
        cp.setRawPackagePath(relBase + "/source.zip");
        cp.setConvertedPackagePath(relBase + "/" + conv.targetFormat() + ".zip");
        return problems.save(cp);
    }

    private ContestProblem pushProblemToOjInternal(Contest contest, ContestProblem cp) {
        OjConfig ojConfig = requirePushableOj(contest);
        if (!"domjudge".equalsIgnoreCase(ojConfig.getOjType())) {
            throw ApiException.badRequest("当前 OJ 类型 (" + ojConfig.getOjType() + ") 暂不支持自动推送题包");
        }
        Path convertedPath = resolveStoredPath(cp.getConvertedPackagePath());
        if (!Files.exists(convertedPath)) {
            throw ApiException.badRequest("转换后的 OJ 题包不存在，请重新上传");
        }
        String baseUrl = OjScoreboardDomjudge.normalizeBaseUrl(ojConfig.getBaseUrl());
        String apiPath = "/api/v4/contests/" + contest.getOjContestId().trim() + "/problems";
        try {
            byte[] zipBytes = Files.readAllBytes(convertedPath);
            Map<String, String> extra = new LinkedHashMap<>();
            if (cp.getOjProblemId() != null && !cp.getOjProblemId().isBlank()) {
                extra.put("problem", cp.getOjProblemId().trim());
            }
            String zipFilename = sanitizeFilename(
                    (contest.getPrefix() == null || contest.getPrefix().isBlank() ? "c" + contest.getId() : contest.getPrefix())
                            + "_p" + cp.getId() + "_" + cp.getShortName()) + ".zip";
            HttpResponse<String> resp = domjudge.postMultipartWithFields(
                    baseUrl, ojConfig.getUsername(), ojConfig.getPassword(),
                    apiPath, "zip", zipFilename,
                    zipBytes, "application/zip", extra, 120);
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                String remoteId = parseDomjudgeProblemId(resp.body(), cp.getOjProblemId());
                if (remoteId != null && !remoteId.isBlank()) {
                    cp.setOjProblemId(remoteId);
                }
                cp.setSyncStatus("synced");
                cp.setSyncError(null);
                cp.setSyncedAt(LocalDateTime.now());
            } else {
                String detail = resp.body() == null ? ("HTTP " + resp.statusCode()) : resp.body();
                cp.setSyncStatus("failed");
                cp.setSyncError(truncate("HTTP " + resp.statusCode() + ": " + detail, 950));
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log.warn("[ContestProblem] 推送题目到 DOMjudge 失败 contestId={} problemId={}", contest.getId(), cp.getId(), e);
            cp.setSyncStatus("failed");
            cp.setSyncError(truncate("推送异常: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()), 950));
        }
        cp.setUpdatedAt(LocalDateTime.now());
        return problems.save(cp);
    }

    private String parseDomjudgeProblemId(String body, String fallback) {
        if (body == null || body.isBlank()) return fallback;
        String trimmed = body.trim();
        try {
            Object parsed = mapper.readValue(trimmed, Object.class);
            if (parsed instanceof Map<?, ?> m) {
                Object pid = m.get("problem_id") != null ? m.get("problem_id") : m.get("id");
                if (pid != null && !String.valueOf(pid).isBlank()) return String.valueOf(pid);
            } else if (parsed instanceof String s && !s.isBlank()) {
                return s;
            } else if (parsed instanceof Number n) {
                return String.valueOf(n);
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private void writeProblemArtifacts(Long contestId, Long problemId, byte[] rawZipBytes,
                                       ProblemPackageConverter.ConversionResult conv) {
        Path dir = problemDir(contestId, problemId);
        try {
            Files.createDirectories(dir);
            if (rawZipBytes != null) {
                Files.write(dir.resolve("source.zip"), rawZipBytes);
            }
            Files.write(dir.resolve(conv.targetFormat() + ".zip"), conv.convertedZipBytes());
            if (conv.statementPdfBytes() != null) {
                Files.write(dir.resolve("statement.pdf"), conv.statementPdfBytes());
            }
        } catch (IOException e) {
            throw new RuntimeException("保存题包文件失败", e);
        }
    }

    private Path problemDir(Long contestId, Long problemId) {
        return appProperties.dataDirPath().resolve(String.valueOf(contestId))
                .resolve("problems").resolve(String.valueOf(problemId));
    }

    private Path resolveStoredPath(String relPath) {
        return appProperties.dataDirPath().resolve(relPath).normalize();
    }

    private Contest requireContest(Long contestId) {
        return contests.findById(contestId).orElseThrow(() -> ApiException.notFound("比赛不存在"));
    }

    private Contest requireWritableContest(Long contestId) {
        Contest c = requireContest(contestId);
        if (List.of("finished", "archiving", "archived").contains(c.getStatus())) {
            throw ApiException.badRequest("比赛已结束或已归档，题目管理只读");
        }
        return c;
    }

    private boolean canPushContest(Contest contest) {
        return contest.getOjConfigId() != null
                && contest.getOjContestId() != null && !contest.getOjContestId().isBlank()
                && !List.of("finished", "archiving", "archived").contains(contest.getStatus());
    }

    private OjConfig requirePushableOj(Contest contest) {
        if (contest.getOjConfigId() == null) {
            throw ApiException.badRequest("比赛未关联 OJ 实例，请先在「概览」中配置 OJ");
        }
        if (contest.getOjContestId() == null || contest.getOjContestId().isBlank()) {
            throw ApiException.badRequest("比赛尚未同步正赛 ID 到 DOMjudge，请先在「概览」中同步比赛");
        }
        return ojConfigs.findById(contest.getOjConfigId())
                .orElseThrow(() -> ApiException.badRequest("关联的 OJ 配置不存在"));
    }

    private String resolveTargetOjType(Contest contest) {
        if (contest.getOjConfigId() == null) return "domjudge";
        return ojConfigs.findById(contest.getOjConfigId())
                .map(OjConfig::getOjType)
                .filter(s -> s != null && !s.isBlank())
                .orElse("domjudge");
    }

    private static String nextAvailableLabel(List<ContestProblem> existing) {
        Set<String> used = new HashSet<>();
        for (ContestProblem p : existing) {
            if (p.getLabel() != null) used.add(p.getLabel().trim().toUpperCase(Locale.ROOT));
        }
        for (int i = 0; i < 702; i++) {
            String candidate = indexToLabel(i);
            if (!used.contains(candidate)) return candidate;
        }
        return "P" + (existing.size() + 1);
    }

    private static String indexToLabel(int idx) {
        StringBuilder sb = new StringBuilder();
        int n = idx + 1;
        while (n > 0) {
            n--;
            sb.insert(0, (char) ('A' + (n % 26)));
            n /= 26;
        }
        return sb.toString();
    }

    private Map<String, Object> toMap(ContestProblem p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.getId());
        m.put("contest_id", p.getContestId());
        m.put("label", p.getLabel());
        m.put("ordinal", p.getOrdinal());
        m.put("short_name", p.getShortName());
        m.put("title", p.getTitle());
        m.put("color", p.getColor());
        m.put("source_type", p.getSourceType());
        m.put("polygon_problem_id", p.getPolygonProblemId());
        m.put("polygon_revision", p.getPolygonRevision());
        m.put("time_limit_ms", p.getTimeLimitMs());
        m.put("memory_limit_mb", p.getMemoryLimitMb());
        m.put("sample_count", p.getSampleCount());
        m.put("secret_count", p.getSecretCount());
        m.put("checker_type", p.getCheckerType());
        m.put("interactive", Boolean.TRUE.equals(p.getInteractive()));
        m.put("has_statement_pdf", Boolean.TRUE.equals(p.getHasStatementPdf()));
        m.put("converted_format", p.getConvertedFormat());
        m.put("conversion_warnings", p.getConversionWarnings() == null ? List.of() : p.getConversionWarnings());
        m.put("oj_problem_id", p.getOjProblemId());
        m.put("sync_status", p.getSyncStatus());
        m.put("sync_error", p.getSyncError());
        m.put("synced_at", p.getSyncedAt() == null ? null : p.getSyncedAt().toString());
        m.put("created_at", p.getCreatedAt() == null ? null : p.getCreatedAt().toString());
        m.put("updated_at", p.getUpdatedAt() == null ? null : p.getUpdatedAt().toString());
        return m;
    }

    private static String sanitizeFilename(String raw) {
        String s = raw == null ? "problem" : raw.replaceAll("[^a-zA-Z0-9_\\-\\u4e00-\\u9fff]+", "_");
        return s.isBlank() ? "problem" : s;
    }

    private static String truncate(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static void deleteDirectoryQuietly(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }
}
