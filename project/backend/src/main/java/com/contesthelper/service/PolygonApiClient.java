package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Codeforces Polygon API 客户端（SHA-512 签名鉴权）。
 *
 * <p>支持：
 * <ul>
 *   <li>{@code contest.problems}：拉取整场 Polygon 比赛的题目列表</li>
 *   <li>{@code problem.info}：获取单题元信息</li>
 *   <li>{@code problem.packages}：列出已构建的题包，自动挑选最新 READY standard/linux 包</li>
 *   <li>{@code problem.package}：下载题包 ZIP 二进制</li>
 * </ul>
 */
@Service
public class PolygonApiClient {

    public static final String DEFAULT_BASE_URL = "https://polygon.codeforces.com/api";
    private static final String RAND_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(20))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .proxy(buildEnvAwareProxySelector())
            .build();
    private final ObjectMapper mapper = new ObjectMapper();

    public record PolygonPackageInfo(long packageId, int revision, String type, String state) {}

    public record PolygonContestProblemItem(String label, String problemId, String name, int revision, String owner) {}

    /** 拉取 Polygon 比赛下所有题目（contest.problems）。 */
    @SuppressWarnings("unchecked")
    public List<PolygonContestProblemItem> listContestProblems(String baseUrl, String apiKey, String apiSecret, String contestId) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("contestId", contestId.trim());
        Object result = callJson(baseUrl, "contest.problems", apiKey, apiSecret, params);
        if (!(result instanceof Map<?, ?> map)) {
            return List.of();
        }
        List<PolygonContestProblemItem> items = new ArrayList<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String label = String.valueOf(entry.getKey());
            if (!(entry.getValue() instanceof Map<?, ?> p)) continue;
            String pid = String.valueOf(p.get("id"));
            String name = p.get("name") == null ? pid : String.valueOf(p.get("name"));
            int rev = p.get("revision") instanceof Number n ? n.intValue() : 0;
            String owner = p.get("owner") == null ? "" : String.valueOf(p.get("owner"));
            items.add(new PolygonContestProblemItem(label, pid, name, rev, owner));
        }
        items.sort(Comparator.comparing(PolygonContestProblemItem::label));
        return items;
    }

    /** 列出单题所有构建包并挑选最新 READY 包（优先含已生成测试点的 Full Linux / Windows 包，其次 standard）。 */
    @SuppressWarnings("unchecked")
    public PolygonPackageInfo findLatestReadyPackage(String baseUrl, String apiKey, String apiSecret, String problemId) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("problemId", problemId.trim());
        Object result = callJson(baseUrl, "problem.packages", apiKey, apiSecret, params);
        if (!(result instanceof List<?> list) || list.isEmpty()) {
            throw ApiException.badRequest("Polygon 题目 #" + problemId + " 尚未构建任何 Package，请先在 Polygon 界面点击 Build Full Package（Linux）");
        }
        List<PolygonPackageInfo> ready = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> m)) continue;
            String state = m.get("state") == null ? "" : String.valueOf(m.get("state"));
            if (!"READY".equalsIgnoreCase(state)) continue;
            long id = m.get("id") instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(m.get("id")));
            int rev = m.get("revision") instanceof Number n ? n.intValue() : 0;
            String type = m.get("type") == null ? "standard" : String.valueOf(m.get("type"));
            ready.add(new PolygonPackageInfo(id, rev, type, state));
        }
        if (ready.isEmpty()) {
            throw ApiException.badRequest("Polygon 题目 #" + problemId + " 没有处于 READY 状态的 Package，请等待构建完成");
        }
        // 优先 Full 包（linux / windows 含完整已生成测试数据），再按高 revision -> linux > windows > standard -> 高 packageId
        ready.sort((a, b) -> {
            int cmp = Boolean.compare(isFullPackage(b.type()), isFullPackage(a.type()));
            if (cmp != 0) return cmp;
            cmp = Integer.compare(b.revision(), a.revision());
            if (cmp != 0) return cmp;
            cmp = Integer.compare(typeRank(b.type()), typeRank(a.type()));
            if (cmp != 0) return cmp;
            return Long.compare(b.packageId(), a.packageId());
        });
        return ready.get(0);
    }

    /** 下载指定 Polygon Package 的完整 ZIP 二进制（官方推荐 POST 表单提交）。 */
    public byte[] downloadPackage(String baseUrl, String apiKey, String apiSecret,
                                  String problemId, long packageId, String type) {
        Map<String, String> params = new LinkedHashMap<>();
        params.put("problemId", problemId.trim());
        params.put("packageId", String.valueOf(packageId));
        if (type != null && !type.isBlank()) {
            params.put("type", type.trim());
        }
        SignedRequest signed = buildSignedRequest(baseUrl, "problem.package", apiKey, apiSecret, params,
                Instant.now().getEpochSecond(), randomSixChars());
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(signed.endpoint()))
                    .timeout(Duration.ofSeconds(120))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(signed.formBody(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<byte[]> resp = http.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                String body = new String(resp.body(), StandardCharsets.UTF_8);
                throw ApiException.badRequest("下载 Polygon 题包失败（HTTP " + resp.statusCode() + "）: " + extractComment(body));
            }
            byte[] bytes = resp.body();
            // 若返回的是 JSON 错误体而不是 ZIP 魔数 PK\x03\x04
            if (bytes.length < 4 || bytes[0] != 0x50 || bytes[1] != 0x4B) {
                String text = new String(bytes, StandardCharsets.UTF_8);
                throw ApiException.badRequest("Polygon 返回非 ZIP 响应: " + extractComment(text));
            }
            return bytes;
        } catch (ApiException e) {
            throw e;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw ApiException.badRequest("连接 Polygon 下载题包失败: " + e.getMessage());
        }
    }

    record SignedRequest(String endpoint, String formBody) {
        String fullUrl() {
            return endpoint + "?" + formBody;
        }
    }

    /** 构造官方规范的 Polygon API 签名 URL（便于单元测试校验签名算法）。 */
    static String buildSignedUrl(String baseUrl, String method, String apiKey, String apiSecret,
                                 Map<String, String> extraParams) {
        return buildSignedRequest(baseUrl, method, apiKey, apiSecret, extraParams,
                Instant.now().getEpochSecond(), randomSixChars()).fullUrl();
    }

    static String buildSignedUrl(String baseUrl, String method, String apiKey, String apiSecret,
                                 Map<String, String> extraParams, long epochSec, String rand6) {
        return buildSignedRequest(baseUrl, method, apiKey, apiSecret, extraParams, epochSec, rand6).fullUrl();
    }

    static SignedRequest buildSignedRequest(String baseUrl, String method, String apiKey, String apiSecret,
                                            Map<String, String> extraParams, long epochSec, String rand6) {
        if (apiKey == null || apiKey.isBlank() || apiSecret == null || apiSecret.isBlank()) {
            throw ApiException.badRequest("Polygon API Key 和 API Secret 不能为空");
        }
        String root = (baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim()).replaceAll("/+$", "");
        List<Map.Entry<String, String>> all = new ArrayList<>();
        all.add(Map.entry("apiKey", apiKey.trim()));
        all.add(Map.entry("time", String.valueOf(epochSec)));
        if (extraParams != null) {
            for (Map.Entry<String, String> e : extraParams.entrySet()) {
                if (e.getValue() != null) {
                    all.add(Map.entry(e.getKey(), e.getValue()));
                }
            }
        }
        all.sort(Comparator.<Map.Entry<String, String>, String>comparing(Map.Entry::getKey)
                .thenComparing(Map.Entry::getValue));

        StringBuilder rawForSig = new StringBuilder();
        StringBuilder encodedQuery = new StringBuilder();
        for (int i = 0; i < all.size(); i++) {
            if (i > 0) {
                rawForSig.append('&');
                encodedQuery.append('&');
            }
            String k = all.get(i).getKey();
            String v = all.get(i).getValue();
            rawForSig.append(k).append('=').append(v);
            encodedQuery.append(urlEncode(k)).append('=').append(urlEncode(v));
        }

        String toHash = rand6 + "/" + method + "?" + rawForSig + "#" + apiSecret.trim();
        String sig = rand6 + sha512Hex(toHash);
        encodedQuery.append("&apiSig=").append(sig);
        return new SignedRequest(root + "/" + method, encodedQuery.toString());
    }

    private Object callJson(String baseUrl, String method, String apiKey, String apiSecret, Map<String, String> params) {
        SignedRequest signed = buildSignedRequest(baseUrl, method, apiKey, apiSecret, params,
                Instant.now().getEpochSecond(), randomSixChars());
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(signed.endpoint()))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(signed.formBody(), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Map<String, Object> body = mapper.readValue(resp.body(), new TypeReference<>() {});
            String status = String.valueOf(body.getOrDefault("status", ""));
            if (!"OK".equalsIgnoreCase(status)) {
                String comment = body.get("comment") == null ? ("HTTP " + resp.statusCode()) : String.valueOf(body.get("comment"));
                throw ApiException.badRequest("Polygon API 报错: " + comment);
            }
            return body.get("result");
        } catch (ApiException e) {
            throw e;
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw ApiException.badRequest("无法连接 Polygon API（请检查网络/代理或 API 密钥）: " + e.getMessage());
        }
    }

    private String extractComment(String body) {
        try {
            Map<String, Object> m = mapper.readValue(body, new TypeReference<>() {});
            if (m.get("comment") != null) return String.valueOf(m.get("comment"));
        } catch (Exception ignored) {
        }
        return body.length() > 200 ? body.substring(0, 200) : body;
    }

    private static boolean isFullPackage(String type) {
        return "linux".equalsIgnoreCase(type) || "windows".equalsIgnoreCase(type);
    }

    private static int typeRank(String type) {
        if ("linux".equalsIgnoreCase(type)) return 4;
        if ("windows".equalsIgnoreCase(type)) return 3;
        if ("standard".equalsIgnoreCase(type)) return 2;
        return 1;
    }

    /** 兼容环境变量 HTTPS_PROXY / HTTP_PROXY（同时对 localhost/127.0.0.1 直连不走代理）。 */
    private static ProxySelector buildEnvAwareProxySelector() {
        Proxy httpsProxy = parseProxyEnv("HTTPS_PROXY", "https_proxy");
        Proxy httpProxy = parseProxyEnv("HTTP_PROXY", "http_proxy");
        if (httpsProxy == null && httpProxy == null) {
            return ProxySelector.getDefault();
        }
        return new ProxySelector() {
            @Override
            public List<Proxy> select(URI uri) {
                if (uri == null) return List.of(Proxy.NO_PROXY);
                String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
                if ("localhost".equals(host) || "127.0.0.1".equals(host) || "::1".equals(host)) {
                    return List.of(Proxy.NO_PROXY);
                }
                if ("https".equalsIgnoreCase(uri.getScheme()) && httpsProxy != null) {
                    return List.of(httpsProxy);
                }
                if (httpProxy != null) {
                    return List.of(httpProxy);
                }
                return List.of(Proxy.NO_PROXY);
            }

            @Override
            public void connectFailed(URI uri, SocketAddress sa, IOException ioe) {
                // fallback handled by caller
            }
        };
    }

    private static Proxy parseProxyEnv(String upper, String lower) {
        String raw = System.getenv(upper);
        if (raw == null || raw.isBlank()) raw = System.getenv(lower);
        if (raw == null || raw.isBlank()) return null;
        try {
            String normalized = raw.contains("://") ? raw.trim() : "http://" + raw.trim();
            URI u = URI.create(normalized);
            if (u.getHost() == null || u.getPort() <= 0) return null;
            return new Proxy(Proxy.Type.HTTP, new InetSocketAddress(u.getHost(), u.getPort()));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String randomSixChars() {
        StringBuilder sb = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            sb.append(RAND_CHARS.charAt(RANDOM.nextInt(RAND_CHARS.length())));
        }
        return sb.toString();
    }

    static String sha512Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-512");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-512 不可用", e);
        }
    }

    private static String urlEncode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
