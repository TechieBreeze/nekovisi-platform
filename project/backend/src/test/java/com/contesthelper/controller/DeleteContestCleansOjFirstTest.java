package com.contesthelper.controller;

import com.contesthelper.dto.ContestResponse;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestOjEntity;
import com.contesthelper.model.OjConfig;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestOjEntityRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.service.ContestPushService;
import com.contesthelper.service.RegistrationFormGuard;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 「先清后删」：DELETE /api/contests/{id} 不再拦「已同步到 DOMjudge」的比赛，
 * 改为删之前先去 DJ 上再清一遍。
 *
 * <p><b>被消灭的死局</b>：原实现两个守卫把删除和清理互相锁死 ——
 * <ul>
 *   <li>想删比赛 → {@code ojContestId != null} 守卫回 400；</li>
 *   <li>想清 {@code ojContestId} → 只能走
 *       {@code PushTaskService.startCleanupTask}，而它对 {@code archived} 直接
 *       {@code return false}（"清理已由归档流程完成"），静默什么都不做。</li>
 * </ul>
 * 而 {@code VALID_TRANSITIONS} 里 {@code archived → 空}，状态也回不去。
 * 实测过：{@code POST /cleanup → started:false} + {@code DELETE → 400}。
 * 本类锁住"删除这条路真的通了"。
 *
 * <p><b>用 @SpringBootTest 而不是纯 Mockito</b>：判据涉及 {@code contests} /
 * {@code contest_oj_entities} / {@code registration_forms} 三处真实状态，
 * 结论又必须以"落库后的状态"为准（Contest 无 @DynamicUpdate，merge 语义与
 * 定向 UPDATE 差异很大）。
 *
 * <p><b>为什么 spy {@link ContestPushService} 而不是 {@code PushTaskService}</b>：
 * 断的正是"同步直调 cleanupContestEntities"这件事。走 startCleanupTask 的话
 * 它内部是后台线程 + 对 archived 直接 return false，既观察不到调用，
 * 也不可能稳定断出"删之前就调过"这个时序。
 */
@SpringBootTest
@ActiveProfiles("test")
class DeleteContestCleansOjFirstTest {

    @Autowired ContestsController controller;
    @Autowired ContestRepository contests;
    @Autowired ContestOjEntityRepository ojEntities;
    @Autowired OjConfigRepository ojConfigs;
    @Autowired RegistrationFormRepository forms;
    @Autowired TransactionTemplate tx;
    @Autowired EntityManager em;

    @MockitoSpyBean ContestPushService contestPushService;
    @MockitoSpyBean RegistrationFormGuard guard;

    @org.junit.jupiter.api.BeforeEach
    void resetSpy() {
        // 计数类断言要求每个用例的起点是 0：@MockitoSpyBean 的 mock 在整个
        // Spring context 生命周期内复用，上个用例调过 cleanup 会污染本个用例的
        // cleanupCallCount()。
        org.mockito.Mockito.clearInvocations(contestPushService, guard);
    }

    // ─────────────────── fixture ───────────────────

    private Long newForm(String name) {
        RegistrationForm f = new RegistrationForm();
        f.setName(name);
        f.setFields(new ArrayList<>());
        f.setSourceGroups(new java.util.HashMap<>());
        f.setCreatedAt(LocalDateTime.now());
        f.setUpdatedAt(LocalDateTime.now());
        return forms.save(f).getId();
    }

    private Long newOjConfig(String baseUrl) {
        return ojConfigs.save(OjConfig.builder()
                .name("oj-" + System.nanoTime())
                .baseUrl(baseUrl)
                .username("u")
                .password("p")
                .ojType("domjudge")
                .isActive(true)
                .createdAt(LocalDateTime.now())
                .updatedAt(LocalDateTime.now())
                .build()).getId();
    }

    private Contest newContest(String name, String prefix, Long formId,
                               Long ojConfigId, String status, String ojContestId) {
        return tx.execute(t -> {
            Contest c = new Contest();
            c.setName(name);
            c.setPrefix(prefix);
            c.setFormId(formId);
            c.setOjConfigId(ojConfigId);
            c.setStatus(status);
            c.setOjContestId(ojContestId);
            c.setPasswordLength(10);
            c.setPenaltyTime(20);
            c.setIsPublic(true);
            c.setExportFields(new ArrayList<>());
            c.setCreatedAt(LocalDateTime.now());
            c.setUpdatedAt(LocalDateTime.now());
            return contests.save(c);
        });
    }

