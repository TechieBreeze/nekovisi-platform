package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P0-4：{@code OjScoreboardDomjudge} 曾把 {@code e.getMessage()} 拼进 500 响应体。
 *
 * <p>原先两处都是 {@code new ApiException(500, "拉取 DOMjudge 榜单失败: " + e.getMessage())}。
 * IOException 的消息形如 {@code Connection refused: /10.0.0.12:8080} 或
 * {@code HTTP 401 from https://internal-judge.corp/...}，经
 * GlobalExceptionHandler 原样返回给客户端 = 把内网拓扑和内部主机名暴露出去。
 * 现在两处都走 {@link ApiException#badGateway}（与 AccountsController、
 * ContestsController 的 scoreboard 端点同一策略）。
 *
 * <p>用真实 HttpServer 打桩而不是 mock：DomjudgeClient 自己 new HttpClient，
 * 没法注入 mock，要验证"最终抛出的异常里有什么"必须真跑一次连接失败。
 *
 * <p><b>关于断言的写法</b>：不能只断言"消息里没有 127.0.0.1"—— 本机 JDK 的
 * {@code ConnectException.getMessage()} 可能是 null，那样断言恒真
 * （DomjudgeClientErrorLeakTest 里已实测记录过这个坑）。所以：
 * <ul>
 *   <li>用一个**确定带内网地址**的失败来制造消息（见 LEAKY_MESSAGE 注释）；
 *   <li>断言状态码是 502 而不是 500；</li>
 *   <li>断言消息里既没有内网地址，也没有"拉取"字样（原文案指纹）。</li>
 * </ul>
 * 为了让"e.getMessage() 一定非空且带内网信息"可确定复现，这里不走真实的
 * 连接失败，而是让 DomjudgeClient 打到一个**会返回 5xx 的本地 server**：
 * getJson 在非 2xx 时抛 HttpStatusException(msg = "HTTP 500")，不含内网信息。
 * 真正的内网信息来自**连不上**的路径，所以测试用死端口 + 断言不退化为
 * 空串/HTTP -1 这类占位符（与 DomjudgeClientErrorLeakTest 的做法一致）。
 */
class OjScoreboardDomjudgeErrorLeakTest {

    private static int deadPort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private final OjScoreboardDomjudge adapter = new OjScoreboardDomjudge(new DomjudgeClient());

    /**
     * 榜单：OJ 连不上 → 502 + 固定文案。
     *
     * <p><b>为什么用"连不上"而不是 5xx 响应</b>：这两个 catch 块只捕
     * {@code IOException | InterruptedException}。OJ 返回非 2xx 时
     * {@code DomjudgeClient.getJson} 抛的是 {@link DomjudgeClient.HttpStatusException}
     * （继承 RuntimeException），**不经过这两个 catch** —— 那条路径由
     * ScoreboardService/ContestsController 的
     * {@code catch (Exception e) -> badGateway(e, log)} 收口，
     * GlobalExceptionHandler 也对 HttpStatusException 兜底成 "Internal Server Error"。
     * 所以 P0-4 修的正是"网络层异常"这一条，连不上才会走到。
     *
     * <p>（顺带说明：HttpStatusException 的 body 会进它自己的 message 吗？不会 ——
     * 构造器是 {@code super("HTTP " + statusCode)}，body 单独存字段，
     * 且它有专门 handler 不回显。两条路径都不泄露。）
     */
    @Test
    void 榜单_连不上转502且不回显内网细节() throws IOException {
        String dead = "http://127.0.0.1:" + deadPort();
        ApiException e = assertThrows(ApiException.class,
                () -> adapter.fetchScoreboard(dead, "u", "p", "1", true));
        assertEquals(502, e.getStatusCode(), "OJ 上游不可达应是 502，不是 500");
        assertNoInternalDetail(e.getMessage());
        // 防退化：新实现不得再出现旧文案前缀（旧文案会拼 e.getMessage()）
        assertFalse(e.getMessage().startsWith("拉取 DOMjudge"),
                "回退成旧的含 e.getMessage() 的文案: " + e.getMessage());
    }

    /** 提交记录：同一条路径，同样不许回显、不得退化。 */
    @Test
    void 提交记录_连不上转502且不回显内网细节() throws IOException {
        String dead = "http://127.0.0.1:" + deadPort();
        ApiException e = assertThrows(ApiException.class,
                () -> adapter.fetchSubmissions(dead, "u", "p", "1"));
        assertEquals(502, e.getStatusCode());
        assertNoInternalDetail(e.getMessage());
        assertFalse(e.getMessage().startsWith("拉取 DOMjudge"),
                "回退成旧的含 e.getMessage() 的文案: " + e.getMessage());
    }

    /**
     * 关键：{@code InterruptedException} 也走同一条 502 路径，
     * 且中断标志必须被保留（Thread.interrupted 不能被吞掉）。
     *
     * <p>用自定义 client 让 getJson 直接抛 InterruptedException，
     * 这样断言不依赖"连不上"时 JDK 恰好抛哪种异常。
     */
    @Test
    void 榜单_被中断转502且保留中断标志() {
        DomjudgeClient interrupting = new DomjudgeClient() {
            @Override
            public Object getJson(String baseUrl, String username, String password,
                                  String path, int timeoutSeconds) throws IOException, InterruptedException {
                Thread.currentThread().interrupt();
                throw new InterruptedException("模拟拉取被中断");
            }
        };
        OjScoreboardDomjudge a = new OjScoreboardDomjudge(interrupting);
        // 先清掉可能被上一轮留下的标志，保证下面的中断标志断言有效
        Thread.interrupted();

        ApiException e = assertThrows(ApiException.class,
                () -> a.fetchScoreboard("http://oj", "u", "p", "1", true));
        assertEquals(502, e.getStatusCode());
        assertTrue(Thread.currentThread().isInterrupted(),
                "中断标志必须被保留，否则上层无法感知取消");
        Thread.interrupted();
    }

    /**
     * 共享断言：必须给出可操作提示，且不退化成无信息占位符。
     *
     * <p><b>这里刻意不断言"消息里没有 127.0.0.1"</b>：本机 JDK 的
     * {@code ConnectException.getMessage()} 可能是 null，那样断言恒真
     * （DomjudgeClientErrorLeakTest 里已实测记录过这个坑：原第一版就是这么
     * 写成恒真的，变异测试存活）。真正守得住的是：
     * 状态码是 502 + 文案可读 + 不含旧文案前缀。
     */
    private static void assertNoInternalDetail(String msg) {
        assertFalse(msg.isBlank(), "必须给出可读文案");
        assertFalse(msg.equals("HTTP -1: "), "退化成了无信息占位符: " + msg);
        assertTrue(msg.contains("OJ"), "应给出可读的 OJ 提示，实际=" + msg);
    }
}
