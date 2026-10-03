package com.contesthelper.service;

import com.contesthelper.model.Account;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DomjudgeClient 错误文案的**响应体泄露**护栏（S2）。
 *
 * <p>用真实的 HttpServer（com.sun.net.httpserver）打桩，而不是 mock：DomjudgeClient
 * 自己 new 了一个 HttpClient，无法注入 mock，要验证"响应体最终长什么样"必须真跑一次
 * HTTP 往返 —— mock 只能证明我们自己写的期望，没证明真实分支走到。
 *
 * <p>断言重点：**返回给调用方的 error 字符串里不能出现 OJ 侧的响应体内容**
 * （Symfony 异常页 / 内部堆栈 / SQL）。前端会把它原样显示给运营。
 */
class DomjudgeClientErrorLeakTest {

    private static HttpServer server;
    private static String baseUrl;
    /** 每个请求的路径 + 状态码，由各测试设置 */
    private static final AtomicReference<int[]> nextStatus = new AtomicReference<>(new int[]{200, 200, 200});
    private static final AtomicReference<String> nextBody = new AtomicReference<>("");
    private static final AtomicInteger requestCount = new AtomicInteger();

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            int n = requestCount.getAndIncrement();
            int[] st = nextStatus.get();
            int status = n < st.length ? st[n] : st[st.length - 1];
            byte[] body = nextBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
    }

    private static void respond(int... statuses) {
        requestCount.set(0);
        nextStatus.set(statuses);
    }

    private final DomjudgeClient client = new DomjudgeClient();

    /** DOMjudge/Symfony 在 500 时典型返回的内部细节（堆栈 + 绝对路径 + 内部主机名） */
    private static final String LEAKY_500_BODY = """
            <html><head><title>Internal Server Error</title></head><body>
            <h1>An exception occurred</h1>
            <pre class="exception-var">/opt/domjudge/domserver/src/Controller/Api/TeamController.php:88
            Connection refused: /127.0.0.1:5432 (SQLSTATE[08006])
            at /opt/domjudge/domserver/vendor/symfony/http-kernel/Kernel.php:317</pre>
            </body></html>""";

    // ==================== testConnection ====================

    @Test
    @DisplayName("S2: testConnection 遇 5xx → error 不得包含 OJ 响应体/内部路径/SQL")
    void testConnection_5xxDoesNotLeakBody() {
        respond(500);
        nextBody.set(LEAKY_500_BODY);

        Map<String, Object> r = client.testConnection(baseUrl, "u", "p");
        assertEquals(Boolean.FALSE, r.get("ok"));
        String err = String.valueOf(r.get("error"));

        assertFalse(err.contains("/opt/domjudge"), "泄露了 OJ 内部文件路径: " + err);
        assertFalse(err.contains("SQLSTATE"), "泄露了 SQL 细节: " + err);
        assertFalse(err.contains("127.0.0.1:5432"), "泄露了数据库地址: " + err);
        assertFalse(err.contains("exception-var"), "把整个 HTML 异常页透传了: " + err);
        assertFalse(err.contains("Kernel.php"), "泄露了依赖内部类: " + err);
        assertTrue(err.contains("500"), "应保留状态码供运维判断，实际=" + err);
    }

    @Test
    @DisplayName("S2: testConnection 4xx 仍保留 DJ 的业务 reason（不能藏：DJ 明确告诉调用方改什么）")
    void testConnection_4xxKeepsBusinessReason() {
        respond(401);
        nextBody.set("{\"error\":\"Unauthorized\",\"message\":\"Invalid credentials\"}");

        String err = String.valueOf(client.testConnection(baseUrl, "u", "p").get("error"));
        assertTrue(err.contains("401"), "应保留状态码，实际=" + err);
        assertTrue(err.contains("Invalid credentials"),
                "4xx 是 DJ 明确告诉调用方要改什么的信息，不该藏；实际=" + err);
    }

    /**
     * S2：无 HTTP 响应路径的兜底。
     *
     * <p><b>这条用例的写法很关键</b>：第一版指向一个死端口，断言"文案里不该出现 127.0.0.1"，
     * 结果是**恒真断言**——本机 JDK 17 的 {@code ConnectException.getMessage()} 返回 null
     * （实测 {@code MSG=[null]}），所以无论 errorFor 怎么改，文案里都不会有地址可查。
     * 那样即使把 {@code if (status < 0)} 分支整个删掉，测试依然绿（变异测试已证实：
     * {@code S2_conn} 变异 → 0 failures）。
     *
     * <p>改为直接喂一条**确实带内网地址**的异常消息（真实形态来自
     * {@code HttpTimeoutException}："request timed out: http://10.0.0.12:8800/api/info"），
     * 这样断言才真的在约束行为。errorFor 是 private，用反射调用并锁住签名。
     */
    @Test
    @DisplayName("S2: 无响应路径（异常带内网 URI）→ 文案不得回显目标地址")
    void noResponsePath_doesNotEchoRequestUri() {
        String err = callErrorFor(client, -1,
                "request timed out: http://10.0.0.12:8800/api/info");
        assertFalse(err.contains("10.0.0.12"),
                "回显了内网主机:port，构成拓扑泄露: " + err);
        assertFalse(err.contains("8800"), "回显了内网端口: " + err);
        assertFalse(err.contains("timed out"), "回显了系统级错误文案: " + err);
        assertTrue(err.contains("OJ"), "应给出可读的 OJ 提示，实际=" + err);
    }

    /** errorFor 是 private：反射调用，锁住"无响应分支不得回显"这条契约 */
    private static String callErrorFor(DomjudgeClient c, int status, String body) {
        try {
            java.lang.reflect.Method m = DomjudgeClient.class
                    .getDeclaredMethod("errorFor", int.class, String.class);
            m.setAccessible(true);
            return (String) m.invoke(c, status, body);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("errorFor 签名变了，反射调用失败: " + e, e);
        }
    }

    @Test
    @DisplayName("S2: 真实死端口也必须给出可读文案（不能是空串/null 拼出的 'HTTP -1: '）")
    void testConnection_deadPortGivesReadableMessage() throws IOException {
        int deadPort = findDeadPort();
        String err = String.valueOf(client.testConnection("http://127.0.0.1:" + deadPort, "u", "p").get("error"));
        assertNotNull(err);
        assertFalse(err.isBlank(), "连不上时应给出可读文案");
        // 本机 ConnectException.message 为 null，旧实现会产出 "HTTP -1: "
        // 这种无信息文案；新实现必须给一句人能看懂的话。
        assertFalse(err.equals("HTTP -1: "), "退化成了无信息的占位文案: " + err);
    }

    // ==================== pushSingleAccount ====================

    @Test
    @DisplayName("S2: pushSingleAccount 创建 team 遇 5xx → error 不泄露 body")
    void pushSingleAccount_teamCreation5xxDoesNotLeak() {
        respond(500);
        nextBody.set(LEAKY_500_BODY);

        Map<String, Object> r = client.pushSingleAccount(baseUrl, "u", "p", sampleAccount());
        assertEquals(Boolean.FALSE, r.get("ok"));
        String err = String.valueOf(r.get("error"));
        assertFalse(err.contains("/opt/domjudge"), "泄露了内部路径: " + err);
        assertFalse(err.contains("SQLSTATE"), "泄露了 SQL: " + err);
        assertTrue(err.contains("500"), "应保留状态码，实际=" + err);
    }

    @Test
    @DisplayName("S2: pushSingleAccount 创建 user 遇 5xx（team 成功后的第二步）→ 同样不泄露")
    void pushSingleAccount_userCreation5xxDoesNotLeak() {
        respond(201, 500);   // team 成功 → user 5xx
        nextBody.set(LEAKY_500_BODY);

        Map<String, Object> r = client.pushSingleAccount(baseUrl, "u", "p", sampleAccount());
        assertEquals(Boolean.FALSE, r.get("ok"));
        String err = String.valueOf(r.get("error"));
        assertFalse(err.contains("/opt/domjudge"), "泄露了内部路径: " + err);
        assertTrue(err.contains("500"), "应保留状态码，实际=" + err);
    }

    @Test
    @DisplayName("S2: pushSingleAccount 4xx 保留业务 reason（如 team id 已被占用）")
    void pushSingleAccount_4xxKeepsBusinessReason() {
        respond(422);
        nextBody.set("This value is already used");

        String err = String.valueOf(client.pushSingleAccount(baseUrl, "u", "p", sampleAccount()).get("error"));
        assertTrue(err.contains("already used"),
                "4xx 业务报错要原样透传给运营看，不该藏；实际=" + err);
    }

    @Test
    @DisplayName("S2: pushSingleAccount 连不上 → 仍给出可读的固定文案（不退化成占位串）")
    void pushSingleAccount_connectionFailureGivesReadableMessage() throws IOException {
        int deadPort = findDeadPort();
        String err = String.valueOf(client
                .pushSingleAccount("http://127.0.0.1:" + deadPort, "u", "p", sampleAccount())
                .get("error"));
        // 注意：这里**不能**断言"文案里没有 127.0.0.1" —— 本机 JDK 的
        // ConnectException.getMessage() 是 null，那样的断言恒真。
        // 真正该守的是：不能退化成无信息的 "HTTP -1: " 占位串。
        assertNotNull(err);
        assertFalse(err.isBlank(), "连不上时应给出可读文案");
        assertFalse(err.equals("HTTP -1: "), "退化成了无信息的占位文案: " + err);
        assertTrue(err.contains("OJ"), "应给出可读的 OJ 提示，实际=" + err);
    }

    private static Account sampleAccount() {
        Account a = new Account();
        a.setUsername("T001abc");
        a.setPassword("p@ssw0rdX");
        a.setDisplayName("队伍一");
        return a;
    }

    private static int findDeadPort() throws IOException {
        try (java.net.ServerSocket s = new java.net.ServerSocket(0)) {
            return s.getLocalPort();
        }
    }
}
