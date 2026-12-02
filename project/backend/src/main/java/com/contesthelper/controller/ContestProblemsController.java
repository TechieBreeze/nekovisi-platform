package com.contesthelper.controller;

import com.contesthelper.service.ContestProblemService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 比赛题目管理路由（支持压缩包上传与 Polygon 拉取，自动转换为目标 OJ 题包格式并同步到 OJ）。
 */
@RestController
@RequestMapping("/api/contests/{contestId}/problems")
public class ContestProblemsController {

    private final ContestProblemService service;

    public ContestProblemsController(ContestProblemService service) {
        this.service = service;
    }

    @GetMapping
    public Map<String, Object> list(@PathVariable Long contestId) {
        return service.listProblems(contestId);
    }

    @PostMapping(value = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> upload(
            @PathVariable Long contestId,
            @RequestParam("files") List<MultipartFile> files,
            @RequestParam(name = "auto_push", defaultValue = "false") boolean autoPush) {
        return service.uploadZipFiles(contestId, files, autoPush);
    }

    @PostMapping("/polygon/contest-preview")
    public Map<String, Object> previewPolygonContest(
            @PathVariable Long contestId,
            @RequestBody Map<String, Object> payload) {
        String baseUrl = str(payload.get("base_url"));
        String apiKey = str(payload.get("api_key"));
        String apiSecret = str(payload.get("api_secret"));
        String polygonContestId = str(payload.get("polygon_contest_id"));
        List<Map<String, Object>> items = service.previewPolygonContest(
                contestId, baseUrl, apiKey, apiSecret, polygonContestId);
        return Map.of("problems", items);
    }

    @PostMapping("/polygon/import")
    public Map<String, Object> importFromPolygon(
            @PathVariable Long contestId,
            @RequestBody Map<String, Object> payload) {
        String baseUrl = str(payload.get("base_url"));
        String apiKey = str(payload.get("api_key"));
        String apiSecret = str(payload.get("api_secret"));
        boolean autoPush = Boolean.TRUE.equals(payload.get("auto_push"))
                || "true".equalsIgnoreCase(String.valueOf(payload.get("auto_push")));

        List<Map<String, String>> items = new ArrayList<>();
        if (payload.get("items") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Map<?, ?> m) {
                    Map<String, String> entry = new LinkedHashMap<>();
                    entry.put("problem_id", str(m.get("problem_id")));
                    if (m.get("label") != null) entry.put("label", str(m.get("label")));
                    items.add(entry);
                }
            }
        } else if (payload.get("problem_id") != null) {
            Map<String, String> single = new LinkedHashMap<>();
            single.put("problem_id", str(payload.get("problem_id")));
            if (payload.get("label") != null) single.put("label", str(payload.get("label")));
            items.add(single);
        }
        return service.importFromPolygon(contestId, baseUrl, apiKey, apiSecret, items, autoPush);
    }

    @PatchMapping("/{problemId}")
    public Map<String, Object> update(
            @PathVariable Long contestId,
            @PathVariable Long problemId,
            @RequestBody Map<String, Object> payload) {
        return service.updateProblem(contestId, problemId, payload);
    }

    @PostMapping("/{problemId}/push")
    public Map<String, Object> pushSingle(@PathVariable Long contestId, @PathVariable Long problemId) {
        return service.pushProblemToOj(contestId, problemId);
    }

    @PostMapping("/push-all")
    public Map<String, Object> pushAll(
            @PathVariable Long contestId,
            @RequestParam(defaultValue = "false") boolean force) {
        return service.pushAllToOj(contestId, force);
    }

    @GetMapping("/{problemId}/download")
    public ResponseEntity<Resource> download(
            @PathVariable Long contestId,
            @PathVariable Long problemId,
            @RequestParam(defaultValue = "converted") String kind) {
        ContestProblemService.DownloadFile df = service.getPackageDownload(contestId, problemId, kind);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(df.filename(), StandardCharsets.UTF_8).build());
        return ResponseEntity.ok()
                .headers(headers)
                .contentType(MediaType.parseMediaType(df.contentType()))
                .body(new FileSystemResource(df.path()));
    }

    @GetMapping("/{problemId}/statement")
    public ResponseEntity<Resource> statement(@PathVariable Long contestId, @PathVariable Long problemId) {
        ContestProblemService.DownloadFile df = service.getStatementPdf(contestId, problemId);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentDisposition(ContentDisposition.inline()
                .filename(df.filename(), StandardCharsets.UTF_8).build());
        return ResponseEntity.ok()
                .headers(headers)
                .contentType(MediaType.APPLICATION_PDF)
                .body(new FileSystemResource(df.path()));
    }

    @DeleteMapping("/{problemId}")
    public Map<String, Object> delete(@PathVariable Long contestId, @PathVariable Long problemId) {
        service.deleteProblem(contestId, problemId);
        return Map.of("ok", true);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
