package com.contesthelper.controller;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.service.RegistrationFormGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;

/**
 * 删比赛时的解冻语义（P0-2 复审结论）。
 *
 * <p><b>本类曾以「顺序锁」自居，实测抓不到任何 bug</b>：审查把
 * {@code unfreezeIfUnreferenced} 挪到 {@code contests.delete()} 之前（历史 bug 的形态），
 * 264 条测试 0 失败 —— 变异存活。原因很直接：当前占用集合
 * {@link RegistrationFormGuard#OCCUPYING_STATUSES} = {preparing, running, finished, archiving}
 * **不含 archived**，所以删除一场 archived 比赛时，守卫查「还有没有占用者」
 * 本来就查不到它自己 —— 无论先解冻还是先删，结果都是解冻成功。
 * 即「自己占用自己」这个前提在本语义下不成立，顺序自然无所谓。
 *
 * <p>既然如此，保留一个抓不住任何 bug 的测试冒充回归网是负资产：
 * 它让人以为顺序被锁住了。所以本类**只保留真正有判别力的用例**，
 * 即便把两行调换也依然会红的那几条。
 *
 * <p>真正被锁住的是三条语义（与顺序无关）：
 * <ol>
 *   <li>归档比赛被删后表必须解冻（否则表被永久锁死）——B1；</li>
 *   <li>删到一半抛异常必须整体回滚，解冻是失败方不该单独生效；</li>
 *   <li>仍被**别的**比赛占用的表，删掉本场不解冻 ——unfreezeIfUnreferenced
 *       存在的理由。</li>
 * </ol>
 * ①和③合起来才覆盖了「引用检查的口径」：①证明 archived 不算占用（所以
 * 删掉它就能解冻），③证明非归档态确实算占用（所以删掉它不能解冻）。
 * 这两条对把两行调换是**不敏感**的，对把 {@code OCCUPYING_STATUSES}
 * 改成含 archived / 改成空集是**敏感**的 —— 那才是真正会漏的变异。
 */
@SpringBootTest
@ActiveProfiles("test")
class DeleteContestUnfreezeOrderTest {

    @Autowired ContestsController controller;
    @Autowired ContestRepository contests;
    @Autowired RegistrationFormRepository forms;
    @Autowired TransactionTemplate tx;
    @Autowired jakarta.persistence.EntityManager em;

    @MockitoSpyBean RegistrationFormGuard guard;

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

    private String pfx(String s) {
        return s + (System.nanoTime() % 100000);
    }

    /**
     * 无条件清理本用例造出来的 fixture —— 必须在 {@code finally} 里调用。
     *
     * <p>本类**不标 @Transactional**（守卫要用原生 SQL 造"另一事务"的效果，
     * 外层事务会与之打架），所以 Spring 不会替我们回滚。清理一旦写成方法最后一行，
     * 断言红的那一刻就跳过它 —— fixture 永久留在库里。所以固定走 try/finally。
     */
    private void drop(Long formId, Long... contestIds) {
        try {
            tx.executeWithoutResult(t -> {
                contests.findByFormId(formId).forEach(contests::delete);
                for (Long id : contestIds) {
                    if (id != null) {
                        contests.deleteById(id);
                    }
                }
                guard.unfreeze(formId);
                forms.deleteById(formId);
            });
        } catch (RuntimeException e) {
            // 清理失败不能盖掉真正的断言失败（否则红/绿都读不出来）
            System.err.println("[cleanup-failed] formId=" + formId + " contests="
                    + java.util.Arrays.toString(contestIds) + " -> " + e);
        }
    }

    /**
     * ① 归档后删除比赛 → 表必须解冻（B1 的终态）。
     *
     * <p>这条同时锁住「archived **不**算占用」这个语义：若把 archived 塞进
     * {@code OCCUPYING_STATUSES}，守卫就会认为这张表仍被（已删的）那场占用
     * 而拒绝解冻 → 断言红。所以它对「占用集合退化成含 archived」敏感，
     * 只是对「两行调换」不敏感。
     */
    @Test
    void 删除已归档比赛_报名表被解冻() {
        Long formId = newForm("del-" + System.nanoTime());
        Contest c = newContest("待删", pfx("D"), formId, "archived");
        try {
            guard.freeze(formId);
            assertThat(forms.findFrozenFlag(formId))
                    .as("前置：表确实冻上了（用标量投影读，见下一条说明）").isEqualTo(Boolean.TRUE);

            controller.deleteContest(c.getId());

            assertThat(contests.findById(c.getId()))
                    .as("比赛必须真被删了").isEmpty();
            assertThat(forms.findFrozenFlag(formId))
                    .as("删掉归档比赛后表必须解冻，否则这张表被永久锁死（archived 不算占用）")
                    .isEqualTo(Boolean.FALSE);
            assertThat(findFrozenAt(formId))
                    .as("解冻必须同时清 frozen_at，否则是半解冻状态").isNull();
        } finally {
            drop(formId, c.getId());
        }
    }

