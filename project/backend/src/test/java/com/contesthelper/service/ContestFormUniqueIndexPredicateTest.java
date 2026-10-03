package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * P0-1：DB 唯一索引的谓词必须与 {@link RegistrationFormGuard#OCCUPYING_STATUSES} 一致。
 *
 * <p><b>这个 bug 的形态是"文档和测试全绿、语义却相反"</b>：
 * V8 建的是无状态条件的唯一索引（archived 也占用 form_id），而代码侧
 * OCCUPYING_STATUSES 明确不含 archived。审查在真实库里实测坐实：
 * archived 比赛用 form 901 + 新建 preparing 比赛用同一张表 → duplicate key。
 *
 * <p>为什么普通测试抓不住：任何"建第二场比赛"的成功/失败断言，都只在
 * **单一状态**下有意义。真正要锁的是**谓词本身**与两种状态下的行为：
 * <ol>
 *   <li>未归档 + 未归档 → 必须被 DB 拒（并发建赛的硬保证）；</li>
 *   <li>archived + 未归档 → **必须放行**（archived 释放表，
 *       这正是 V9 改的东西；V8 的索引在这里会拒）。</li>
 * </ol>
 * 只测①的话，索引谓词写成任何形式都绿 —— 这就是上一轮漏掉的原因。
 */
@SpringBootTest
@ActiveProfiles("test")
class ContestFormUniqueIndexPredicateTest {

    @Autowired ContestRepository contests;
    @Autowired RegistrationFormRepository forms;
    @Autowired TransactionTemplate tx;
    @Autowired jakarta.persistence.EntityManager em;

    private Long newForm(String name) {
        RegistrationForm f = new RegistrationForm();
        f.setName(name);
        f.setFields(new java.util.ArrayList<>());
        f.setSourceGroups(new java.util.HashMap<>());
        f.setCreatedAt(LocalDateTime.now());
        f.setUpdatedAt(LocalDateTime.now());
        return forms.save(f).getId();
    }

    private Contest newContest(Long formId, String status) {
        return tx.execute(t -> {
            Contest c = new Contest();
            c.setName("C-" + status + "-" + System.nanoTime());
            c.setPrefix("P" + (System.nanoTime() % 100000));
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

    private void setStatus(Long contestId, String status) {
        tx.executeWithoutResult(t -> {
            Contest c = contests.findById(contestId).orElseThrow();
            c.setStatus(status);
            c.setUpdatedAt(LocalDateTime.now());
            contests.saveAndFlush(c);
        });
    }

    /** 索引的实际谓词（pg_get_expr 能拿到人可读形式，不是内部节点树）。 */
    private String indexPredicate() {
        return tx.execute(t -> (String) em.createNativeQuery("""
                select pg_get_expr(i.indpred, i.indrelid)
                from pg_index i join pg_class c on c.oid = i.indexrelid
                where c.relname = 'uq_contests_form_id'""").getSingleResult());
    }

    private void cleanup(Long formId, Long... contestIds) {
        for (Long id : contestIds) {
            contests.deleteById(id);
        }
        forms.deleteById(formId);
    }

    /**
     * 谓词本身：必须同时含 status 与 archived。
     *
     * <p>只断言"索引存在"没用 —— V8 的索引也"存在"，只是谓词错了。
     * 断言谓词内容才真正把语义钉住。
     */
    @Test
    void 唯一索引谓词必须排除archived() {
        String pred = indexPredicate();
        assertThat(pred)
                .as("uq_contests_form_id 必须存在且带 WHERE 谓词").isNotNull();
        assertThat(pred)
                .as("谓词必须含 status 条件，否则 archived 比赛也永久占用 form_id，"
                        + "与 OCCUPYING_STATUSES（不含 archived）矛盾。实际谓词=%s", pred)
                .contains("status");
        assertThat(pred)
                .as("谓词必须排除 archived。实际谓词=%s", pred)
                .contains("archived");
    }

    /**
     * archived 释放表：一场 archived 比赛用过之后，同表可以建新比赛。
     *
     * <p>这是 P0-1 的核心行为。修复前 V8 的无状态索引在这里报 duplicate key。
     */
    @Test
    void 归档比赛用过之后_同表可建新比赛() {
        Long formId = newForm("release-" + System.nanoTime());
        try {
            Contest archived = newContest(formId, "preparing");
            setStatus(archived.getId(), "archived");

            // 这一行在 V8 的无状态索引下会抛 DataIntegrityViolationException
            assertThatCode(() -> newContest(formId, "preparing"))
                    .as("archived 释放表：归档比赛用过之后同表可建新比赛"
                            + "（V8 的无状态索引会在这里 duplicate key）")
                    .doesNotThrowAnyException();

            List<Contest> occupants = contests.findByFormIdAndStatusIn(
                    formId, RegistrationFormGuard.OCCUPYING_STATUSES);
            assertThat(occupants)
                    .as("且代码侧口径一致：新比赛确实算占用，归档那场不算")
                    .hasSize(1);
            cleanup(formId, archived.getId(), occupants.get(0).getId());
        } finally {
            tx.executeWithoutResult(t -> {
                contests.findByFormId(formId).forEach(contests::delete);
                forms.deleteById(formId);
            });
        }
    }

    /**
     * 反向：两场**未归档**比赛仍共用一张表必须被 DB 拒。
     *
     * <p>与上一条配对：谓词不能只写 {@code form_id IS NOT NULL}（那是 V8），
     * 也不能写成永远成立（那样并发建赛就失去硬保证了）。
     */
    @Test
    void 两场未归档比赛共用一张表_被DB拒绝() {
        Long formId = newForm("uniq-" + System.nanoTime());
        try {
            Contest a = newContest(formId, "preparing");

            assertThatThrownBy(() -> newContest(formId, "running"))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .as("唯一索引必须拦住同 form_id 的第二场未归档比赛（并发建赛的硬保证）");
            cleanup(formId, a.getId());
        } finally {
            tx.executeWithoutResult(t -> {
                contests.findByFormId(formId).forEach(contests::delete);
                forms.deleteById(formId);
            });
        }
    }

    /**
     * 索引会随删除自动移除条目，不是孤儿 —— 删掉未归档那场后，
     * 同一张表可以给下一场未归档比赛用。
     */
    @Test
    void 删掉未归档比赛后_同表可再建() {
        Long formId = newForm("afterdelete-" + System.nanoTime());
        try {
            Contest a = newContest(formId, "preparing");
            contests.deleteById(a.getId());
            // 若索引项成了孤儿，这次插入会 unexpectedly 失败
            assertThatCode(() -> newContest(formId, "preparing"))
                    .as("删除比赛后索引项必须一并消失，同表可给下一场用")
                    .doesNotThrowAnyException();
        } finally {
            tx.executeWithoutResult(t -> {
                contests.findByFormId(formId).forEach(contests::delete);
                forms.deleteById(formId);
            });
        }
    }
}
