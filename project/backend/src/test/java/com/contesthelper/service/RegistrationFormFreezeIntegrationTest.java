package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 报名表冻结的**持久化层**集成测试（真实 PostgreSQL）。
 *
 * <p>为什么必须是真 DB 而不是 mock 单测（原 T2）：
 * {@code RegistrationFormGuardTest.freeze_*} 原来断言的是
 * {@code assertTrue(f.isFrozen())} —— 那个对象就是 mock 仓库返回的那一个，
 * guard 调 setter 改的就是它自己，断言"只要 setter 被调过就必过"，与是否
 * 真落库无关。而全列 merge 撤销冻结（B4）恰恰发生在 **DB 往返层**：
 * 陈旧快照 save 回去的那一下，内存断言天然看不见。
 *
 * <p>本类全部走**真实提交**（每个 service/repository 调用自带
 * {@code @Transactional}，方法级事务独立提交）+ JDBC 回读，
 * 断的是 {@code frozen} 列的**实际值**。
 *
 * <p><b>数据隔离（重要）</b>：类**故意不标** {@code @Transactional} ——
 * 冻结语义要靠"另一个事务"的效果才能断，套一层外层事务会与
 * {@code setRollbackOnly} 那套手法打架。所以 Spring 不会替我们回滚，
 * 每个用例必须在 {@code finally} 里调 {@link #drop} 显式清理它造的
 * 报名表/比赛。<b>清理写成方法最后一行是不够的</b>：断言红的那一刻就
 * 会被跳过，fixture 会永久留在库里（历史上就这么积出几百行垃圾）。
 *
 * <p>留下的数据：无（{@code finally} 保证）。若曾出现残留，可用名字前缀
 * 定位：报名表 {@code stale-/resave-/idem-/unfreeze-/still-used-/unref-/
 * shared-/self-/uniq-/occupy-}，OJ 配置 {@code oj-}，机房
 * {@code 集成测试机房-}。
 */
@SpringBootTest
@ActiveProfiles("test")
class RegistrationFormFreezeIntegrationTest {

    @Autowired RegistrationFormRepository forms;
    @Autowired ContestRepository contests;
    @Autowired RegistrationFormGuard guard;
    @Autowired TransactionTemplate tx;
    @Autowired jakarta.persistence.EntityManager em;

    /** 在事务里执行原生 SQL（造/拆 V8 的唯一索引用）。 */
    private void sql(String statement) {
        tx.executeWithoutResult(t ->
                em.createNativeQuery(statement).executeUpdate());
    }

    private Long newForm(String name) {
        RegistrationForm f = new RegistrationForm();
        f.setName(name);
        f.setFields(new java.util.ArrayList<>());
        f.setSourceGroups(new java.util.HashMap<>());
        f.setCreatedAt(LocalDateTime.now());
        f.setUpdatedAt(LocalDateTime.now());
        return forms.save(f).getId();
    }

    private Contest newContest(String name, String prefix, Long formId, String status) {
        return tx.execute(t -> {
            Contest c = new Contest();
            c.setName(name);
            c.setPrefix(prefix);
            c.setFormId(formId);
            c.setStatus(status);
            c.setPasswordLength(10);
            c.setPenaltyTime(20);
            c.setIsPublic(true);
            c.setExportFields(new java.util.ArrayList<>());
            c.setCreatedAt(LocalDateTime.now());
            c.setUpdatedAt(LocalDateTime.now());
            return contests.save(c);
        });
    }

    /**
     * 无条件清理本用例造出来的 fixture —— 必须在 {@code finally} 里调用。
     *
     * <p>本类**不标 @Transactional**：冻结语义要靠"另一事务"的效果才能断，
     * 外层事务会与之打架（见 {@link #冻结守卫_有其他未归档占用者时409} 里
     * setRollbackOnly 的用法）。没有外层事务 = Spring 不会替我们回滚，
     * 所以清理写成方法最后一行就等于"测试红了就往库里留垃圾"。
     *
     * <p>清理失败只打印不抛：否则 cleanup 的异常会盖掉真正的断言失败，
     * 让人把红读成绿（或反之）。
     */
    private void drop(Long formId, Long... contestIds) {
        try {
            guard.unfreeze(formId);
            contests.findByFormId(formId).forEach(contests::delete);
            for (Long id : contestIds) {
                if (id != null) {
                    contests.deleteById(id);
                }
            }
            forms.deleteById(formId);
        } catch (RuntimeException e) {
            System.err.println("[cleanup-failed] formId=" + formId + " contests="
                    + java.util.Arrays.toString(contestIds) + " -> " + e);
        }
    }

    // ── B4：全列 merge 撤销冻结 ────────────────────────────

    /**
     * 核心回归：交错写入下冻结不能被陈旧快照的 save 撤销。
     *
     * <p>时序（复现 B4）：
     * <ol>
     *   <li>A 线程读表（PUT /forms/{id} 里的 requireWritable 拿到的实体）</li>
     *   <li>B 线程归档比赛 → 冻结</li>
     *   <li>A 线程把**第 1 步那个陈旧对象**原样 save 回去（模拟 updateForm）</li>
     * </ol>
     * 修复前：frozen 列被全列 UPDATE 写回 false，PUT 返回 200，冻结消失。
     * 修复后：{@code frozen} 列是 {@code updatable=false}，save 的 SQL 根本不带它。
     */
    @Test
    void 陈旧快照save不能撤销冻结() {
        Long formId = newForm("stale-" + System.nanoTime());
        try {
            // 1. A 读表
            RegistrationForm stale = forms.findById(formId).orElseThrow();
            assertThat(stale.isFrozen()).isFalse();

            // 2. B 归档冻结
            guard.freeze(formId);
            assertThat(forms.findById(formId).orElseThrow().isFrozen())
                    .as("冻结必须真的落库").isTrue();

            // 3. A 把陈旧对象 save 回去（名字也一起改，模拟真实的 updateForm）
            stale.setName("被改名-" + System.nanoTime());
            stale.setUpdatedAt(LocalDateTime.now());
            forms.save(stale);

            RegistrationForm after = forms.findById(formId).orElseThrow();
            assertThat(after.isFrozen())
                    .as("A 的全列 save 不得把 B 写入的 frozen 覆盖回 false").isTrue();
            assertThat(after.getFrozenAt())
                    .as("frozen_at 同样不可被陈旧 save 抹掉").isNotNull();
            assertThat(after.getName())
                    .as("非冻结列仍要正常更新（否则就是把功能改坏了而不是修好了）")
                    .startsWith("被改名");
        } finally {
            drop(formId);
        }
    }

    /** 同一个 frozen 实体反复 save（含改 name/fields）也不能自己把 frozen 改掉。 */
    @Test
    void 反复保存同一实体不能自行解冻() {
        Long formId = newForm("resave-" + System.nanoTime());
        try {
            guard.freeze(formId);

            RegistrationForm managed = forms.findById(formId).orElseThrow();
            managed.setName("改名1");
            forms.save(managed);
            managed.setName("改名2");
            forms.save(managed);

            assertThat(forms.findById(formId).orElseThrow().isFrozen()).isTrue();
        } finally {
            drop(formId);
        }
    }

    // ── 冻结 / 解冻真的落库 ────────────────────────────────

    @Test
    void freeze_幂等_两次调用结果相同() {
        Long formId = newForm("idem-" + System.nanoTime());
        try {
            guard.freeze(formId);
            LocalDateTime first = forms.findById(formId).orElseThrow().getFrozenAt();
            guard.freeze(formId);
            LocalDateTime second = forms.findById(formId).orElseThrow().getFrozenAt();

            assertThat(forms.findById(formId).orElseThrow().isFrozen()).isTrue();
            assertThat(second).isEqualTo(first);
        } finally {
            drop(formId);
        }
    }

    @Test
    void 强制解冻_清空frozenAt() {
        Long formId = newForm("unfreeze-" + System.nanoTime());
        try {
            guard.freeze(formId);
            assertThat(forms.findById(formId).orElseThrow().getFrozenAt()).isNotNull();

            guard.unfreeze(formId);

            RegistrationForm after = forms.findById(formId).orElseThrow();
            assertThat(after.isFrozen()).isFalse();
            assertThat(after.getFrozenAt()).as("解冻必须清掉 frozen_at，否则是半解冻状态").isNull();
        } finally {
            drop(formId);
        }
    }

    @Test
    void 仍被占用时不解冻() {
        Long formId = newForm("still-used-" + System.nanoTime());
        try {
            newContest("占用者", "P" + (System.nanoTime() % 100000), formId, "finished");
            guard.freeze(formId);

            guard.unfreezeIfUnreferenced(formId);

            assertThat(forms.findById(formId).orElseThrow().isFrozen())
                    .as("finished 比赛仍在占用这张表，不能解冻").isTrue();
        } finally {
            drop(formId);   // 按 formId 清所有引用比赛，contest id 不必传
        }
    }

    @Test
    void 归档后无占用者则解冻成功() {
        Long formId = newForm("unref-" + System.nanoTime());
        try {
            newContest("已归档", "P" + (System.nanoTime() % 100000), formId, "archived");
            guard.freeze(formId);

            guard.unfreezeIfUnreferenced(formId);

            assertThat(forms.findById(formId).orElseThrow().isFrozen())
                    .as("唯一引用者已 archived（不占用）→ 可以解冻").isFalse();
        } finally {
            drop(formId);
        }
    }

    // ── B3：冻结守卫读的是真实占用集合 ──────────────────────

    @Test
    void 冻结守卫_有其他未归档占用者时409() {
        // 构造"历史脏数据"：V8 的 uq_contests_form_id 之后两场比赛不可能共用一张表，
        // 但 V6 之前建的库可能有这类残留（唯一索引不会追溯修正已有数据），
        // 所以 B3 的守卫仍必须独立成立。
        //
        // 关键技巧：PostgreSQL 的 **DDL 是事务性的**。整个"摘索引 + 造脏数据 + 断言"
        // 放在一个事务里，最后 setRollbackOnly —— 索引和脏数据一起回滚，
        // 对其他测试零影响。
        // （先前版本在事务外摘/建全局索引，实测与并发跑的另一个测试类打架：
        //   一个报 "could not create unique index ... Key (form_id)=(26) is duplicated"，
        //   另一个因为索引没被建回去而漏判。绝不要在测试里改全局 schema 对象。）
        //
        // ⚠️ 表本身要在这个事务**外**建：newForm 走 forms.save，若放进回滚事务里，
        //   事务回滚后连表都不存在，测试残留是 0；放外面则需要在末尾显式删除。
        Long formId = newForm("shared-" + System.nanoTime());
        try {
            tx.executeWithoutResult(t -> {
                em.createNativeQuery("DROP INDEX IF EXISTS uq_contests_form_id").executeUpdate();

                String prefix = "P" + (System.nanoTime() % 100000);
                Contest a = newContest("A", prefix + "a", formId, "preparing");
                Contest b = newContest("B", prefix + "b", formId, "running");

                assertThatThrownBy(() -> guard.assertNoOtherOccupyingContestBeforeFreeze(formId, a.getId()))
                        .isInstanceOf(ApiException.class)
                        .hasMessageContaining("B")
                        .hasMessageContaining("running");
                assertThatThrownBy(() -> guard.assertNoOtherOccupyingContestBeforeFreeze(formId, b.getId()))
                        .isInstanceOf(ApiException.class)
                        .hasMessageContaining("A");

                // A 归档后（不再占用）→ 同一张表上只剩一个未归档引用者，放行
                Contest managed = contests.findById(a.getId()).orElseThrow();
                managed.setStatus("archived");
                contests.saveAndFlush(managed);
                assertThatCode(() -> guard.assertNoOtherOccupyingContestBeforeFreeze(formId, b.getId()))
                        .as("另一个引用者已 archived（不占用）→ 不该再拦").doesNotThrowAnyException();

                // 回滚：索引与脏数据一起消失
                t.setRollbackOnly();
            });
        } finally {
            // 表是在回滚事务**外**建的，必须在这里显式删除，否则测试残留污染开发库
            forms.deleteById(formId);
        }
    }

    @Test
    void 冻结守卫_排除自身后放行() {
        Long formId = newForm("self-" + System.nanoTime());
        try {
            Contest a = newContest("A", "P" + (System.nanoTime() % 100000), formId, "archiving");

            guard.assertNoOtherOccupyingContestBeforeFreeze(formId, a.getId());
        } finally {
            drop(formId);
        }
    }

    // ── B6：唯一索引真的存在且生效 ──────────────────────────

    @Test
    void uq_contests_form_id_唯一索引存在() {
        // 绕过应用层直接插第二场同 form_id 的比赛：必须被 DB 拒绝
        Long formId = newForm("uniq-" + System.nanoTime());
        try {
            String prefix = "P" + (System.nanoTime() % 100000);
            newContest("A", prefix, formId, "preparing");

            assertThatThrownBy(() -> newContest("B", prefix + "b", formId, "preparing"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .as("V8 的 uq_contests_form_id 必须拦住同 form_id 的第二场比赛");
        } finally {
            drop(formId);
        }
    }

    // ── 占用集合在真实 SQL 上生效 ──────────────────────────

    @Test
    void 占用集合_四种状态都算占用() {
        Long formId = newForm("occupy-" + System.nanoTime());
        try {
            String prefix = "P" + (System.nanoTime() % 100000);
            for (String status : List.of("preparing", "running", "finished", "archiving")) {
                newContest("C-" + status, prefix + status.charAt(0), formId, status);
                List<Contest> occupying = contests.findByFormIdAndStatusIn(
                        formId, RegistrationFormGuard.OCCUPYING_STATUSES);
                assertThat(occupying).extracting(Contest::getStatus).contains(status);
                contests.findByFormId(formId).forEach(contests::delete);
            }
            // archived 不占用
            newContest("C-arch", prefix + "x", formId, "archived");
            assertThat(contests.findByFormIdAndStatusIn(formId, RegistrationFormGuard.OCCUPYING_STATUSES))
                    .isEmpty();
        } finally {
            drop(formId);
        }
    }
}
