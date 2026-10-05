package com.contesthelper.controller;

import com.contesthelper.dto.GenerateRequest;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.OjConfig;
import com.contesthelper.repository.AccountBatchRepository;
import com.contesthelper.repository.AccountRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.service.AccountGenerator;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.service.DomjudgeClient;
import com.contesthelper.service.RegistrationFormGuard;
import com.contesthelper.service.DomjudgeWebClientFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.IOException;
import java.net.ConnectException;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AccountsController 的两类修复验收：
 * <ul>
 *   <li><b>V3</b>：{@code POST /api/accounts/generate} 缺 form_id / 报名表不存在时必须 400，
 *       而不是 500（NOT NULL 违例 或 Spring Data 的 null 入参）。</li>
 *   <li><b>S1</b>：OJ 代理端点的 502 响应体不得回显 {@code e.getMessage()}，
 *       否则把内网地址/OJ 主机名交给客户端。</li>
 * </ul>
 *
 * <p>装配方式：standaloneSetup + Mockito 桩 controller 的协作者，不连数据库
 * （S1 关心的是"异常怎么变成响应体"，V3 关心的是"入参在进 service 前被否掉"）。
 */
class AccountsControllerValidationAndLeakTest {

    private static final String LEAKY_MSG =
            "HTTP/1.1 header parser received no bytes from /172.18.0.1:12345";

    private record Harness(
            MockMvc mockMvc,
            OjConfigRepository ojConfigs,
            RegistrationFormRepository forms,
            DomjudgeClient domjudge,
            AccountBatchRepository batches,
            RegistrationFormGuard formGuard,
            AccountGenerator generator) {
    }

