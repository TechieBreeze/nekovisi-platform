package com.contesthelper.controller;

import com.contesthelper.config.AppProperties;
import com.contesthelper.exception.ApiException;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 文件管理 API — 对应 routers/files.py。
 */
@RestController
@RequestMapping("/api/files")
public class FilesController {

    private final AppProperties props;

    public FilesController(AppProperties props) {
        this.props = props;
    }

    /** 安全解析路径，防止路径遍历 — 对应 safe_resolve */
    private Path safeResolve(Path baseDir, String relativePath) {
        if (relativePath != null && relativePath.contains("\u0000")) {
            throw ApiException.badRequest("非法路径");
        }
        String rp = relativePath == null ? "" : relativePath;
        // 先 toAbsolutePath 再 normalize，确保相对数据目录下的 ".." 被正确消解
        Path resolved = baseDir.resolve(rp).toAbsolutePath().normalize();
        if (!resolved.startsWith(baseDir.toAbsolutePath().normalize())) {
            throw ApiException.badRequest("非法路径");
        }
        return resolved;
    }

    /** 递归扫描目录 — 对应 _scan_dir */
    private List<Map<String, Object>> scanDir(Path baseDir, Path currentDir) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Path> entries;
        try (var stream = Files.list(currentDir)) {
            entries = stream.sorted(Comparator
                    .comparing((Path p) -> Files.isDirectory(p) ? 0 : 1)
                    .thenComparing(p -> p.getFileName().toString().toLowerCase()))
                    .collect(Collectors.toList());
        } catch (IOException e) {
            return nodes;
        }
        for (Path entry : entries) {
            String relative = baseDir.relativize(entry).toString().replace("\\", "/");
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("name", entry.getFileName().toString());
            node.put("path", relative);
            if (Files.isDirectory(entry)) {
                node.put("is_dir", true);
                node.put("children", scanDir(baseDir, entry));
            } else {
                node.put("is_dir", false);
                try {
                    node.put("size", Files.size(entry));
                } catch (IOException e) {
                    node.put("size", 0);
                }
            }
            nodes.add(node);
        }
        return nodes;
    }

    /** 根据扩展名返回 MIME 类型 — 对应 _get_media_type */
    private String getMediaType(String filename) {
        int dot = filename.lastIndexOf('.');
        String ext = dot >= 0 ? filename.substring(dot + 1).toLowerCase() : "";
        return switch (ext) {
            case "pdf" -> "application/pdf";
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            case "svg" -> "image/svg+xml";
            case "md", "markdown", "txt" -> "text/plain; charset=utf-8";
            case "json" -> "application/json";
            case "html" -> "text/html";
            case "css" -> "text/css";
            case "js" -> "text/javascript";
            default -> "application/octet-stream";
        };
    }

    @GetMapping("/tree")
    public List<Map<String, Object>> getFileTree() {
        Path filesDir = props.filesDir();
        return scanDir(filesDir, filesDir);
    }

    /** 清洗上传文件名：取 basename，拒绝空字节 / .. / 绝对路径 / 空名（B2 路径穿越防护） */
    private String sanitizeFilename(String filename) {
        if (filename == null) {
            return "upload";
        }
        if (filename.indexOf('\u0000') >= 0) {
            throw ApiException.badRequest("文件名不合法");
        }
        String base = Paths.get(filename).getFileName().toString();
        if (base.isBlank() || ".".equals(base) || "..".equals(base)) {
            throw ApiException.badRequest("文件名不合法");
        }
        return base;
    }

    @PostMapping("/upload")
    public Map<String, Object> uploadFile(@RequestParam("file") MultipartFile file,
                                          @RequestParam(value = "path", defaultValue = "") String path) throws IOException {
        Path filesDir = props.filesDir();
        Path targetDir = path == null || path.isBlank() ? filesDir : safeResolve(filesDir, path);
        if (!Files.exists(targetDir)) {
            Files.createDirectories(targetDir);
        }
        if (!Files.isDirectory(targetDir)) {
            throw ApiException.badRequest("目标路径不是文件夹");
        }
        // 文件名必须清洗：originalFilename 可能携带绝对路径 / .. / 空字节（B2）
        String filename = sanitizeFilename(file.getOriginalFilename());
        Path filePath = targetDir.resolve(filename).toAbsolutePath().normalize();
        // 二次防线：确认最终路径仍位于目标目录内
        if (!filePath.startsWith(targetDir.toAbsolutePath().normalize())) {
            throw ApiException.badRequest("文件名不合法");
        }
        file.transferTo(filePath.toFile());
        return Map.of("name", filename, "size", Files.size(filePath));
    }

    @PostMapping("/folder")
    public Map<String, Object> createFolder(@RequestBody Map<String, Object> req) throws IOException {
        String name = String.valueOf(req.getOrDefault("name", ""));
        String path = String.valueOf(req.getOrDefault("path", ""));
        if (name.isBlank() || name.contains("/") || name.contains("\\") || name.contains("..")) {
            throw ApiException.badRequest("文件夹名称不合法");
        }
        Path filesDir = props.filesDir();
        Path parent = path == null || path.isBlank() ? filesDir : safeResolve(filesDir, path);
        Path folderPath = parent.resolve(name);
        if (Files.exists(folderPath)) {
            throw ApiException.badRequest("文件夹已存在");
        }
        Files.createDirectories(folderPath);
        return Map.of("name", name, "path", filesDir.relativize(folderPath).toString().replace("\\", "/"));
    }

    @PutMapping("/rename")
    public Map<String, Object> renameFile(@RequestBody Map<String, Object> req) throws IOException {
        String path = String.valueOf(req.getOrDefault("path", ""));
        String newName = String.valueOf(req.getOrDefault("new_name", ""));
        if (newName.isBlank() || newName.contains("/") || newName.contains("\\") || newName.contains("..")) {
            throw ApiException.badRequest("新名称不合法");
        }
        Path filesDir = props.filesDir();
        Path target = safeResolve(filesDir, path);
        if (!Files.exists(target)) {
            throw ApiException.notFound("文件不存在");
        }
        Path newPath = target.getParent().resolve(newName);
        if (Files.exists(newPath)) {
            throw ApiException.badRequest("目标名称已存在");
        }
        Files.move(target, newPath);
        return Map.of("name", newName, "path", filesDir.relativize(newPath).toString().replace("\\", "/"));
    }

    @DeleteMapping("/delete")
    public Map<String, Object> deleteFile(@RequestParam String path) throws IOException {
        Path filesDir = props.filesDir();
        Path target = safeResolve(filesDir, path);
        if (!Files.exists(target)) {
            throw ApiException.notFound("文件不存在");
        }
        if (Files.isDirectory(target)) {
            deleteRecursively(target);
        } else {
            Files.delete(target);
        }
        return Map.of("deleted", path);
    }

    private void deleteRecursively(Path dir) throws IOException {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    @GetMapping("/preview/{filePath:.*}")
    public ResponseEntity<Resource> previewFile(@PathVariable String filePath) throws IOException {
        Path filesDir = props.filesDir();
        Path target = safeResolve(filesDir, filePath);
        if (!Files.exists(target) || !Files.isRegularFile(target)) {
            throw ApiException.notFound("文件不存在");
        }
        String mediaType = getMediaType(target.getFileName().toString());
        Resource res = new FileSystemResource(target);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(mediaType))
                .body(res);
    }

    @GetMapping("/download/{filePath:.*}")
    public ResponseEntity<Resource> downloadFile(@PathVariable String filePath, HttpServletResponse response) {
        Path filesDir = props.filesDir();
        Path target = safeResolve(filesDir, filePath);
        if (!Files.exists(target) || !Files.isRegularFile(target)) {
            throw ApiException.notFound("文件不存在");
        }
        Resource res = new FileSystemResource(target);
        String encoded = URLEncoder.encode(target.getFileName().toString(), StandardCharsets.UTF_8).replace("+", "%20");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename*=UTF-8''" + encoded)
                .body(res);
    }
}
