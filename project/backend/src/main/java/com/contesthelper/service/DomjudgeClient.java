package com.contesthelper.service;

import com.contesthelper.model.Account;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * DOMjudge API 客户端 — 对应 services/domjudge.py。
 */
@Service
public class DomjudgeClient {

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    private HttpRequest.Builder builder(String baseUrl, String username, String password) {
        String auth = Base64.getEncoder().encodeToString((username + ":" + password).getBytes(StandardCharsets.UTF_8));
        return HttpRequest.newBuilder()
                .header("Authorization", "Basic " + auth)
                .timeout(TIMEOUT);
    }

    /** 测试 DOMjudge 连接 — 对应 test_connection */
    public Map<String, Object> testConnection(String baseUrl, String username, String password) {
        try {
            HttpResponse<String> resp = client.send(
                    builder(baseUrl, username, password)
                            .uri(URI.create(baseUrl + "/api/info"))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                Map<String, Object> info = parseJson(resp.body());
                return Map.of("ok", true, "version", String.valueOf(info.getOrDefault("version", "unknown")));
            }
            return Map.of("ok", false, "error", "HTTP " + resp.statusCode() + ": " + truncate(resp.body(), 200));
        } catch (Exception e) {
            return Map.of("ok", false, "error", "Connection error: " + e.getMessage());
        }
    }

    /** 推送单个账号到 DOMjudge — 对应 push_single_account */
    public Map<String, Object> pushSingleAccount(String baseUrl, String username, String password, Account account) {
        try {
            // Step 1: 创建队伍
            Map<String, String> teamData = new LinkedHashMap<>();
            teamData.put("id", account.getUsername());
            teamData.put("name", account.getDisplayName() == null || account.getDisplayName().isBlank()
                    ? account.getUsername() : account.getDisplayName());
            teamData.put("display_name", account.getDisplayName() == null || account.getDisplayName().isBlank()
                    ? account.getUsername() : account.getDisplayName());
            HttpResponse<String> teamResp = client.send(
                    builder(baseUrl, username, password)
                            .uri(URI.create(baseUrl + "/api/teams"))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString(formEncode(teamData)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (teamResp.statusCode() < 200 || teamResp.statusCode() >= 300) {
                return Map.of("ok", false, "error", "HTTP " + teamResp.statusCode() + ": " + truncate(teamResp.body(), 200));
            }
            // Step 2: 创建用户
            Map<String, String> userData = new LinkedHashMap<>();
            userData.put("username", account.getUsername());
            userData.put("name", account.getDisplayName() == null || account.getDisplayName().isBlank()
                    ? account.getUsername() : account.getDisplayName());
            userData.put("password", account.getPassword());
            userData.put("enabled", "true");
            userData.put("teamId", account.getUsername());
            userData.put("roles[]", "team");
            HttpResponse<String> userResp = client.send(
                    builder(baseUrl, username, password)
                            .uri(URI.create(baseUrl + "/api/users"))
                            .header("Content-Type", "application/x-www-form-urlencoded")
                            .POST(HttpRequest.BodyPublishers.ofString(formEncode(userData)))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            if (userResp.statusCode() < 200 || userResp.statusCode() >= 300) {
                return Map.of("ok", false, "error", "HTTP " + userResp.statusCode() + ": " + truncate(userResp.body(), 200));
            }
            return Map.of("ok", true);
        } catch (Exception e) {
            return Map.of("ok", false, "error", "Connection error: " + e.getMessage());
        }
    }

    /** 通用 GET — 返回 JSON body（Map 或 List）。path 可以是相对路径（自动拼 baseUrl）或完整 URL */
    public Object getJson(String baseUrl, String username, String password, String path, int timeoutSeconds) throws IOException, InterruptedException {
        String uri = (path != null && (path.startsWith("http://") || path.startsWith("https://"))) ? path : baseUrl + path;
        HttpResponse<String> resp = client.send(
                builder(baseUrl, username, password).timeout(Duration.ofSeconds(timeoutSeconds))
                        .uri(URI.create(uri))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new HttpStatusException(resp.statusCode(), resp.body());
        }
        return parseJsonAny(resp.body());
    }

    /** 通用 POST form — 返回 JSON body */
    public Object postForm(String baseUrl, String username, String password, String path, Map<String, String> form, int timeoutSeconds)
            throws IOException, InterruptedException {
        HttpResponse<String> resp = client.send(
                builder(baseUrl, username, password).timeout(Duration.ofSeconds(timeoutSeconds))
                        .uri(URI.create(baseUrl + path))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(formEncode(form)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
            throw new HttpStatusException(resp.statusCode(), resp.body());
        }
        return parseJsonAny(resp.body());
    }

    /** 通用 GET 原始响应（用于代理转发状态码/文本） */
    public HttpResponse<String> getRaw(String baseUrl, String username, String password, String path, int timeoutSeconds)
            throws IOException, InterruptedException {
        return client.send(
                builder(baseUrl, username, password).timeout(Duration.ofSeconds(timeoutSeconds))
                        .uri(URI.create(baseUrl + path))
                        .GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** 通用 POST form 原始响应（不抛异常，用于检查 200/201/409 等状态码）— 对应 httpx client.post */
    public HttpResponse<String> postFormRaw(String baseUrl, String username, String password, String path,
                                            Map<String, String> form, int timeoutSeconds)
            throws IOException, InterruptedException {
        return client.send(
                builder(baseUrl, username, password).timeout(Duration.ofSeconds(timeoutSeconds))
                        .uri(URI.create(baseUrl + path))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString(formEncode(form)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    /** 通用 POST multipart/form-data（文件上传，如创建比赛）— 对应 httpx files= 参数 */
    public HttpResponse<String> postMultipart(String baseUrl, String username, String password, String path,
                                              String fieldName, String fileName, byte[] content, String contentType,
                                              int timeoutSeconds) throws IOException, InterruptedException {
        String boundary = "----contesthelper" + System.nanoTime();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        writeMultipartPart(bos, boundary, fieldName, fileName, contentType, content);
        HttpResponse<String> resp = client.send(
                builder(baseUrl, username, password).timeout(Duration.ofSeconds(timeoutSeconds))
                        .uri(URI.create(baseUrl + path))
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(bos.toByteArray()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        return resp;
    }

    private void writeMultipartPart(ByteArrayOutputStream bos, String boundary, String fieldName,
                                    String fileName, String contentType, byte[] content) throws IOException {
        bos.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
        bos.write(("Content-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + fileName + "\"\r\n")
                .getBytes(StandardCharsets.UTF_8));
        bos.write(("Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        bos.write(content);
        bos.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
    }

    public static class HttpStatusException extends RuntimeException {
        public final int statusCode;
        public final String body;

        public HttpStatusException(int statusCode, String body) {
            super("HTTP " + statusCode);
            this.statusCode = statusCode;
            this.body = body;
        }
    }

    private Map<String, Object> parseJson(String body) throws IOException {
        @SuppressWarnings("unchecked")
        Map<String, Object> m = mapper.readValue(body, Map.class);
        return m;
    }

    private Object parseJsonAny(String body) throws IOException {
        if (body == null || body.isBlank()) {
            return Map.of();
        }
        return mapper.readValue(body, Object.class);
    }

    private String formEncode(Map<String, String> data) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : data.entrySet()) {
            if (sb.length() > 0) {
                sb.append('&');
            }
            sb.append(urlEncode(e.getKey())).append('=').append(urlEncode(e.getValue() == null ? "" : e.getValue()));
        }
        return sb.toString();
    }

    private String urlEncode(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