    /**
     * ② 删除过程中抛异常回滚 → 比赛仍在、表保持冻结。
     *
     * <p>注入点：{@code unfreezeIfUnreferenced} 抛异常。若实现改成"解冻走独立
     * 事务先提交"，解冻已落库且不受回滚影响 → 表停在 frozen=false 而比赛还在
     * → 断言立刻红。这条与两行顺序无关，锁的是"解冻不许脱离删除单独生效"。
     */
    @Test
    void 删除中途异常_比赛回滚且表保持冻结() {
        Long formId = newForm("rollback-" + System.nanoTime());
        Contest c = newContest("回滚", pfx("R"), formId, "archived");
        try {
            guard.freeze(formId);
            assertThat(forms.findFrozenFlag(formId)).isEqualTo(Boolean.TRUE);

            doThrow(new IllegalStateException("模拟 delete+flush 之后、解冻过程中炸掉"))
                    .when(guard).unfreezeIfUnreferenced(formId);

            assertThatThrownBy(() -> controller.deleteContest(c.getId()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("模拟");

            assertThat(contests.findById(c.getId()))
                    .as("删除已落库但事务回滚 → 比赛必须还在，不能出现'比赛没了表却解冻了'的半吊子状态")
                    .isPresent();
            assertThat(forms.findFrozenFlag(formId))
                    .as("回滚后表必须仍是冻结的（解冻是失败方，不该单独生效）").isEqualTo(Boolean.TRUE);
            assertThat(findFrozenAt(formId)).isNotNull();
        } finally {
            // 恢复 spy，否则 doThrow 会漏给后续用例
            org.mockito.Mockito.reset(guard);
            drop(formId, c.getId());
        }
    }

    /**
     * ③ archiving 中的比赛不能删。
     *
     * <p>它是 unfreezeIfUnreferenced 的拒绝分支能存在的前提：archiving 属占用
     * 集合，说明守卫口径里确实含 archiving（与 ① 的 archived 不占用互为对照）。
     */
    @Test
    void archiving中的比赛不能删_防半吊子() {
        Long formId = newForm("archiving-" + System.nanoTime());
        Contest c = newContest("清理中", pfx("A"), formId, "archiving");
        try {
            assertThatThrownBy(() -> controller.deleteContest(c.getId()))
                    .isInstanceOf(ApiException.class)
                    .hasMessageContaining("归档");

            assertThat(contests.findById(c.getId()))
                    .as("拒删后比赛必须还在").isPresent();
        } finally {
            drop(formId, c.getId());
        }
    }

    /**
     * ④ 仍被**别的**比赛占用的表，删掉本场不解冻。
     *
     * <p>这正是 unfreezeIfUnreferenced 存在的理由，也是历史上那个 bug 的
     * 镜像面：如果解冻无条件执行，删掉 A 会让共用的 B 的历史立刻可编辑。
     * 与 ① 配对看：①archived 不占用所以能解冻，④preparing 占用所以不解冻 ——
     * 两条合起来把「引用检查的口径」钉死。
     *
     * <p>技巧：PostgreSQL 的 **DDL 是事务性的**。"摘索引 + 造脏数据 + 断言"
     * 放一个事务里、最后 setRollbackOnly —— 索引和脏数据一起回滚。
     * 在事务外摘/建全局索引会与并发跑的测试类打架（实测报
     * "could not create unique index ... duplicated"）。绝不要这么做。
     */
    @Test
    void 表仍被其他比赛占用_删除本场不解冻() {
        // 需要历史脏数据（两场共用一张表）：V9 的唯一索引谓词是
        // status <> 'archived'，所以只有"多场**未归档**共用"才建得起索引 ——
        // 下面造的就是这种，索引必须摘掉才能插进去。
        Long formId = newForm("shared-" + System.nanoTime());
        try {
            tx.executeWithoutResult(t -> {
                em.createNativeQuery("DROP INDEX IF EXISTS uq_contests_form_id").executeUpdate();

                Contest a = newContest("A", pfx("SA"), formId, "archived");
                Contest b = newContest("B", pfx("SB"), formId, "preparing");
                guard.freeze(formId);

                controller.deleteContest(a.getId());

                assertThat(contests.findById(a.getId())).isEmpty();
                // 必须用 findFrozenFlag（标量投影，每次真查 DB）而不是
                // findById().isFrozen()：定向 UPDATE 不刷新一级缓存，
                // 同事务内读实体拿到的是冻结前的旧值 false —— 用它断言会假红。
                assertThat(forms.findFrozenFlag(formId))
                        .as("B 还在 preparing，仍在占用这张表 → 不能解冻")
                        .isEqualTo(Boolean.TRUE);

                t.setRollbackOnly();
            });
        } finally {
            // 表在回滚事务外建的，必须在这里显式删除，否则测试残留污染开发库。
            // 整段是 try/finally：断言红时也必须删（守卫已 throw 时 formId 仍有效）。
            try {
                guard.unfreeze(formId);
                contests.findByFormId(formId).forEach(contests::delete);
                forms.deleteById(formId);
            } catch (RuntimeException e) {
                System.err.println("[cleanup-failed] formId=" + formId + " -> " + e);
            }
        }
    }

    /**
     * frozen_at 走 JDBC 真值：同事务内实体持有的是冻结前的旧副本。
     *
     * <p>原生查询返回 {@code java.sql.Timestamp}，不能直接强转 LocalDateTime ——
     * 那个类在 java.sql 模块（platform loader），LocalDateTime 在 java.base
     * （bootstrap loader），跨 loader 强转直接 ClassCastException。
     */
    private LocalDateTime findFrozenAt(Long formId) {
        return tx.execute(t -> {
            Object raw = em.createNativeQuery(
                    "select frozen_at from registration_forms where id = ?1")
                    .setParameter(1, formId).getSingleResult();
            if (raw == null) {
                return null;
            }
            return ((java.sql.Timestamp) raw).toLocalDateTime();
        });
    }
}
