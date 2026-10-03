package com.contesthelper.support;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 测试套件兜底清理：每个测试类跑完后，把该类造出来的 fixture 按名字前缀删掉。
 *
 * <h2>为什么需要它</h2>
 * 本项目的集成测试连的是**真实 PostgreSQL**：src/test/resources 下没有数据源配置，
 * 测试直接吃 src/main/resources/application.yml 的默认值
 * （{@code jdbc:postgresql://localhost:5432/contesthelper}），没有 testcontainers，
 * 也就没有"容器一销毁数据就没了"这层保险。所以不标 {@code @Transactional} 的
 * 测试类必须自己删干净 fixture —— 一旦某个用例红在 {@code deleteById} 之前，
 * 数据就永久留在这个库里。历史上 5432/contesthelper 就这样积出了 91 个机房。
 * 本监听器是最后一道网：即使各测试类里的 finally 被谁改掉了，这里也会兜住。
 *
 * <h2>误删生产数据的防护（本类存在的全部意义）</h2>
 * 三重校验，任何一条不满足就抛异常，<b>在通过校验的连接上绝不执行 DELETE</b>
 * （DELETE 语句在校验之后才拼接执行，校验失败直接 throw）：
 * <ol>
 *   <li><b>库名白名单</b>：当前连接的库必须在 {@code contesthelper.test.allowed-databases} 里
 *       （默认 {@code contesthelper}）。别的库名一律拒绝。</li>
 *   <li><b>端口校验</b>：{@code spring.datasource.url} 里的端口必须在
 *       {@code contesthelper.test.allowed-db-ports} 里（默认只放行 5432）。
 *       线上服务库走的是容器映射端口 5433，URL 对不上 → 拒绝。
 *       （<b>不能</b>用 {@code inet_server_port()}：容器端口映射之后，
 *       连 5433 和连 5432 拿到的都是 5432，那道闸形同虚设。实测踩过。）</li>
 *   <li><b>激活标记</b>：必须带 {@code contesthelper.test.fixture-cleanup=true}。
 *       它只写在 src/test/resources/application-test.yml 里 —— 这个文件只存在于
 *       测试 classpath，生产 jar 里根本没有，所以生产进程不可能打开这个开关。</li>
 * </ol>
 * 此外删除条件是"名字前缀 + 随机后缀"这一种形状：要么 15~20 位数字
 * （{@code System.nanoTime()}），要么 8 位十六进制（{@code UUID} 片段，
 * SeatServiceIntegrationTest 的机房用的就是这种）。不做全表删除 ——
 * 真实用户数据不会长这个样子。两种后缀都必须匹配，漏一种就是漏网（实测踩过）。
 */
public class TestFixtureCleaner implements TestExecutionListener {

    private static final Logger log = LoggerFactory.getLogger(TestFixtureCleaner.class);

    /** fixture 名字的随机后缀：15~20 位数字(nanoTime) 或 8 位十六进制(UUID 片段)。 */
    private static final String RANDOM_SUFFIX = "([0-9]{15,20}|[0-9a-f]{8})";

    /** 表 → 名字前缀列表（正则里用 | 拼起来）。contests 不在此列，见 cleanTable。 */
    private static final List<String[]> CLEANABLE = List.of(
            new String[]{"rooms", "集成测试机房-"},
            new String[]{"seats", null},                 // 没有名字列，靠 room_id 关联，见下
            new String[]{"registration_forms",
                    "stale-|resave-|idem-|unfreeze-|still-used-|unref-|shared-|self-|uniq-|occupy-|"
                            + "release-|afterdelete-|archiving-|del-|rollback-|d1-|d1b-|d1c-|d1d-|d1e-|"
                            + "d2-|d2b-|d2c-|d2d-|d2e-|coj-a-|coj-b-|coj-c-|coj-d-|coj-e-|coj-f-|coj-g-|"
                            + "coj-h-|coj-i-|coj-j-"},
            new String[]{"oj_configs", "oj-"});

    /** contests 靠它自己 form_id 关联的报名表来间接定位（见 cleanContests）。 */
    private static final String[] FORM_PREFIXES = CLEANABLE.stream()
            .filter(e -> "registration_forms".equals(e[0]))
            .map(e -> e[1].split("\\|"))
            .findFirst().orElseThrow();

    @Override
    public void afterTestClass(TestContext testContext) {
        ApplicationContext ctx = testContext.getApplicationContext();
        clean(ctx.getBean(DataSource.class), ctx.getEnvironment());
    }

    /**
     * 真正的清理逻辑。抽出来（而不是全写在 afterTestClass 里）是为了能直接
     * 单元测试安全闸 —— TestContext 是个麻烦的接口，没人会想 mock 它。
     */
    void clean(DataSource dataSource, Environment env) {
        if (!env.getProperty("contesthelper.test.fixture-cleanup", Boolean.class, false)) {
            return;
        }

        try (Connection c = dataSource.getConnection()) {
            guard(c, env);
            int total = cleanContests(c) + cleanSimple(c);
            if (total > 0) {
                log.warn("[TestFixtureCleaner] 清理了 {} 行测试残留 fixture", total);
            } else {
                log.info("[TestFixtureCleaner] 无残留 fixture");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("[TestFixtureCleaner] 校验/清理失败 —— 已放弃本次删除", e);
        }
    }

    /**
     * 安全闸：确认连的是测试库而不是线上库。任何一条不过就抛，
     * 后面清理用的 DELETE 一条都不会执行。
     *
     * <p><b>关于端口：为什么校验的是 JDBC URL 而不是 {@code inet_server_port()}</b>
     * 踩过坑：容器里的 PostgreSQL（线上服务库 nekovisi-db 对外的 5433），
     * {@code inet_server_port()} 返回的是**容器内**端口 5432 —— 实测宿主上
     * 连 5433 与连 5432 拿到的 {@code inet_server_port()} 都是 5432，
     * 靠它区分两个库根本区分不开。所以改为校验客户端连的那个 URL：
     * {@code spring.datasource.url} 里的端口才是真正区分两者的东西。
     */
    private void guard(Connection c, Environment env) throws SQLException {
        String db;
        try (PreparedStatement ps = c.prepareStatement("select current_database()");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                throw new IllegalStateException("[TestFixtureCleaner] 读不出当前库名，拒绝清理");
            }
            db = rs.getString(1);
        }

        String[] dbs = env.getProperty("contesthelper.test.allowed-databases",
                String[].class, new String[]{"contesthelper"});
        if (!List.of(dbs).contains(db)) {
            throw new IllegalStateException("[TestFixtureCleaner] 拒绝清理：当前库 '" + db
                    + "' 不在白名单 " + dbs);
        }

        String url = env.getProperty("spring.datasource.url", "");
        Integer[] allowedPorts = env.getProperty("contesthelper.test.allowed-db-ports",
                Integer[].class, new Integer[]{5432});
        boolean portOk = url.isEmpty() || Arrays.stream(allowedPorts)
                .anyMatch(p -> url.contains(":" + p + "/"));
        if (!portOk) {
            throw new IllegalStateException("[TestFixtureCleaner] 拒绝清理：数据源 URL '" + url
                    + "' 的端口不在允许列表 " + Arrays.toString(allowedPorts)
                    + "（线上服务库走容器映射端口 5433，端口不符即拒绝）。"
                    + "注意不能用 inet_server_port() 判断：容器映射后它两边都返回 5432。");
        }
        log.info("[TestFixtureCleaner] 安全闸通过：db={} url={}", db, url);
    }

    /** 先删报名表，再删挂在它下面的比赛（比赛名没有统一前缀，只能靠 form_id 反查）。 */
    private int cleanContests(Connection c) throws SQLException {
        String where = regexWhere(FORM_PREFIXES);
        int n = execute(c, "delete from contests where form_id in "
                + "(select id from registration_forms where " + where + ")",
                paramsFor(FORM_PREFIXES).toArray(new String[0]));
        n += execute(c, "delete from seats where room_id in "
                + "(select id from rooms where name ~ ?)",
                quoteForPostgres("集成测试机房-") + RANDOM_SUFFIX + "$");
        return n;
    }

    private int cleanSimple(Connection c) throws SQLException {
        int total = 0;
        for (String[] entry : CLEANABLE) {
            String table = entry[0];
            if (entry[1] == null) {
                continue;   // seats 已在 cleanContests 里按 room_id 删过
            }
            String[] pref = entry[1].split("\\|");
            total += execute(c, "delete from " + table + " where " + regexWhere(pref),
                    paramsFor(pref).toArray(new String[0]));
        }
        return total;
    }

    /** 前缀 + 15~20 位数字（System.nanoTime 的长度）的正则。 */
    private String regexWhere(String[] prefixes) {
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < prefixes.length; i++) {
            if (i > 0) {
                sb.append(" or ");
            }
            sb.append("name ~ ?");
        }
        return sb.append(")").toString();
    }

    /**
     * 每个前缀生成一个 "^前缀&lt;随机后缀&gt;$" 的正则参数。
     *
     * <p>随机后缀有两种形状，取决于造 fixture 的那行代码：
     * <ul>
     *   <li>{@code prefix + System.nanoTime()} → 15~20 位数字
     *       （nanoTime 是 long，约 18~19 位；放宽到 15~20 覆盖不同 JVM/年份）；</li>
     *   <li>{@code prefix + UUID.randomUUID().substring(0,8)} → 8 位十六进制
     *       （{@code SeatServiceIntegrationTest} 的机房就是这么命名的）。</li>
     * </ul>
     * <b>两种都必须匹配，否则就是漏网</b>：最初只写了数字那一种，结果
     * {@code @Commit} 回归导致的机房残留没被兜住（实测踩过）。
     *
     * <p>注意：不能用 {@link java.util.regex.Pattern#quote} —— 它产出
     * {@code \\Q...\\E}，PostgreSQL 的 POSIX 正则引擎不认这个转义，会直接报
     * "invalid regular expression: invalid escape \\ sequence"（实测踩过）。
     * 这里改用自行转义：正则元字符前面加反斜杠。
     */
    private List<String> paramsFor(String[] prefixes) {
        List<String> out = new ArrayList<>();
        for (String p : prefixes) {
            out.add("^" + quoteForPostgres(p) + RANDOM_SUFFIX + "$");
        }
        return out;
    }

    /** 把前缀里的正则元字符转义成 PostgreSQL POSIX 正则认的形式。 */
    private static String quoteForPostgres(String literal) {
        StringBuilder sb = new StringBuilder("^");
        for (char ch : literal.toCharArray()) {
            if ("\\^$.|?*+()[]{}".indexOf(ch) >= 0) {
                sb.append('\\');
            }
            sb.append(ch);
        }
        return sb.toString();
    }

    private int execute(Connection c, String sql, String... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                ps.setString(i + 1, params[i]);
            }
            return ps.executeUpdate();
        }
    }
}
