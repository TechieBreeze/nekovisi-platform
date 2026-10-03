package com.contesthelper.service;

import java.io.IOException;
import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DOMjudge Web Session 客户端 — 对应 services/domjudge_web.py。
 * 通过模拟 Web 管理界面操作绕过 REST API 限制（删除/更新设置）。
 */
public class DomjudgeWebClient {

    private static final long LOGIN_CACHE_TTL_MS = 120_000;
    /**
     * **Round 11 / R11-B-14 修复**：per-request read timeout。
     * 之前 client.send() 无 .timeout()，仅设了 connectTimeout（30s）。
     * OJ 故障时 worker 永久卡在 send()，Tomcat 全卡死。
     */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);

    private final String baseUrl;
    private final String username;
    private final String password;
    private final HttpClient client;
    private final CookieManager cookieManager;
    private boolean loggedIn = false;
    private long lastVerified = 0;

    public DomjudgeWebClient(String baseUrl, String username, String password) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.username = username;
        this.password = password;
        this.cookieManager = new CookieManager();
        this.client = HttpClient.newBuilder()
                .cookieHandler(cookieManager)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getUsername() {
        return username;
    }

    /** 供工厂校验缓存键（B4：凭据轮换后不得复用旧密码客户端） */
    public String getPassword() {
        return password;
    }

    /** 确保已登录并 GET 页面（校验逻辑读取编辑页用）— 对应 _ensure_login + client.get */
    public HttpResponse<String> getPage(String url) throws IOException, InterruptedException {
        ensureLogin();
        return get(url);
    }

    /**
     * 登录态检查/刷新加锁：该客户端被推送、校验、清理并发共享，
     * 不加锁会导致多个线程同时触发 login()，CookieManager 被并发修改（B4）。
     */
    private synchronized void ensureLogin() throws IOException, InterruptedException {
        long now = System.currentTimeMillis();
        if (loggedIn && (now - lastVerified) < LOGIN_CACHE_TTL_MS) {
            return;
        }
        if (loggedIn) {
            HttpResponse<String> r = get(baseUrl + "/jury");
            if (r.statusCode() == 200 && !r.uri().toString().contains("/login")) {
                lastVerified = now;
                return;
            }
        }
        login();
    }

    private void login() throws IOException, InterruptedException {
        HttpResponse<String> loginPage = get(baseUrl + "/login");
        String csrf = extractCsrf(loginPage.body(), "_csrf_token");
        Map<String, Object> form = new LinkedHashMap<>();
        form.put("_username", username);
        form.put("_password", password);
        form.put("_csrf_token", csrf);
        HttpResponse<String> resp = postForm(baseUrl + "/login", form);
        if (resp.uri().toString().contains("/login")) {
            loggedIn = false;
            throw new RuntimeException("DOMjudge Web 登录失败：请检查用户名和密码 (" + baseUrl + ")");
        }
        loggedIn = true;
        lastVerified = System.currentTimeMillis();
    }

    private String extractCsrf(String html, String name) {
        Matcher m = Pattern.compile("name=\"" + Pattern.quote(name) + "\".*?value=\"([^\"]+)\"").matcher(html);
        if (m.find()) {
            return m.group(1);
        }
        Matcher m2 = Pattern.compile("value=\"([^\"]+)\"[^>]*name=\"" + Pattern.quote(name) + "\"").matcher(html);
        return m2.find() ? m2.group(1) : "";
    }

    private HttpResponse<String> get(String url) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder().uri(URI.create(url)).GET()
                        .timeout(REQUEST_TIMEOUT)
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> postForm(String url, Map<String, Object> form) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .header("Content-Type", "application/x-www-form-urlencoded")
                        .timeout(REQUEST_TIMEOUT)
                        .POST(HttpRequest.BodyPublishers.ofString(formEncode(form)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private String formEncode(Map<String, Object> data) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, Object> e : data.entrySet()) {
            Object v = e.getValue();
            if (v instanceof List<?> list) {
                for (Object item : list) {
                    if (sb.length() > 0) {
                        sb.append('&');
                    }
                    sb.append(encode(e.getKey())).append('=').append(encode(item == null ? "" : String.valueOf(item)));
                }
            } else {
                if (sb.length() > 0) {
                    sb.append('&');
                }
                sb.append(encode(e.getKey())).append('=').append(encode(v == null ? "" : String.valueOf(v)));
            }
        }
        return sb.toString();
    }

    private String encode(String s) {
        return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private Map<String, Object> ok() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", true);
        return m;
    }

    private Map<String, Object> fail(String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", false);
        m.put("error", msg);
        return m;
    }

    /** 删除用户 — POST /jury/users/{userid}/delete */
    public Map<String, Object> deleteUser(int userid) {
        try {
            ensureLogin();
            HttpResponse<String> r = postForm(baseUrl + "/jury/users/" + userid + "/delete", new LinkedHashMap<>());
            if (r.statusCode() == 200 && r.uri().toString().contains("/jury/users")) {
                return ok();
            }
            return fail("Delete failed: status=" + r.statusCode());
        } catch (Exception e) {
            return fail("Delete failed: " + e.getMessage());
        }
    }

    /** 删除团队 — POST /jury/teams/{teamid}/delete */
    public Map<String, Object> deleteTeam(int teamid) {
        try {
            ensureLogin();
            HttpResponse<String> r = postForm(baseUrl + "/jury/teams/" + teamid + "/delete", new LinkedHashMap<>());
            if (r.statusCode() == 200 && r.uri().toString().contains("/jury/teams")) {
                return ok();
            }
            return fail("Delete failed: status=" + r.statusCode());
        } catch (Exception e) {
            return fail("Delete failed: " + e.getMessage());
        }
    }

    /** 删除分组 — POST /jury/categories/{categoryid}/delete */
    public Map<String, Object> deleteCategory(int categoryid) {
        try {
            ensureLogin();
            HttpResponse<String> r = postForm(baseUrl + "/jury/categories/" + categoryid + "/delete", new LinkedHashMap<>());
            if (r.statusCode() == 200 && r.uri().toString().contains("/jury/categories")) {
                return ok();
            }
            return fail("Delete failed: status=" + r.statusCode());
        } catch (Exception e) {
            return fail("Delete failed: " + e.getMessage());
        }
    }

    /** 删除组织/Affiliation — POST /jury/affiliations/{orgid}/delete */
    public Map<String, Object> deleteOrganization(int orgid) {
        try {
            ensureLogin();
            HttpResponse<String> r = postForm(baseUrl + "/jury/affiliations/" + orgid + "/delete", new LinkedHashMap<>());
            if (r.statusCode() == 200 && r.uri().toString().contains("/jury/affiliations")) {
                return ok();
            }
            return fail("Delete failed: status=" + r.statusCode());
        } catch (Exception e) {
            return fail("Delete failed: " + e.getMessage());
        }
    }

    /** 删除比赛 — POST /jury/contests/{cid}/delete */
    public Map<String, Object> deleteContest(int cid) {
        try {
            ensureLogin();
            HttpResponse<String> r = postForm(baseUrl + "/jury/contests/" + cid + "/delete", new LinkedHashMap<>());
            if (r.statusCode() == 200 && r.uri().toString().contains("/jury/contests")) {
                return ok();
            }
            return fail("Delete failed: status=" + r.statusCode());
        } catch (Exception e) {
            return fail("Delete failed: " + e.getMessage());
        }
    }

    /**
     * 设置 group 的 external id（通过 Web 编辑页面）— 对应 set_group_external_id
     */
    public Map<String, Object> setGroupExternalId(int categoryId, String externalId, String name) {
        try {
            ensureLogin();
            String editUrl = baseUrl + "/jury/categories/" + categoryId + "/edit";
            HttpResponse<String> page = get(editUrl);
            if (page.statusCode() != 200) {
                return fail("获取编辑页面失败: " + page.statusCode());
            }
            Map<String, Object> formData = new LinkedHashMap<>();
            Matcher input = Pattern.compile("<input[^>]*name=\"(team_category\\[[^\\]]*\\])\"[^>]*>").matcher(page.body());
            while (input.find()) {
                String fullTag = input.group(0);
                String fieldName = input.group(1);
                String val = valueOf(fullTag);
                if (fullTag.contains("type=\"radio\"") || fullTag.contains("type=\"checkbox\"")) {
                    if (fullTag.contains("checked") && val != null) {
                        formData.put(fieldName, val);
                    }
                } else if (val != null) {
                    formData.put(fieldName, val);
                }
            }
            formData.put("team_category[externalid]", externalId);
            formData.put("team_category[name]", name);
            formData.put("team_category[save]", "");
            HttpResponse<String> r = postForm(editUrl, formData);
            String finalUrl = r.uri().toString();
            if (r.statusCode() == 200 && finalUrl.contains("/jury/categories") && !finalUrl.contains("/edit")) {
                return ok();
            }
            return fail("Set external id failed: status=" + r.statusCode() + ", url=" + finalUrl);
        } catch (Exception e) {
            return fail("Set external id failed: " + e.getMessage());
        }
    }

    private String valueOf(String fullTag) {
        Matcher vm = Pattern.compile("value=\"([^\"]*)\"").matcher(fullTag);
        return vm.find() ? vm.group(1) : null;
    }

    /**
     * 更新比赛设置（通过 Web 编辑页面提交表单）— 对应 update_contest_settings。
     * settings 支持: medalsEnabled, processBalloons, openToAllTeams (Boolean),
     * teamCategoryNames (List<String>), name/starttimeString 等文本字段, teamCategoryIds (List<String>)。
     */
    public Map<String, Object> updateContestSettings(int contestCid, Map<String, Object> settings) {
        try {
            ensureLogin();
            // 先切换到目标 contest
            get(baseUrl + "/jury/change-contest/" + contestCid);
            String editUrl = baseUrl + "/jury/contests/" + contestCid + "/edit";
            HttpResponse<String> page = get(editUrl);
            if (page.statusCode() != 200) {
                return fail("获取编辑页面失败: " + page.statusCode());
            }
            String html = page.body();
            Map<String, Object> formData = new LinkedHashMap<>();

            // 提取所有 <input>
            Matcher input = Pattern.compile("<input[^>]*name=\"(contest\\[[^\\]]*\\])\"[^>]*>").matcher(html);
            while (input.find()) {
                String fullTag = input.group(0);
                String fieldName = input.group(1);
                String val = valueOf(fullTag);
                if (fullTag.contains("type=\"radio\"") || fullTag.contains("type=\"checkbox\"")) {
                    if (fullTag.contains("checked") && val != null) {
                        formData.put(fieldName, val);
                    }
                } else if (val != null) {
                    formData.put(fieldName, val);
                }
            }
            // 提取 <select> 中 selected 的 option
            Matcher sel = Pattern.compile("<select[^>]*name=\"(contest\\[[^\\]]*\\](?:\\[\\])?)\"[^>]*>(.*?)</select>",
                    Pattern.DOTALL).matcher(html);
            while (sel.find()) {
                String selName = sel.group(1);
                String selBody = sel.group(2);
                List<String> selected = new ArrayList<>();
                Matcher opt = Pattern.compile("<option value=\"([^\"]*)\"[^>]*selected").matcher(selBody);
                while (opt.find()) {
                    selected.add(opt.group(1));
                }
                if (selected.isEmpty()) {
                    opt = Pattern.compile("<option[^>]*selected[^>]*value=\"([^\"]*)\"").matcher(selBody);
                    while (opt.find()) {
                        selected.add(opt.group(1));
                    }
                }
                if (selName.contains("[]")) {
                    if (!selected.isEmpty()) {
                        formData.put(selName, selected);
                    }
                } else if (!selected.isEmpty()) {
                    formData.put(selName, selected.get(0));
                }
            }
            // 提取 <textarea>
            Matcher ta = Pattern.compile("<textarea[^>]*name=\"(contest\\[[^\\]]*\\])\"[^>]*>(.*?)</textarea>",
                    Pattern.DOTALL).matcher(html);
            while (ta.find()) {
                formData.put(ta.group(1), ta.group(2));
            }
            // CSRF token
            Matcher csrf = Pattern.compile("name=\"contest\\[_token\\]\"[^>]*value=\"([^\"]+)\"").matcher(html);
            boolean csrfFound = csrf.find();
            if (!csrfFound) {
                csrf = Pattern.compile("value=\"([^\"]+)\"[^>]*name=\"contest\\[_token\\]\"").matcher(html);
                csrfFound = csrf.find();
            }
            if (csrfFound) {
                formData.put("contest[_token]", csrf.group(1));
            }

            // 覆盖设置
            for (Map.Entry<String, Object> e : settings.entrySet()) {
                String key = e.getKey();
                Object value = e.getValue();
                switch (key) {
                    case "medalsEnabled" -> formData.put("contest[medalsEnabled]", Boolean.TRUE.equals(value) ? "1" : "0");
                    case "processBalloons" -> formData.put("contest[processBalloons]", Boolean.TRUE.equals(value) ? "1" : "0");
                    case "openToAllTeams" -> formData.put("contest[openToAllTeams]", Boolean.TRUE.equals(value) ? "1" : "0");
                    case "name", "starttimeString", "endtimeString", "freezetimeString",
                         "unfreezetimeString", "activatetimeString", "deactivatetimeString" ->
                            formData.put("contest[" + key + "]", value == null ? "" : String.valueOf(value));
                    case "teamCategoryIds" -> {
                        List<String> ids = new ArrayList<>();
                        for (Object o : (List<?>) value) {
                            ids.add(String.valueOf(o));
                        }
                        formData.put("contest[teamCategories][]", ids);
                    }
                    case "teamCategoryNames" -> {
                        Matcher tcs = Pattern.compile(
                                "<select[^>]*name=\"contest\\[teamCategories\\]\\[\\]\"[^>]*>(.*?)</select>",
                                Pattern.DOTALL).matcher(html);
                        if (tcs.find()) {
                            Matcher opts = Pattern.compile("<option value=\"(\\d+)\"[^>]*>([^<]+)</option>").matcher(tcs.group(1));
                            Set<String> targetNames = new java.util.HashSet<>();
                            for (Object o : (List<?>) value) {
                                targetNames.add(String.valueOf(o));
                            }
                            List<String> matched = new ArrayList<>();
                            while (opts.find()) {
                                if (targetNames.contains(opts.group(2).trim())) {
                                    matched.add(opts.group(1));
                                }
                            }
                            if (!matched.isEmpty()) {
                                formData.put("contest[teamCategories][]", matched);
                            }
                        }
                    }
                    default -> {
                    }
                }
            }
            formData.put("contest[save]", "");
            HttpResponse<String> r = postForm(editUrl, formData);
            String finalUrl = r.uri().toString();
            if (r.statusCode() == 200 && finalUrl.contains("/jury/contests") && !finalUrl.contains("/edit")) {
                return ok();
            }
            return fail("提交失败: status=" + r.statusCode() + ", url=" + finalUrl);
        } catch (Exception e) {
            return fail("提交失败: " + e.getMessage());
        }
    }

    /** 关闭并清理会话：清空 Cookie、重置登录态（B4：close 不得是 no-op） */
    public synchronized void close() {
        cookieManager.getCookieStore().removeAll();
        loggedIn = false;
        lastVerified = 0;
    }
}