    private void ojEntity(Long contestId, String type, String entityId) {
        tx.executeWithoutResult(t -> {
            ContestOjEntity e = new ContestOjEntity();
            e.setContestId(contestId);
            e.setEntityType(type);
            e.setEntityId(entityId);
            e.setEntityName(entityId);
            e.setCreatedAt(LocalDateTime.now());
            ojEntities.save(e);
        });
    }

    private String ojContestIdInDb(Long contestId) {
        return tx.execute(t -> {
            Object o = em.createNativeQuery("select oj_contest_id from contests where id = ?1")
                    .setParameter(1, contestId).getSingleResult();
            return o == null ? null : o.toString();
        });
    }

    private String pfx(String s) {
        return s + (System.nanoTime() % 100000);
    }

    /**
     * 断「以正确的 contestId 调过 cleanup」，并把说明写进失败消息。
     *
     * <p>为什么不是 {@code verify(mock).method(id).as(msg)}：Mockito 的
     * {@code verify(mock)} / {@code verify(mock, mode)} 返回的是 mock 本身或 void，
     * 链式 {@code .as(...)} 编不过（实测编译期报"找不到符号 as"）。所以先用
     * AssertJ 断调用次数（能带说明），再用 verify 断参数。
     */
    private void verifyCleanedUp(Long contestId, String why) {
        assertThat(cleanupCallCount()).as(why).isGreaterThanOrEqualTo(1L);
        org.mockito.Mockito.verify(contestPushService, org.mockito.Mockito.atLeastOnce())
                .cleanupContestEntities(contestId);
    }

    /**
     * cleanupContestEntities 被调用的次数。
     *
     * <p>不用 {@code verify(..., never())} 而是数 invocations：Mockito 的
     * {@code verify(mock, never()).method()} 返回的是 mock 本身（不是
     * VerificationMode），链式 .as() 编不过。数 invocations 还能额外读到"调了几次"，
     * 比 never() 更有信息量。
     */
    private long cleanupCallCount() {
        return org.mockito.Mockito.mockingDetails(contestPushService)
                .getInvocations().stream()
                .filter(i -> i.getMethod().getName().equals("cleanupContestEntities"))
                .count();
    }