    private static Harness harness() {
        OjConfigRepository ojConfigs = mock(OjConfigRepository.class);
        AccountBatchRepository batches = mock(AccountBatchRepository.class);
        AccountRepository accounts = mock(AccountRepository.class);
        RegistrationFormRepository forms = mock(RegistrationFormRepository.class);
        AccountGenerator generator = mock(AccountGenerator.class);
        DomjudgeClient domjudge = mock(DomjudgeClient.class);
        DomjudgeWebClientFactory factory = mock(DomjudgeWebClientFactory.class);
        // generate 入口现在经 RegistrationFormGuard 做存在性 + 冻结双重校验（ADV37 的修复），
        // 这里给一个宽松 stub：默认表存在且未冻结，冻结行为由专门的测试类覆盖。
        RegistrationFormGuard formGuard = mock(RegistrationFormGuard.class);
        // 默认：表不存在（requireWritable 抛 notFound）。需要测「存在」路径的用例
        // 自己覆盖这个 stub。这比「默认存在」更贴近真实调用顺序 ——
        // 存在性校验现在由 guard 统一做，不再是独立的 forms.existsById。
        when(formGuard.requireWritable(org.mockito.ArgumentMatchers.anyLong()))
                .thenThrow(ApiException.notFound("报名表不存在"));

        AccountsController controller = new AccountsController(
                ojConfigs, batches, accounts, forms, generator, domjudge, factory, formGuard);
        // 必须显式挂 GlobalExceptionHandler：standaloneSetup 默认不注册任何 advice，
        // ApiException 会直接冒泡成 ServletException（测试里表现为 ERROR 而不是状态码）。
        // 显式给 validator，同理：@Valid 必须真的跑起来才能验证 V3。
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.contesthelper.exception.GlobalExceptionHandler())
                .setValidator(new org.springframework.validation.beanvalidation.LocalValidatorFactoryBean())
                // 复刻 application.yml 的 property-naming-strategy: SNAKE_CASE ——
                // 少了它，body 里的 form_id 映射不上 formId，所有请求都会因 @NotNull 变 422，
                // 测试就变成了"因为读错了字段名而红/绿"的假信号。
                .setMessageConverters(snakeCaseJsonConverter())
                .build();
        return new Harness(mvc, ojConfigs, forms, domjudge, batches, formGuard, generator);
    }

    private static org.springframework.http.converter.HttpMessageConverter<?> snakeCaseJsonConverter() {
        com.fasterxml.jackson.databind.ObjectMapper mapper =
                com.fasterxml.jackson.databind.json.JsonMapper.builder()
                        .propertyNamingStrategy(
                                com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE)
                        // 复刻 application.yml 的 serialization.write-dates-as-timestamps: false
                        // 与 jackson.time-zone: UTC，否则 LocalDateTime 字段序列化成
                        // 数字时间戳/报错，正常路径的 200 变成 500（与被测逻辑无关的噪声）。
                        .addModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                        .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                        .build();
        return new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper);
    }

    private static OjConfig existingConfig() {
        OjConfig c = new OjConfig();
        c.setId(1L);
        c.setName("本地 DJ");
        c.setBaseUrl("http://172.18.0.1:12345");
        c.setUsername("admin");
        c.setPassword("secret");
        return c;
    }

    private static void stubConfig(Harness h) {
        when(h.ojConfigs().findById(1L)).thenReturn(Optional.of(existingConfig()));
    }

    // ==================== V3: form_id 校验 ====================

    @Test
    @DisplayName("V3: generate 传 {} （无 form_id）→ 422，且绝不碰数据库")
    void generate_withoutFormIdIs422() throws Exception {
        Harness h = harness();

        h.mockMvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"prefix\":\"T\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("form_id")));

        // 关键断言：根本没进 service。改动前 formId=null 会一路走到 batches.save()。
        verify(h.batches(), never()).save(any());
        verify(h.domjudge(), never()).testConnection(anyString(), anyString(), anyString());
    }

    @Test
    @DisplayName("V3: generate 显式传 form_id:null → 同样 422")
    void generate_explicitNullFormIdIs422() throws Exception {
        Harness h = harness();
        h.mockMvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":null,\"prefix\":\"T\"}"))
                .andExpect(status().isUnprocessableEntity());
        verify(h.batches(), never()).save(any());
    }

    @Test
    @DisplayName("V3: form_id 指向不存在的报名表 → 404 而不是 500（存在性校验）")
    void generate_nonExistentFormIs404() throws Exception {
        // 期望码从 400 改为 404：存在性校验已收敛到 RegistrationFormGuard.requireWritable，
        // 它对不存在的表抛 notFound。这与同批已接 guard 的端点一致 ——
        // PUT /api/registrations/forms/{id}、POST .../records 等对不存在的表也返 404。
        // 原来的 400 是「独立的 forms.existsById 分支」独有的行为，属于历史不一致；
        // 统一到 404 后「表不存在」在整个 API 面上只有一个码，前端不必分支处理。
        Harness h = harness();
        // 存在性校验现在由 RegistrationFormGuard 统一承担（requireWritable 抛 notFound）

        h.mockMvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":999,\"prefix\":\"T\"}"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("报名表不存在")));

        verify(h.batches(), never()).save(any());
    }

    @Test
    @DisplayName("V3: 存在性校验必须发生在 save 之前 —— 否则 500（NOT NULL 违例）已经发生了")
    void generate_existsCheckRunsBeforeSave() throws Exception {
        Harness h = harness();
        // 若真的走到 save，会因为 formId 存在而把不该发生的写操作放行；这里确认顺序
        var req = new GenerateRequest();
        req.setFormId(5L);
        req.setPrefix("T");

        h.mockMvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":5,\"prefix\":\"T\"}"))
                .andExpect(status().isNotFound());
        verify(h.batches(), never()).save(any());
    }

    @Test
    @DisplayName("V3: 报名表存在时正常放行（校验不能误杀正常路径）")
    void generate_existingFormProceeds() throws Exception {
        Harness h = harness();
        // 必须用 doReturn().when() 而非 when(...).thenReturn(...)：后者会先真实调用
        // 一次 requireWritable(7L)，而 harness() 里的默认 stub 是 thenThrow(notFound)，
        // 于是异常在 when() 这一行就抛出去，测试以 ERROR 收场 —— 看起来像被测逻辑坏了，
        // 实际是重打桩的写法问题。
        RegistrationForm existing = new RegistrationForm();
        existing.setId(7L);
        org.mockito.Mockito.doReturn(existing).when(h.formGuard()).requireWritable(7L);
        // save 返回的 batch 由 toBatchResponse 读取，这里给个最小实体
        var batch = new com.contesthelper.model.AccountBatch();
        batch.setId(1L);
        batch.setFormId(7L);
        batch.setPrefix("T");
        batch.setPasswordLength(10);
        batch.setCreatedAt(java.time.LocalDateTime.now());
        batch.setUpdatedAt(java.time.LocalDateTime.now());
        when(h.batches().save(any())).thenReturn(batch);
        // 不 stub 会返回 null，controller 里的 regs.isEmpty() 直接 NPE
        when(h.generator().getUnassignedRegistrations(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong())).thenReturn(java.util.List.of());

        String resp = h.mockMvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":7,\"prefix\":\"T\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertTrue(resp.contains("\"prefix\""), "正常请求应返回批次内容，实际=" + resp);
    }

    // ==================== S1: 502 响应体不泄露 e.getMessage() ====================

    @Test
    @DisplayName("S1: proxyUsers 远程异常 → 502 且响应体不含异常原文")
    void proxyUsers_502DoesNotLeakExceptionMessage() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(get("/api/oj-proxy/1/users"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();

        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常原文: " + body);
        assertFalse(body.contains("172.18.0.1"), "回显了内网地址: " + body);
        assertFalse(body.contains("header parser"), "回显了 HTTP 内部细节: " + body);
        assertTrue(body.contains("OJ"), "应给出可读的固定文案，实际=" + body);
    }

    @Test
    @DisplayName("S1: proxyTeams 远程异常 → 502 不泄露")
    void proxyTeams_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new IOException("Connection refused: /127.0.0.1:8080"));

        String body = h.mockMvc().perform(get("/api/oj-proxy/1/teams"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("127.0.0.1"), "回显了回环地址+端口: " + body);
    }

    @Test
    @DisplayName("S1: proxyContests 远程异常 → 502 不泄露")
    void proxyContests_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(get("/api/oj-proxy/1/contests"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("S1: proxyCategories 远程异常 → 502 不泄露")
    void proxyCategories_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(get("/api/oj-proxy/1/categories"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("S1: proxyOrganizations 远程异常 → 502 不泄露")
    void proxyOrganizations_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(get("/api/oj-proxy/1/organizations"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("S1: proxyCreateUser 远程异常 → 502 不泄露")
    void proxyCreateUser_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().postForm(anyString(), anyString(), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(post("/api/oj-proxy/1/users")
                        .contentType("application/json")
                        .content("{\"username\":\"x\"}"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("S1: proxyCreateTeam 远程异常 → 502 不泄露")
    void proxyCreateTeam_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().postForm(anyString(), anyString(), anyString(), anyString(), any(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(post("/api/oj-proxy/1/teams")
                        .contentType("application/json")
                        .content("{\"id\":\"x\"}"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("S1: proxyDeleteUser 远程异常 → 502 不泄露")
    void proxyDeleteUser_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(delete("/api/oj-proxy/1/users/42"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("S1: proxyDeleteTeam 远程异常 → 502 不泄露")
    void proxyDeleteTeam_502DoesNotLeak() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new ConnectException(LEAKY_MSG));

        String body = h.mockMvc().perform(delete("/api/oj-proxy/1/teams/42"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains(LEAKY_MSG), "回显了底层异常: " + body);
    }

    @Test
    @DisplayName("OJ 鉴权失败（上游 401）→ 转 502，绝不透传 401 给前端")
    void upstream401Becomes502() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new DomjudgeClient.HttpStatusException(401, "Invalid credentials"));

        // 透传 401 会让前端 http.ts 的全局处理器当成「本站会话过期」：
        // clearSession() + 跳 /login，而 /login 守卫 fetchMe() 发现 cookie 还在
        // → 重定向回 /。实测症状就是「OJ 概览页自己弹回首页」。
        String body = h.mockMvc().perform(get("/api/oj-proxy/1/users"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("Invalid credentials"),
                "上游 body 不应直接回显给客户端: " + body);
        assertTrue(body.contains("OJ"), "应给出可读的固定文案，实际=" + body);
    }

    @Test
    @DisplayName("OJ 权限不足（上游 403）→ 同样转 502（403 也可能被误当会话问题）")
    void upstream403Becomes502() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new DomjudgeClient.HttpStatusException(403, "Forbidden"));

        h.mockMvc().perform(get("/api/oj-proxy/1/teams"))
                .andExpect(status().isBadGateway());
    }

    @Test
    @DisplayName("S1 边界: 其余上游 4xx 仍原样透传状态码（404 是 DJ 的业务错误，别吞成 502）")
    void nonAuth4xxStillPassesThrough() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new DomjudgeClient.HttpStatusException(404, "No such contest"));

        h.mockMvc().perform(get("/api/oj-proxy/1/users"))
                .andExpect(status().isNotFound())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("No such contest")));
    }

    @Test
    @DisplayName("S1 边界: Spring Data 异常（如 null 入参）也不应把内部信息回显给客户端")
    void springDataExceptionDoesNotLeakInternals() throws Exception {
        Harness h = harness();
        stubConfig(h);
        when(h.domjudge().getJson(anyString(), anyString(), anyString(), anyString(), anyInt()))
                .thenThrow(new InvalidDataAccessApiUsageException(
                        "Value must not be null for parameter [formId] of query method"));

        String body = h.mockMvc().perform(get("/api/oj-proxy/1/users"))
                .andExpect(status().isBadGateway())
                .andReturn().getResponse().getContentAsString();
        assertFalse(body.contains("Value must not be null"),
                "把 Spring Data 内部报错回显了: " + body);
        assertFalse(body.contains("query method"), "回显了 ORM 内部实现: " + body);
    }
}
