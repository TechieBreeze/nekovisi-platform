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
    public synchronized Map<String, Object> deleteUser(int userid) {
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
    public synchronized Map<String, Object> deleteTeam(int teamid) {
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
    public synchronized Map<String, Object> deleteCategory(int categoryid) {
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
    public synchronized Map<String, Object> deleteOrganization(int orgid) {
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
    public synchronized Map<String, Object> deleteContest(int cid) {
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
    public synchronized Map<String, Object> setGroupExternalId(int categoryId, String externalId, String name) {
        return setGroupAttributes(categoryId, externalId, name, null, null);
    }

    /**
     * 更新 group 的 external id、名称及可选排序权重/颜色（用于区分正式组 sortorder=0 与打星组 sortorder=1）。
     */
    public synchronized Map<String, Object> setGroupAttributes(int categoryId, String externalId, String name,
                                                               Integer sortorder, String color) {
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
            if (sortorder != null) {
                formData.put("team_category[sortorder]", String.valueOf(sortorder));
            }
            if (color != null) {
                formData.put("team_category[color]", color);
            }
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

    /** Edit only presentation and the expected team binding; never reset credentials or roles. */
    public synchronized Map<String, Object> updateUserPresentation(int userId, String name, int teamId) {
        try {
            ensureLogin();
            String editUrl = baseUrl + "/jury/users/" + userId + "/edit";
            HttpResponse<String> page = get(editUrl);
            if (page.statusCode() != 200 || !page.uri().toString().equals(editUrl)) return fail("无法读取原用户编辑表单");
            Map<String, Object> form = readSuccessfulForm(page.body(), "user");
            if (!form.containsKey("user[name]") || !form.containsKey("user[team]")) return fail("OJ 用户表单不兼容，未修改账号");
            // Symfony choice values can be transient indexes, rather than entity IDs.
            // Validate the actual binding through the API and preserve the selected value.
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var usersResponse = get(baseUrl + "/api/v4/users");
            var teamsResponse = get(baseUrl + "/api/v4/teams");
            if (usersResponse.statusCode() != 200 || teamsResponse.statusCode() != 200) return fail("无法核对远端用户绑定，未修改账号");
            String boundTeam = null, expectedTeam = null;
            for (var user : mapper.readTree(usersResponse.body())) {
                if (user.path("userid").asInt(-1) == userId) boundTeam = user.path("team_id").asText("");
            }
            for (var team : mapper.readTree(teamsResponse.body())) {
                if (team.path("teamid").asInt(-1) == teamId) expectedTeam = team.path("id").asText("");
            }
            String originalTeam = String.valueOf(form.get("user[team]"));
            if (originalTeam.isBlank() || boundTeam == null || boundTeam.isBlank() || expectedTeam == null
                    || !(boundTeam.equals(expectedTeam) || boundTeam.equals(String.valueOf(teamId)))) return fail("远端用户绑定的队伍不一致，不能自动改绑");
            form.put("user[name]", name);
            form.put("user[plainPassword]", "");
            form.put("user[save]", "");
            HttpResponse<String> saved = postForm(editUrl, form);
            if (saved.statusCode() != 200 || saved.uri().toString().contains("/edit")) return fail("OJ 拒绝原地更新用户，账号和密码未重建");
            HttpResponse<String> checked = get(editUrl);
            Map<String, Object> actual = readSuccessfulForm(checked.body(), "user");
            if (checked.statusCode() != 200 || !name.equals(actual.get("user[name]"))
                    || !originalTeam.equals(actual.get("user[team]"))) return fail("用户更新回读不一致，请重试同步");
            return ok();
        } catch (Exception e) { return fail("用户原地更新失败：" + e.getMessage()); }
    }

    /** Reproduce successful HTML form controls, including repeated role checkboxes. */
    private Map<String, Object> readSuccessfulForm(String html, String prefix) {
        // DOMjudge embeds unused collection row templates inside script elements.
        html = html.replaceAll("(?is)<script\\b[^>]*>.*?</script\\s*>", "")
                .replaceAll("(?s)<!--.*?-->", "");
        Map<String, Object> form = new LinkedHashMap<>();
        Matcher inputs = Pattern.compile("<input\\b[^>]*>", Pattern.CASE_INSENSITIVE).matcher(html);
        while (inputs.find()) {
            String tag = inputs.group(), name = attribute(tag, "name");
            if (name == null || !name.startsWith(prefix + "[") || hasAttribute(tag, "disabled")) continue;
            String type = java.util.Objects.toString(attribute(tag, "type"), "text").toLowerCase();
            if (Set.of("file", "submit", "button", "reset").contains(type)) continue;
            if (Set.of("checkbox", "radio").contains(type) && !hasAttribute(tag, "checked")) continue;
            String value = type.equals("password") ? "" : java.util.Objects.toString(attribute(tag, "value"), "");
            addFormValue(form, name, value);
        }
        Matcher selects = Pattern.compile("<select\\b([^>]*)>(.*?)</select>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        while (selects.find()) {
            String tag = selects.group(1), name = attribute(tag, "name");
            if (name == null || !name.startsWith(prefix + "[") || hasAttribute(tag, "disabled")) continue;
            boolean multiple = hasAttribute(tag, "multiple") || name.endsWith("[]");
            Matcher options = Pattern.compile("<option\\b([^>]*)>(.*?)</option>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(selects.group(2));
            String first = null;boolean selected = false;
            while (options.find()) {
                if (hasAttribute(options.group(1), "disabled")) continue;
                String value = java.util.Objects.toString(attribute(options.group(1), "value"), options.group(2));
                if (first == null) first = value;
                if (hasAttribute(options.group(1), "selected")) { addFormValue(form, name, value);selected = true; }
            }
            if (!multiple && !selected && first != null) form.put(name, first);
        }
        Matcher areas = Pattern.compile("<textarea\\b([^>]*)>(.*?)</textarea>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL).matcher(html);
        while (areas.find()) {
            String name = attribute(areas.group(1), "name");
            if (name != null && name.startsWith(prefix + "[") && !hasAttribute(areas.group(1), "disabled")) {
                form.put(name, org.springframework.web.util.HtmlUtils.htmlUnescape(areas.group(2)));
            }
        }
        return form;
    }

    private String attribute(String tag, String name) {
        Matcher matcher = Pattern.compile("(?i)(?:^|\\s)" + Pattern.quote(name) + "\\s*=\\s*([\"'])(.*?)\\1", Pattern.DOTALL).matcher(tag);
        return matcher.find() ? org.springframework.web.util.HtmlUtils.htmlUnescape(matcher.group(2)) : null;
    }

    private boolean hasAttribute(String tag, String name) {
        return Pattern.compile("(?i)(?:^|\\s)" + Pattern.quote(name) + "(?=\\s|=|/?>|$)").matcher(tag).find();
    }

    @SuppressWarnings("unchecked")
    private void addFormValue(Map<String, Object> form, String name, String value) {
        if (name.endsWith("[]")) ((List<String>) form.computeIfAbsent(name, key -> new ArrayList<String>())).add(value);
        else form.put(name, value);
    }

    /**
     * 更新比赛设置（通过 Web 编辑页面提交表单）— 对应 update_contest_settings。
     * settings 支持: medalsEnabled, processBalloons, openToAllTeams (Boolean),
     * teamCategoryNames (List<String>), name/starttimeString 等文本字段, teamCategoryIds (List<String>)。
     */
    public synchronized Map<String, Object> updateContestSettings(int contestCid, Map<String, Object> settings) {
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
            Map<String, Object> formData = readSuccessfulForm(html, "contest");

            // 覆盖设置
            for (Map.Entry<String, Object> e : settings.entrySet()) {
                String key = e.getKey();
                Object value = e.getValue();
                switch (key) {
                    case "public" -> formData.put("contest[public]", Boolean.TRUE.equals(value) ? "1" : "0");
                    case "penaltyTime" -> {
                        if (formData.containsKey("contest[penaltyTime]")) {
                            formData.put("contest[penaltyTime]", String.valueOf(value));
                        } else {
                            // DOMjudge 9 exposes a global penalty through the API, not an edit field.
                            String auth = java.util.Base64.getEncoder().encodeToString(
                                    (username + ":" + password).getBytes(StandardCharsets.UTF_8));
                            String externalId = String.valueOf(formData.getOrDefault("contest[externalid]", contestCid));
                            HttpResponse<String> info = client.send(HttpRequest.newBuilder()
                                    .uri(URI.create(baseUrl + "/api/v4/contests/" + encode(externalId)))
                                    .header("Authorization", "Basic " + auth).timeout(REQUEST_TIMEOUT).GET().build(),
                                    HttpResponse.BodyHandlers.ofString());
                            var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(info.body());
                            if (info.statusCode() != 200 || !json.has("penalty_time")
                                    || json.get("penalty_time").asInt() != Integer.parseInt(String.valueOf(value))) {
                                return fail("该 DOMjudge 版本使用全局罚时；本地配置与 OJ 不一致，未修改其他设置");
                            }
                        }
                    }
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
