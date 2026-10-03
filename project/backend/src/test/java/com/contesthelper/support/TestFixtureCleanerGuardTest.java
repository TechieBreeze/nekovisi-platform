package com.contesthelper.support;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 验证 TestFixtureCleaner 的安全闸与删除判据 —— 这是唯一一处会执行
 * {@code DELETE} 的新代码，必须有能抓住它自己越界的测试。
 *
 * <p>分两部分：
 * <ol>
 *   <li><b>真库端到端</b>：往真库里插一批"长得像 fixture"和一批"长得不像"的数据，
 *       跑一次清理，然后断言该删的删干净、不该删的一个没少。这是真正的判据测试
 *       —— 它证明按名字前缀+nanoTime 数字后缀的删除不会误伤真实数据。</li>
 *   <li><b>白名单端到端</b>：把允许库名改成不匹配的值，断言清理抛异常
 *       —— 证明"校验不通过就拒绝"这条路径真的存在（而不是摆设）。</li>
 * </ol>
 *
 * <p>前提：当前连的就是测试库（5432/contesthelper）。这些用例自己造的数据
 * 同样会被兜底清理按名字前缀删掉，所以不会留在库里。
 */
@SpringBootTest(classes = com.contesthelper.ContestHelperApplication.class)
@ActiveProfiles("test")
class TestFixtureCleanerGuardTest {

    @Autowired org.springframework.core.env.ConfigurableEnvironment env;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationContext ctx;

    private long insertRoom(String name) {
        return jdbc.queryForObject(
                "insert into rooms (name, created_at, updated_at) values (?, now(), now()) returning id",
                Long.class, name);
    }

    private long countRooms() {
        return jdbc.queryForObject("select count(*) from rooms", Long.class);
    }

    @Test
    void 清理只删长得像fixture的_真实数据必须原样保留() {
        long before = countRooms();
        // 像 fixture（形状一）：前缀 + 19 位 nanoTime
        long gone1 = insertRoom("集成测试机房-" + "1234567890123456789");
        // 像 fixture（形状二）：前缀 + 8 位十六进制 UUID 片段
        // —— SeatServiceIntegrationTest.createTestRoom() 就是这么命名的。
        //    最初只匹配数字后缀，@Commit 回归留下的机房就是这么漏掉的。
        long gone2 = insertRoom("集成测试机房-6ee87b9e");
        // 不像 fixture：同前缀但没有随机后缀 —— 绝不能删
        long keep1 = insertRoom("集成测试机房-真实用户的机房");
        // 不像 fixture：真实数据
        long keep2 = insertRoom("2026 春季赛 A 机房");
        // 随机后缀但前缀不对 —— 也不该删（"oj-" 是 oj_configs 的前缀，不是 rooms 的）
        long keep3 = insertRoom("oj-98765432109876543");

        assertEquals(before + 5, countRooms(), "前置：5 条都已插入");

        runCleaner();

        // 精确判据：逐条看哪条还在、哪条没了
        assertEquals(0, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, gone1),
                "前缀+19位数字的 fixture 必须被删");
        assertEquals(0, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, gone2),
                "前缀+8位十六进制的 fixture 也必须被删（UUID 形状，曾漏网）");
        assertEquals(1, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, keep1),
                "同前缀但无随机后缀的必须保留 —— 这是防误伤的核心判据");
        assertEquals(1, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, keep2),
                "真实数据必须原样保留");
        assertEquals(1, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, keep3),
                "前缀属于别的表的，同样不能删 —— 删除必须按表各自的前缀来");
        assertEquals(before + 3, countRooms(), "净效果正好是删掉 2 条、多一条都不动");

        // 收尾：把保留下来的三条也删掉，别污染库
        jdbc.update("delete from rooms where id in (?,?,?)", keep1, keep2, keep3);
    }

    @Test
    void 库名白名单不匹配时必须抛异常拒绝清理() {
        String key = "contesthelper.test.allowed-databases";
        String original = env.getProperty(key, "contesthelper");
        env.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                "guard-test-override", java.util.Map.of(key, "某个绝对不能碰的库")));
        try {
            long before = countRooms();
            long keep = insertRoom("集成测试机房-6543210987654321");
            IllegalStateException e = org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalStateException.class, () -> runCleaner());
            assertTrue(e.getMessage().contains("拒绝清理"),
                    "必须是主动拒绝而不是别的异常，实际=" + e.getMessage());
            assertEquals(before + 1, countRooms(), "拒绝时一条数据都不能少");
            assertEquals(1, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, keep),
                    "拒绝清理时 fixture 必须还在（宁可脏也不误删）");
            jdbc.update("delete from rooms where id=?", keep);
        } finally {
            env.getPropertySources().remove("guard-test-override");
            assertEquals(original, env.getProperty(key, "contesthelper"), "属性源必须还原");
        }
    }

    /**
     * 线上服务库那条路：把数据源 URL 换成容器映射的 5433，必须被拒绝。
     *
     * <p>这是最要紧的一条：5433 里装的是真实数据（实测有 "改名-AR2694365"
     * 这样的机房）。曾经的实现查 {@code inet_server_port()}，而容器映射后
     * 连 5433 和连 5432 返回的都是 5432 —— 那道闸形同虚设。现在校验的是
     * JDBC URL 里的端口，5433 会被拦下。
     */
    @Test
    void 数据源指向5433服务库时必须拒绝清理() {
        String urlKey = "spring.datasource.url";
        env.getPropertySources().addFirst(new org.springframework.core.env.MapPropertySource(
                "guard-test-5433", java.util.Map.of(
                        urlKey, "jdbc:postgresql://localhost:5433/contesthelper")));
        try {
            long before = countRooms();
            long keep = insertRoom("集成测试机房-aabbccdd");
            IllegalStateException e = org.junit.jupiter.api.Assertions.assertThrows(
                    IllegalStateException.class, () -> runCleaner());
            assertTrue(e.getMessage().contains("拒绝清理"),
                    "指向 5433 时必须主动拒绝，实际=" + e.getMessage());
            assertEquals(before + 1, countRooms(), "拒绝时一条都不能删");
            assertEquals(1, jdbc.queryForObject("select count(*) from rooms where id=?", Long.class, keep),
                    "5433 里的数据必须原封不动");
            jdbc.update("delete from rooms where id=?", keep);
        } finally {
            env.getPropertySources().remove("guard-test-5433");
        }
    }

    /** 跑一次兜底清理。 */
    private void runCleaner() {
        new TestFixtureCleaner().clean(ctx.getBean(javax.sql.DataSource.class), env);
    }
}