    private Map<String, Object> cleanupResult(int deleted, int failed, List<String> errors) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("deleted", deleted);
        m.put("failed", failed);
        m.put("errors", errors);
        return m;
    }

    // ─────────────────── 用例 ───────────────────

    /**
     * ① 核心：archived + {@code ojContestId != null} → 删除成功，且**删之前调了清理**。
     *
     * <p>断言的判别力在两处，缺一不可：
     * <ul>
     *   <li>{@code verify(contestPushService).cleanupContestEntities(id)} ——
     *       改回"直接抛 400"则本条在第一个断言就红（调用从未发生）；</li>
     *   <li>{@code contests.findById} 为空 ——
     *       改成"清了 OJ 但忘了删本地比赛"（只 cleanup 不 delete）也会红。</li>
     * </ul>
     * 顺序（cleanup 在 delete 之前）由代码结构保证：cleanup 在事务外的第 2 步，
     * delete 在第 3 步的短事务里；本条用「DELETE 返回时比赛已不存在且
     * cleanup 已被调用」来覆盖这个组合。
     */
    @Test
    void 归档比赛有ojContestId_删除成功且先清了OJ() {
        Long formId = newForm("coj-a-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("已归档有 OJ", pfx("COJA"), formId, ojId, "archived", "coj-a-contest");
        doReturn(cleanupResult(3, 0, List.of())).when(contestPushService).cleanupContestEntities(anyLong());
        try {
            ContestResponse resp = controller.deleteContest(c.getId());

            verifyCleanedUp(c.getId(), "删除前必须真的调 DJ 清理（这是本次修复的全部意义）");
            assertThat(resp).as("删除成功必须返回 200 体").isNotNull();
            assertThat(contests.findById(c.getId()))
                    .as("清理完必须把本地比赛真删掉").isEmpty();
            assertThat(resp.getName()).as("响应是删除前那场比赛的快照").isEqualTo(c.getName());
        } finally {
            ojEntities.deleteByContestId(c.getId());
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * ② {@code ojContestId == null} 但 {@code contest_oj_entities} 有行 → 也走清理。
     *
     * <p>这是"或"的另一半：原实现的 {@code ojEntityCount > 0} 守卫在这里被换成
     * 同样的"先清"。删掉第二个条件（只留 id 判断）本条立刻红 —— 因为
     * {@code ojContestId} 是 null，cleanup 一次都不会被调。
     */
    @Test
    void 归档比赛无ojContestId但有OJ实体_同样先清后删() {
        Long formId = newForm("coj-b-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("仅剩实体", pfx("COJB"), formId, ojId, "archived", null);
        ojEntity(c.getId(), "team", "COJB-001");
        assertThat(ojContestIdInDb(c.getId()))
                .as("前置：确实没有 oj_contest_id，本条断的只能是 entities 那个条件").isNull();
        doReturn(cleanupResult(1, 0, List.of())).when(contestPushService).cleanupContestEntities(anyLong());
        try {
            controller.deleteContest(c.getId());

            verifyCleanedUp(c.getId(), "entities 非空就是「声称同步过 OJ」，必须清");
            assertThat(contests.findById(c.getId())).as("比赛必须被删掉").isEmpty();
        } finally {
            ojEntities.deleteByContestId(c.getId());
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * ③ 任何 OJ 痕迹都没有 → <b>不</b>调 cleanup（不制造无谓的远程调用）。
     *
     * <p>这是"选型决定"的反向锁定：把判据写成无条件 cleanup 会让每场删除都去
     * 打一次 DJ（配置可用时是 5+ 次远程 HTTP），是真实的行为退化。
     * {@code never()} 断的就是这个。
     */
    @Test
    void 无任何OJ痕迹_删除成功且不调cleanup() {
        Long formId = newForm("coj-c-" + System.nanoTime());
        Contest c = newContest("干净比赛", pfx("COJC"), formId, null, "archived", null);
        assertThat(ojEntities.countByContestId(c.getId()))
                .as("前置：没有实体").isZero();
        try {
            controller.deleteContest(c.getId());

            assertThat(cleanupCallCount())
                    .as("没有任何 OJ 痕迹时不该发起远程清理").isZero();
            assertThat(contests.findById(c.getId())).as("比赛必须被删掉").isEmpty();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
        }
    }

    /**
     * ④ {@code archiving} 仍然拒绝删除，且**一次 cleanup 都不能发起**。
     *
     * <p>这条守的是另一个维度：{@code archiving} 期间 {@code PushTaskService}
     * 的后台 cleanup 任务正在跑，此刻删比赛会抢同一批实体、抢它要冻结的报名表。
     * 所以它与"先清后删"无关，必须原样保留。
     * 变异敏感：把 {@code "archiving".equals(...)} 那行删掉 → 不抛异常 → 本条红。
     */
    @Test
    void archiving中的比赛仍然拒绝删除_且不发起清理() {
        Long formId = newForm("coj-d-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("清理中", pfx("COJD"), formId, ojId, "archiving", "coj-d-contest");
        doReturn(cleanupResult(0, 0, List.of())).when(contestPushService).cleanupContestEntities(anyLong());
        try {
            assertThatThrownBy(() -> controller.deleteContest(c.getId()))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("归档");

            assertThat(cleanupCallCount())
                    .as("拒删时绝不能顺手清 OJ（会和后台归档任务打架）").isZero();
            assertThat(contests.findById(c.getId())).as("拒删后比赛必须还在").isPresent();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * ⑤ 边界：{@code ojContestId != null} 但 OJ 配置行已被删 → <b>告警但不拦</b>，删除照做。
     *
     * <p>这正是 cleanupContestEntities 的静默早返回：{@code ojConfigId == null} 或
     * {@code findById} 为空时 {@code return cleanupResult("OJ 配置不存在")}，不抛
     * 异常、一个远端请求都不发、id 也不清。
     *
     * <p><b>为什么不拦</b>：没有 base_url/凭据，物理上无从删起；拦下来 = 这场
     * 比赛永远删不掉，正是本次要消灭的死局换个形式复活。残留的
     * {@code oj_contest_id} 随比赛行一起消失，代价是 DJ 上可能留一个孤儿比赛，
     * 由 {@code cleanupOjBeforeDelete} 的 WARN 日志兜底（里面带 id/prefix/ojContestId，
     * 运维要手工清时找得到）。这与 {@code createContest} 里"同步 OJ 失败不影响建赛"
     * 是同一个约定：本地主数据归用户决定，外部系统只留告警。
     *
     * <p><b>判别力</b>：本条断的是"返回 {deleted:0, errors:[OJ 配置不存在]} 之后
     * 比赛仍然被删掉"。若实现改成对这个 errors 抛 400 → 比赛还在 → 断言红。
     */
    @Test
    void ojContestId在但OJ配置已删_告警不拦_删除成功() {
        Long formId = newForm("coj-e-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("配置已删", pfx("COJE"), formId, ojId, "archived", "coj-e-contest");
        // 模拟 DELETE /api/oj-configs/{id}（该端点不检查引用，所以这个状态真实可达）
        ojConfigs.deleteById(ojId);
        // 这正是 cleanupContestEntities 在找不到配置时的返回值
        doReturn(cleanupResult(0, 0, List.of("OJ 配置不存在")))
                .when(contestPushService).cleanupContestEntities(anyLong());
        try {
            assertThat(controller.deleteContest(c.getId()))
                    .as("配置没了也要删得掉，否则又回到死局").isNotNull();

            verify(contestPushService).cleanupContestEntities(c.getId());
            assertThat(contests.findById(c.getId()))
                    .as("OJ 配置不存在只是告警，不构成拒删理由").isEmpty();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
        }
    }

    /**
     * ⑥ 边界：cleanup <b>部分失败</b>（user/team 删了但 contest 删失败）→ 放行 + 留痕。
     *
     * <p>策略与 ⑤ 同源：{@code failed > 0} / {@code errors} 非空只记 WARN。
     * 理由：DJ 侧残留不影响本地这行数据的删除价值，而拦着会让用户再也删不掉
     * 这场比赛；残留物的去路是日志（含 contestId/prefix/ojContestId/errors）。
     *
     * <p><b>判别力</b>：断的是"有 failed/errors 之后比赛仍被删掉"。
     * 若把策略改成遇错即抛 → 比赛还在 → 红。
     */
    @Test
    void cleanup部分失败_放行删除且比赛真被删() {
        Long formId = newForm("coj-f-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("部分失败", pfx("COJF"), formId, ojId, "archived", "coj-f-contest");
        doReturn(cleanupResult(2, 1, List.of("删除 contest coj-f-contest: 500")))
                .when(contestPushService).cleanupContestEntities(anyLong());
        try {
            assertThat(controller.deleteContest(c.getId())).isNotNull();

            verify(contestPushService).cleanupContestEntities(c.getId());
            assertThat(contests.findById(c.getId()))
                    .as("部分失败不构成拒删理由（否则比赛永远删不掉）").isEmpty();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * ⑦ 边界：cleanup <b>抛异常</b>（网络不可达等）→ 放行删除。
     *
     * <p>与 ⑤⑥ 同一个约定。这里额外锁住"异常被吞掉而不是冒泡"：冒泡会让
     * DELETE 回 500，而本地删除本来就不该被外部系统拖垮。
     * 若实现改成不 catch → 异常冒出 → 断言红。
     */
    @Test
    void cleanup抛异常_仍然放行删除() {
        Long formId = newForm("coj-g-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("cleanup 炸了", pfx("COJG"), formId, ojId, "archived", "coj-g-contest");
        doThrow(new IllegalStateException("模拟 DJ 不可达"))
                .when(contestPushService).cleanupContestEntities(anyLong());
        try {
            assertThat(controller.deleteContest(c.getId()))
                    .as("cleanup 抛异常不得冒泡成 500，本地删除继续").isNotNull();

            verify(contestPushService).cleanupContestEntities(c.getId());
            assertThat(contests.findById(c.getId())).isEmpty();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * ⑧ 事务边界：cleanup 的远程 HTTP 必须在 delete 的事务<b>之外</b>。
     *
     * <p>本条不是靠 mock 观察的，而是靠一个可观测的事实：cleanup 是在
     * {@code deleteContest} 的**第 2 步**（无事务）调的，delete+flush+解冻在
     * 第 3 步的短事务里。如果有人把 {@code cleanupOjBeforeDelete} 挪进
     * {@code transactionTemplate.execute(...)} 块内（最可能的回归方向：
     * "顺手把整个方法重新加回 @Transactional"），那么 cleanup 里那串
     * 远程 HTTP 就会在事务里跑、长时间占着 Hikari 连接。
     *
     * <p><b>怎么做到不依赖实现细节地观测</b>：spy 让 cleanup 在被调用的那一刻
     * 读一次「当前线程是否处于活动事务」。Spring 的
     * {@code TransactionSynchronizationManager.isActualTransactionActive()}
     * 在事务外调 cleanup 必然是 {@code false}；一旦被挪进 execute 块就变
     * {@code true}。这条对"重新加回 @Transactional"和"挪进 execute 块"两种
     * 回归都敏感。
     */
    @Test
    void cleanup的远程调用不在删除事务内() {
        Long formId = newForm("coj-h-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("事务边界", pfx("COJH"), formId, ojId, "archived", "coj-h-contest");

        // cleanup 被调用时"当前线程是否在事务中"记在这里
        java.util.concurrent.atomic.AtomicBoolean inTxDuringCleanup =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswerRecording(inTxDuringCleanup);
        try {
            controller.deleteContest(c.getId());

            assertThat(inTxDuringCleanup.get())
                    .as("cleanupContestEntities 含远程 HTTP，绝不能在删除事务内调用"
                            + "（B5 / Round 4：否则整个清理期间占着 Hikari 连接）")
                    .isFalse();
            assertThat(contests.findById(c.getId())).as("比赛必须被删掉").isEmpty();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    private void doAnswerRecording(java.util.concurrent.atomic.AtomicBoolean slot) {
        org.mockito.Mockito.doAnswer(inv -> {
            slot.set(org.springframework.transaction.support.TransactionSynchronizationManager
                    .isActualTransactionActive());
            return cleanupResult(1, 0, List.of());
        }).when(contestPushService).cleanupContestEntities(anyLong());
    }

    /**
     * ⑨ 顺序：解冻必须仍然发生在 delete+flush <b>之后</b>。
     *
     * <p>本次改动把删除搬进了 {@code transactionTemplate} 短事务，最容易引入的
     * 回归就是"把解冻误放到事务块之外"（在 delete 之前解冻）。那样的话
     * {@code unfreezeIfUnreferenced} 查引用时本场还在，会判定"仍被引用"而拒解冻 ——
     * 表被永久锁死。这条断的是解冻时点的正确性，与 {@code DeleteContestUnfreezeOrderTest}
     * 的 ①②④ 互补（那几条断的是终态，这条断的是时序）。
     *
     * <p><b>怎么观测时序</b>：spy 的 {@code doAnswer} 里读一次
     * "本场比赛此刻还在不在库里"，必须为 {@code false} —— 即 delete+flush
     * 已经发生。
     */
    @Test
    void 解冻发生在删除之后_表能正常解锁() {
        Long formId = newForm("coj-i-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("解冻时序", pfx("COJI"), formId, ojId, "archived", "coj-i-contest");
        guard.freeze(formId);
        assertThat(forms.findFrozenFlag(formId)).as("前置：表确实冻上了").isEqualTo(Boolean.TRUE);

        java.util.concurrent.atomic.AtomicBoolean contestStillInDbAtUnfreeze =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        org.mockito.Mockito.doAnswer(inv -> {
            // 先记时序，再用 callRealMethod 真解冻 —— 只 record 不放行的话
            // 表会一直冻着，本条最后那条 frozen==false 的断言必然红
            //（那就变成在测 stub 自己，不是测被测代码）。
            Boolean present = tx.execute(t -> {
                Object o = em.createNativeQuery("select id from contests where id = ?1")
                        .setParameter(1, c.getId()).getResultList();
                return !((List<?>) o).isEmpty();
            });
            contestStillInDbAtUnfreeze.set(Boolean.TRUE.equals(present));
            return inv.callRealMethod();
        }).when(guard).unfreezeIfUnreferenced(formId);
        try {
            controller.deleteContest(c.getId());

            assertThat(contestStillInDbAtUnfreeze.get())
                    .as("解冻时本场比赛必须已经从库里消失，否则守卫判定'仍被引用'而拒解冻，"
                            + "这张表被永久锁死")
                    .isFalse();
            assertThat(contests.findById(c.getId())).isEmpty();
            assertThat(forms.findFrozenFlag(formId))
                    .as("删掉归档比赛后表必须解冻（archived 不算占用）").isEqualTo(Boolean.FALSE);
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * ⑩ 有 OJ 痕迹的归档比赛被删后，报名表同样解冻（"别把解冻丢掉"）。
     *
     * <p>与 ⑨ 配对：⑨ 断时序，本条断"有 cleanup 的路径上也解冻了"。
     * 若实现把解冻挪进 {@code if (!claimsOj)} 分支 → 本条红。
     */
    @Test
    void 有OJ痕迹的归档比赛被删后_报名表照样解冻() {
        Long formId = newForm("coj-j-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("带 OJ 被删", pfx("COJJ"), formId, ojId, "archived", "coj-j-contest");
        guard.freeze(formId);
        doReturn(cleanupResult(2, 0, List.of())).when(contestPushService).cleanupContestEntities(anyLong());
        try {
            controller.deleteContest(c.getId());

            verify(contestPushService).cleanupContestEntities(c.getId());
            assertThat(contests.findById(c.getId())).isEmpty();
            assertThat(forms.findFrozenFlag(formId))
                    .as("走 cleanup 路径时也不能丢解冻，否则这张表被永久锁死")
                    .isEqualTo(Boolean.FALSE);
        } finally {
            ojEntities.deleteByContestId(c.getId());
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }
}
