package com.contesthelper.service;

import com.contesthelper.model.Account;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(DomjudgeClient.class);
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
            return Map.of("ok", false, "error", errorFor(resp.statusCode(), resp.body()));
        } catch (Exception e) {
            return Map.of("ok", false, "error", errorFor(-1, e.getMessage()));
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
                return Map.of("ok", false, "error", errorFor(teamResp.statusCode(), teamResp.body()));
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
                return Map.of("ok", false, "error", errorFor(userResp.statusCode(), userResp.body()));
            }
            return Map.of("ok", true);
        } catch (Exception e) {
            return Map.of("ok", false, "error", errorFor(-1, e.getMessage()));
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

    /** 通用 POST multipart/form-data（文件上传 + 可选额外表单字段，如 DOMjudge 题目包上传） */
    public HttpResponse<String> postMultipartWithFields(String baseUrl, String username, String password, String path,
                                                        String fieldName, String fileName, byte[] content, String contentType,
                                                        Map<String, String> extraFields, int timeoutSeconds)
            throws IOException, InterruptedException {
        String boundary = "----contesthelper" + System.nanoTime();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (extraFields != null) {
            for (Map.Entry<String, String> e : extraFields.entrySet()) {
                if (e.getValue() == null || e.getValue().isBlank()) continue;
                bos.write(("--" + boundary + "\r\n").getBytes(StandardCharsets.UTF_8));
                bos.write(("Content-Disposition: form-data; name=\"" + e.getKey() + "\"\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                bos.write((e.getValue() + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
        }
        writeMultipartPart(bos, boundary, fieldName, fileName, contentType, content);
        return client.send(
                builder(baseUrl, username, password).timeout(Duration.ofSeconds(timeoutSeconds))
                        .uri(URI.create(baseUrl + path))
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .POST(HttpRequest.BodyPublishers.ofByteArray(bos.toByteArray()))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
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

    /**
     * 把 OJ 的错误响应转成给调用方看的文案（**分状态码**）。
     *
     * <p>原实现对 5xx 和 4xx 一视同仁：{@code "HTTP " + status + ": " + truncate(body, 200)}，
     * body 直接进返回值。问题在于 DOMjudge 的 5xx 响应体（Symfony 的 HTML 异常页 / debug 页 /
     * 含内部路径的 JSON）会随这段文案一路走到前端 —— 三个调用方
     * （AccountsController 的 testConnection / pushBatch / pushSingle）都把结果原样返回。
     *
     * <p>分档策略：
     * <ul>
     *   <li><b>&gt;= 500</b>：OJ 侧故障，body 是服务端内部细节（栈、路径、SQL），
     *       一律换成固定文案，完整 body 只进 {@code log.error}。这是信息泄露的主要来源。</li>
     *   <li><b>&lt; 500</b>：4xx 是 DJ **明确告诉调用方要改什么**的业务错误
     *       （"This value is already used"、"Unable to find team"），
     *       藏起来等于让运营对着"未知错误"抓瞎，所以保留现状（截断 200 字符）。</li>
     *   <li><b>status = -1</b>：根本没拿到 HTTP 响应（连不上 / 超时 / DNS 失败），
     *       {@code e.getMessage()} 形如 {@code Connection refused: /127.0.0.1:8080}，
     *       同样属于内网拓扑泄露，隐藏。</li>
     * </ul>
     *
     * @param status HTTP 状态码；传 -1 表示无响应（异常路径）
     * @param body   原始响应体或异常消息
     */
    private String errorFor(int status, String body) {
        if (status < 0) {
            log.warn("OJ 连接失败（无 HTTP 响应）: {}", body);
            return "无法连接 OJ 服务，请检查网络与 OJ 配置后重试";
        }
        if (status >= 500) {
            // 完整 body 只进日志；响应体里不出现任何来自 OJ 内部的片段。
            log.error("OJ 服务端错误 HTTP {}，body={}", status, body);
            return "OJ 服务端错误（HTTP " + status + "），详见后端日志";
        }
        return "HTTP " + status + ": " + truncate(body, 200);
    }

    private String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }
}
