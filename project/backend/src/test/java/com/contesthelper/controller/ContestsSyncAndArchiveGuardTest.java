package com.contesthelper.controller;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestOjEntity;
import com.contesthelper.model.OjConfig;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestOjEntityRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.service.DomjudgeContestService;
import com.contesthelper.service.PushTaskService;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 两个已定位缺陷的回归网：
 *
 * <ol>
 *   <li><b>D1 静默无操作</b>：{@code POST /{id}/create-oj-contests} 在比赛没配
 *       start_time/duration 时两个同步 if 都不进，不写库，返回 200 +
 *       {@code errors:[]} —— 调用方完全看不出同步根本没发生
 *       （oj_contest_id 仍是 NULL）。</li>
 *   <li><b>D2 归档漏清 OJ</b>：归档分支只看 {@code ojEntityCount > 0}，
 *       于是"同步过但 entities 为空"的比赛被当成没同步过直接归档，
 *       oj_contest_id 留库成为死数据（deleteContest 又永久拒删）。</li>
 * </ol>
 *
 * <p><b>为什么用 @SpringBootTest 而不是纯 Mockito</b>：D2 的判据要读
 * {@code oj_contest_id} / {@code contest_oj_entities} / {@code oj_configs`
 * 三处真实状态，而结论又必须以"落库后的状态"为准。纯 mock 下断言的是
 * in-memory 对象，{@code contests.save(contest)} 里改的东西和库里不是一回事
 * （Contest 无 @DynamicUpdate，merge 语义与定向 UPDATE 差异很大）。
 * 这里用真实 DB 跑，端点逻辑与持久化往返一起被覆盖。
 *
 * <p><b>断言纪律</b>：errors 的断言断的是**内容**（缺哪个字段、用什么字段名），
 * 不是 {@code size() > 0} —— 后者对"报了句无关的话"也成立。
 */
@SpringBootTest
@ActiveProfiles("test")
class ContestsSyncAndArchiveGuardTest {

    @Autowired ContestsController controller;
    @Autowired ContestRepository contests;
    @Autowired ContestOjEntityRepository ojEntities;
    @Autowired OjConfigRepository ojConfigs;
    @Autowired RegistrationFormRepository forms;
    @Autowired TransactionTemplate tx;
    @Autowired EntityManager em;

    // 关键 spy：cleanup 是**异步后台线程**跑的，测试要断言"走了清理路径"
    // 只能断言 startCleanupTask 被调用 + 状态进了 archiving。把它 spy 掉
    // 就能观察调用，同时不让真实线程去连 DOMjudge。
    @MockitoSpyBean PushTaskService pushTaskService;
    // 同步路径的远程 HTTP：mock 掉以保证测试不依赖 DOMjudge 可用。
    @MockitoSpyBean DomjudgeContestService domjudgeContestService;

    @org.junit.jupiter.api.BeforeEach
    void reserveCleanupWithoutStartingRemoteWorker() {
        org.mockito.Mockito.doReturn(true).when(pushTaskService).startCleanupTask(any());
    }

    // ─────────────────── fixture ───────────────────

    private Long newForm(String name) {
        RegistrationForm f = new RegistrationForm();
        f.setName(name);
        f.setFields(new ArrayList<>());
        f.setSourceGroups(new HashMap<>());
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

    private Contest newContest(String name, String prefix, Long formId, Long ojConfigId, String status) {
        return tx.execute(t -> {
            Contest c = new Contest();
            c.setName(name);
            c.setPrefix(prefix);
            c.setFormId(formId);
            c.setOjConfigId(ojConfigId);
            c.setStatus(status);
            c.setPasswordLength(10);
            c.setPenaltyTime(20);
            c.setIsPublic(true);
            c.setExportFields(new ArrayList<>());
            c.setCreatedAt(LocalDateTime.now());
            c.setUpdatedAt(LocalDateTime.now());
            return contests.save(c);
        });
    }

    private String statusInDb(Long contestId) {
        return tx.execute(t -> em.createNativeQuery("select status from contests where id = ?1")
                .setParameter(1, contestId).getSingleResult().toString());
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

    @SuppressWarnings("unchecked")
    private List<String> errorsOf(Map<String, Object> resp) {
        assertThat(resp).as("响应体必须有 errors 键（下游 read errors 依赖它）").containsKey("errors");
        return (List<String>) resp.get("errors");
    }

    // ─────────────────── 缺陷 1：create-oj-contests 静默无操作 ───────────────────

    /**
     * D1 核心：没配时间的比赛调 create-oj-contests，errors 必须点名缺 start_time。
     *
     * <p>变异敏感点：把 {@code errors.add(missingContestTime)} 删掉（或退回成
     * 静默 if 跳过），本条立刻红 —— 它断的是 errors 列表里**出现了
     * "start_time" 这个字段名**，不是"有错"。
     */
    @Test
    void 没配时间的比赛同步_必须报出缺start_time() {
        Long formId = newForm("d1-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D1 无时间", pfx("D1"), formId, ojId, "preparing");
        try {
            Map<String, Object> resp = controller.createOjContests(c.getId());

            List<String> errors = errorsOf(resp);
            assertThat(errors)
                    .as("没配时间就必须有 errors，且要说明缺什么 —— 静默 200+errors:[] 等于骗调用方")
                    .isNotEmpty();
            assertThat(errors)
                    .as("必须点名 start_time（正赛开赛时间），不能只说「时间没配」")
                    .anyMatch(e -> e.contains("start_time") && e.contains("正赛"));
            assertThat(resp.get("contest")).as("没同步成功时 contest 必须是 null").isNull();
            assertThat(ojContestIdInDb(c.getId()))
                    .as("前置确认：本用例真的没同步成功，库里 id 仍为空").isNull();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /** 缺 duration（配了 start_time）时，点名的必须是 duration 而不是 start_time。 */
    @Test
    void 只配了开始时间_报错必须点名duration() {
        Long formId = newForm("d1b-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D1 缺时长", pfx("D1B"), formId, ojId, "preparing");
        tx.executeWithoutResult(t -> {
            Contest c2 = contests.findById(c.getId()).orElseThrow();
            c2.setStartTime("2026-12-01 09:00:00");
            contests.save(c2);
        });
        try {
            List<String> errors = errorsOf(controller.createOjContests(c.getId()));

            assertThat(errors)
                    .as("配了 start_time 缺 duration → 点名的必须是 duration")
                    .anyMatch(e -> e.contains("duration") && !e.contains("start_time"));
            assertThat(ojContestIdInDb(c.getId())).isNull();
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * 热身赛配了一半时，提示必须点名 warmup_* 字段。
     *
     * <p>与「热身赛完全没配」分开：后者是正常业务（很多比赛没有热身赛），
     * 报它就是噪音。见下一条。
     */
    @Test
    void 热身赛配了一半_必须点名warmup字段() {
        Long formId = newForm("d1c-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D1 热身赛半配", pfx("D1C"), formId, ojId, "preparing");
        tx.executeWithoutResult(t -> {
            Contest c2 = contests.findById(c.getId()).orElseThrow();
            // 正赛时间配齐（模拟只有正赛同步成功的场景），热身赛只配了开始时间
            c2.setStartTime("2026-12-01 09:00:00");
            c2.setDuration("5:00:00");
            c2.setWarmupStartTime("2026-12-01 08:00:00");
            contests.save(c2);
        });
        try {
            // 让正赛同步"失败"：桩必须返回 {ok:false,error}，**不能 doThrow** ——
            // 真实的 createOrUpdateDomjudgeContest 自己 catch 住所有异常并返回
            // error 字段（见 DomjudgeContestService 的 catch 分支），用 doThrow
            // 会让异常穿透到 controller，测的就不是产品的行为而是桩的形状。
            doReturn(Map.of("ok", false, "error", "测试桩：正赛远程同步失败"))
                    .when(domjudgeContestService).createOrUpdateDomjudgeContest(any(), any());

            List<String> errors = errorsOf(controller.createOjContests(c.getId()));

            assertThat(errors)
                    .as("热身赛配了一半必须点名 warmup_duration")
                    .anyMatch(e -> e.contains("warmup_duration") && e.contains("热身赛"));
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * 反向断言：热身赛**完全没配**是正常业务，不能报它。
     *
     * <p>这条是对上一条的判别力校准：若 describeMissingTimeFields 写成
     * "热身赛一律提示"，本条红；若写成"两个字段都空时对热身赛保持沉默"，
     * 上面的 warmup 用例也红（配了一半仍会报）。两条合起来钉死
     * "只在配了一半时提示"这个口径。
     */
    @Test
    void 只有正赛且时间配齐_不应报热身赛相关的错() {
        Long formId = newForm("d1d-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D1 只有正赛", pfx("D1D"), formId, ojId, "preparing");
        tx.executeWithoutResult(t -> {
            Contest c2 = contests.findById(c.getId()).orElseThrow();
            c2.setStartTime("2026-12-01 09:00:00");
            c2.setDuration("5:00:00");
            // warmup_* 保持 null（正常业务）
            contests.save(c2);
        });
        try {
            doReturn(Map.of("ok", false, "error", "测试桩：远程同步失败"))
                    .when(domjudgeContestService).createOrUpdateDomjudgeContest(any(), any());

            List<String> errors = errorsOf(controller.createOjContests(c.getId()));

            assertThat(errors)
                    .as("没有热身赛是正常业务，报它就是噪音。实际 errors=%s", errors)
                    .noneMatch(e -> e.contains("热身赛"));
            assertThat(errors)
                    .as("时间配齐后 errors 只该有远程失败那条，不能再有「缺时间」类提示。实际=%s", errors)
                    .noneMatch(e -> e.contains("未同步到 OJ"));
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * 空白串（""）也必须当作「没配」。
     *
     * <p>库里确实能存到 ""：ContestCreate 对 startTime/duration 是原样透传，
     * 不做归一化。原先只查 != null 会把 "" 送去 formatTimeForDj，报出来的是
     * DOMjudge 侧的 400，与"用户没配时间"完全两回事。
     */
    @Test
    void 时间是空字符串_同样必须报缺时间而不是发远程请求() {
        Long formId = newForm("d1e-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D1 空串", pfx("D1E"), formId, ojId, "preparing");
        tx.executeWithoutResult(t -> {
            Contest c2 = contests.findById(c.getId()).orElseThrow();
            c2.setStartTime("");     // 空串，不是 null
            c2.setDuration("  ");
            contests.save(c2);
        });
        try {
            List<String> errors = errorsOf(controller.createOjContests(c.getId()));

            assertThat(errors)
                    .as("空串 = 没配，必须报缺时间；否则会把空时间发给 DOMjudge 换一个看不懂的 400")
                    .anyMatch(e -> e.contains("start_time") && e.contains("duration"));
            verify(domjudgeContestService, never())
                    .createOrUpdateDomjudgeContest(any(), any());
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    // ─────────────────── 缺陷 2：归档分支的 OJ 清理判据 ───────────────────

    /**
     * D2 核心：{@code ojContestId != null} 但 entities == 0 的比赛，
     * 归档必须走清理路径（置 archiving + 启动 cleanup），不能直接 archiveContest。
     *
     * <p>这是本次修复判据「或」的那一半。旧代码判 {@code ojEntityCount > 0 &&
     * ojConfigId != null}，本场 entities=0 → 走 else → 直接归档、oj_contest_id
     * 永远留着。
     */
    @Test
    void 有ojContestId但没有实体_归档必须走清理路径() {
        Long formId = newForm("d2-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D2 空实体", pfx("D2"), formId, ojId, "finished");
        tx.executeWithoutResult(t -> {
            Contest c2 = contests.findById(c.getId()).orElseThrow();
            c2.setOjContestId("d2contest");
            contests.save(c2);
        });
        assertThat(ojEntities.countByContestId(c.getId()))
                .as("前置：entities 确实是空的，否则本用例证明不了什么").isZero();
        try {
            controller.updateContestStatus(c.getId(), statusUpdate("archived"));

            assertThat(statusInDb(c.getId()))
                    .as("走清理路径应先置中间态 archiving（清理成功后才 archived），而不是直接 archived")
                    .isEqualTo("archiving");
            verify(pushTaskService).startCleanupTask(c.getId());
            verify(pushTaskService, never()).archiveContest(c.getId());
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * 反向锚点：确实没有任何 OJ 痕迹的比赛，归档要**立刻**完成（不经过 archiving）。
     *
     * <p>与上一条配对，把"或"的另一半钉死。若把判据写成无条件清理，
     * 本条红（状态会停在 archiving）；若把判据退回单看 entities，上一条红。
     */
    @Test
    void 完全没同步过的比赛_归档应立即完成不进archiving() {
        Long formId = newForm("d2b-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D2 干净", pfx("D2B"), formId, ojId, "finished");
        assertThat(ojEntities.countByContestId(c.getId())).isZero();
        try {
            controller.updateContestStatus(c.getId(), statusUpdate("archived"));

            assertThat(statusInDb(c.getId()))
                    .as("没有任何 OJ 痕迹时归档是纯本地动作，必须直接到 archived")
                    .isEqualTo("archived");
            verify(pushTaskService).archiveContest(c.getId());
            verify(pushTaskService, never()).startCleanupTask(c.getId());
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * 边界：{@code ojContestId == null} 但 entities &gt; 0（历史脏数据）也走清理。
     *
     * <p>这是"或"的另一半。单看 ojContestId 会漏掉它，而 entities 表才是
     * "到底要删哪些 user/team"的唯一清单 —— 账号不清理就是脏数据。
     */
    @Test
    void 没有ojContestId但有实体_归档仍走清理路径() {
        Long formId = newForm("d2c-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D2 有实体无id", pfx("D2C"), formId, ojId, "finished");
        ojEntities.save(ojEntity(c.getId(), "team", "D2C-001", "队伍1"));
        assertThat(ojContestIdInDb(c.getId()))
                .as("前置：确实没有 oj_contest_id").isNull();
        try {
            controller.updateContestStatus(c.getId(), statusUpdate("archived"));

            assertThat(statusInDb(c.getId()))
                    .as("entities 是删 user/team 的唯一清单，有就必须走清理")
                    .isEqualTo("archiving");
            verify(pushTaskService).startCleanupTask(c.getId());
            verify(pushTaskService, never()).archiveContest(c.getId());
        } finally {
            ojEntities.deleteByContestId(c.getId());
            contests.deleteById(c.getId());
            forms.deleteById(formId);
            ojConfigs.deleteById(ojId);
        }
    }

    /**
     * 边界：{@code ojContestId != null} 但 OJ 配置已被删 → <b>拒绝归档</b>。
     *
     * <p>为什么必须拒：cleanupContestEntities 在 ojConfigId 缺失时返回
     * {"deleted":0,"errors":["OJ 配置不存在"]} 且**不抛异常**，runCleanup 于是
     * 照常把比赛置 archived，而清 entities / 清 oj_contest_id 的代码全在那个
     * 提前 return 之后，一次都没跑。结果 = "archived + oj_contest_id 还在"，
     * 正是本次修复要消灭的死局换个入口复活。所以要在写状态之前拦住。
     *
     * <p>断言状态**没变**（仍在 finished）：这是本用例真正的判别力 ——
     * 若实现改成"照常归档"，startCleanupTask 会被调用而本条红。
     */
    @Test
    void ojContestId在但OJ配置已删_拒绝归档且状态不变() {
        Long formId = newForm("d2d-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D2 配置已删", pfx("D2D"), formId, ojId, "finished");
        tx.executeWithoutResult(t -> {
            Contest c2 = contests.findById(c.getId()).orElseThrow();
            c2.setOjContestId("d2dcontest");
            contests.save(c2);
        });
        // 删掉 OJ 配置，模拟 DELETE /api/oj-configs/{id}（该端点不检查引用）
        ojConfigs.deleteById(ojId);
        try {
            assertThatThrownBy(() -> controller.updateContestStatus(c.getId(), statusUpdate("archived")))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("OJ");

            assertThat(statusInDb(c.getId()))
                    .as("拒绝归档时状态必须**不变**（不能先置 archiving 再失败）")
                    .isEqualTo("finished");
            verify(pushTaskService, never()).startCleanupTask(c.getId());
            verify(pushTaskService, never()).archiveContest(c.getId());
            assertThat(ojContestIdInDb(c.getId()))
                    .as("拒绝归档不得顺手清库：用户可能重建配置后重试")
                    .isEqualTo("d2dcontest");
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
        }
    }

    /**
     * 边界：{@code ojContestId == null} 且 OJ 配置也被删，但 entities 为空。
     *
     * <p>此时 claimsOj 为 false，走普通归档 —— 没有 OJ 痕迹可清，
     * OJ 配置在不在与归档无关。用来钉死 describeUnreachableOjConfig 不会被
     * 无条件调用（否则"没同步过的比赛也归档不了"，那就是把归档功能整体打死）。
     */
    @Test
    void 没同步过且OJ配置也删了_归档照常完成() {
        Long formId = newForm("d2e-" + System.nanoTime());
        Long ojId = newOjConfig("http://127.0.0.1:1/never-used");
        Contest c = newContest("D2 全空", pfx("D2E"), formId, ojId, "finished");
        ojConfigs.deleteById(ojId);
        try {
            controller.updateContestStatus(c.getId(), statusUpdate("archived"));

            assertThat(statusInDb(c.getId()))
                    .as("没有任何 OJ 痕迹时，OJ 配置被删不该影响归档")
                    .isEqualTo("archived");
            verify(pushTaskService).archiveContest(c.getId());
        } finally {
            contests.deleteById(c.getId());
            forms.deleteById(formId);
        }
    }

    // ─────────────────── helpers ───────────────────

    private ContestOjEntity ojEntity(Long contestId, String type, String id, String name) {
        ContestOjEntity e = new ContestOjEntity();
        e.setContestId(contestId);
        e.setEntityType(type);
        e.setEntityId(id);
        e.setEntityName(name);
        e.setCreatedAt(LocalDateTime.now());
        return e;
    }

    private com.contesthelper.dto.ContestStatusUpdate statusUpdate(String status) {
        com.contesthelper.dto.ContestStatusUpdate u = new com.contesthelper.dto.ContestStatusUpdate();
        u.setStatus(status);
        return u;
    }
}
