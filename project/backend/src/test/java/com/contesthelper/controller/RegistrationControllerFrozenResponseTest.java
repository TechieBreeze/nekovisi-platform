package com.contesthelper.controller;

import com.contesthelper.dto.FormResponse;
import com.contesthelper.dto.FormUpdate;
import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.service.RegistrationFormGuard;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * P0-3：{@code formToResponse} 曾读托管实体的 {@code isFrozen()}，拿到的是陈旧值。
 *
 * <p><b>关键：复现陈旧缓存不能用"同事务内 freeze 再读"</b>。实测（变异测试）：
 * 那样写测试是<b>恒绿</b>的 —— 因为 freezeIfNotFrozen 上的
 * {@code clearAutomatically = true}（P0-5）会在定向 UPDATE 之后清掉持久化
 * 上下文，紧接着的 {@code findById} 重新从 DB 加载，实体上的 frozen 已经是
 * true 了。把 formToResponse 改回 {@code form.isFrozen()} 测试照样全绿。
 * 换句话说 clearAutomatically 顺手把这条同事务路径盖住了，**掩盖**了本 bug。
 *
 * <p>真正盖不住的是"实体在冻结**之前**就已经进了本事务的缓存"这一种：
 * <pre>
 * 事务 A: 读表（PC 缓存 frozen=false）
 * 事务 B: 归档 → 冻结（frozen=true 落库）
 * 事务 A: 映射响应 → 读到 PC 里的旧副本 → 报"未冻结"
 * </pre>
 * 这是标准的 read skew，不需要任何单线程可复现的时序；clearAutomatically
 * 也管不着（清的是 A 自己发起的 bulk update，B 的写入它一无所知）。
 * 前端据此不禁用编辑入口，用户点进去才吃 400。
 *
 * <p>测试里用原生 {@code UPDATE registration_forms SET frozen = true} 模拟
 * 事务 B：它绕过一级缓存，正好制造出"PC 陈旧 + DB 真实"的交错。
 * 用真实的第二线程/连接反而更难说清（要控制提交时机、要处理测试间竞态），
 * 而这里要证明的只是"映射层不再信任实体"。
 *
 * <p>断言一律用 {@code findFrozenFlag}（标量投影）核对 DB 真值 ——
 * 否则"冻结没生效"和"映射读陈旧"两种失败长得一模一样。
 */
@SpringBootTest
@ActiveProfiles("test")
class RegistrationControllerFrozenResponseTest {

    @Autowired RegistrationController controller;
    @Autowired RegistrationFormRepository forms;
    @Autowired ContestRepository contests;
    @Autowired RegistrationFormGuard guard;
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

    private void newContest(Long formId, String status) {
        tx.executeWithoutResult(t -> {
            Contest c = new Contest();
            c.setName("占用者-" + System.nanoTime());
            c.setPrefix("F" + (System.nanoTime() % 100000));
            c.setFormId(formId);
            c.setStatus(status);
            c.setPasswordLength(10);
            c.setPenaltyTime(20);
            c.setIsPublic(true);
            c.setExportFields(new java.util.ArrayList<>());
            c.setCreatedAt(LocalDateTime.now());
            c.setUpdatedAt(LocalDateTime.now());
            contests.save(c);
        });
    }

    /**
     * 模拟"另一个事务把表冻结了"：直接改 DB，**不碰**当前持久化上下文。
     *
     * <p>与 {@code guard.freeze} 的区别是刻意的 —— freeze 走 bulk update 且带
     * clearAutomatically，会顺手清空 PC、制造不出陈旧副本。
     */
    private void freezeBehindOurBack(Long formId) {
        tx.executeWithoutResult(t -> em.createNativeQuery(
                "update registration_forms set frozen = true, frozen_at = now() where id = ?1")
                .setParameter(1, formId).executeUpdate());
    }

    private void dropForm(Long formId) {
        tx.executeWithoutResult(t -> {
            contests.findAll().stream()
                    .filter(c -> formId.equals(c.getFormId()))
                    .forEach(contests::delete);
            guard.unfreeze(formId);
            forms.deleteById(formId);
        });
    }

    /**
     * 核心回归：实体在冻结前已进缓存时，GET 必须报 frozen=true。
     *
     * <p>变异验证：把 formToResponse 里的 findFrozenFlag 改回 form.isFrozen()，
     * 本条红（拿到冻结前的 false）。
     */
    @Test
    void 实体缓存陈旧时_getForm必须报已冻结() {
        Long formId = newForm("stale-get-" + System.nanoTime());
        try {
            FormResponse resp = tx.execute(t -> {
                // 1) 先把表读进一级缓存（此时 DB 里还没冻）
                RegistrationForm cached = forms.findById(formId).orElseThrow();
                assertThat(cached.isFrozen()).as("前置：此刻确实未冻结").isFalse();

                // 2) 另一个事务冻结（绕过 PC）
                freezeBehindOurBack(formId);
                assertThat(forms.findFrozenFlag(formId))
                        .as("前置：DB 里确实已经冻上了").isEqualTo(Boolean.TRUE);
                assertThat(forms.findById(formId).orElseThrow().isFrozen())
                        .as("前置佐证：一级缓存里的实体仍是陈旧的 false —— 这正是 bug 的土壤")
                        .isFalse();

                // 3) GET 走 formToResponse
                return controller.getForm(formId);
            });

            assertThat(resp.isFrozen())
                    .as("缓存里是冻结前的实体，响应仍必须报 frozen=true，否则前端不禁用编辑入口")
                    .isTrue();
        } finally {
            dropForm(formId);
        }
    }

    /**
     * listForms 同样走 formToResponse。前端列表页靠它决定每行的禁用态，
     * 漏了就等于"归档比赛的表在列表里看着还可编辑"。
     */
    @Test
    void 实体缓存陈旧时_列表必须报已冻结() {
        Long formId = newForm("stale-list-" + System.nanoTime());
        try {
            List<FormResponse> resp = tx.execute(t -> {
                forms.findById(formId).orElseThrow();   // 预热一级缓存
                freezeBehindOurBack(formId);
                return controller.listForms();
            });
            FormResponse mine = resp.stream()
                    .filter(f -> formId.equals(f.getId()))
                    .findFirst().orElseThrow();
            assertThat(mine.isFrozen())
                    .as("列表接口也必须反映 DB 真值（前端据此禁用行内编辑入口）").isTrue();
        } finally {
            dropForm(formId);
        }
    }

    /**
     * 反向：缓存说"已冻结"而 DB 已解冻时必须报 false。
     * 防止"永远返回 true"这种同样恶劣的退化。
     */
    @Test
    void 实体缓存陈旧时_解冻后必须报未冻结() {
        Long formId = newForm("stale-unfreeze-" + System.nanoTime());
        try {
            FormResponse resp = tx.execute(t -> {
                guard.freeze(formId);
                RegistrationForm cached = forms.findById(formId).orElseThrow();
                assertThat(cached.isFrozen()).as("前置：缓存里是冻结态").isTrue();

                // 另一个事务解冻（绕过 PC）
                em.createNativeQuery("update registration_forms set frozen = false, frozen_at = null where id = ?1")
                        .setParameter(1, formId).executeUpdate();
                assertThat(forms.findFrozenFlag(formId)).isEqualTo(Boolean.FALSE);
                assertThat(forms.findById(formId).orElseThrow().isFrozen())
                        .as("前置佐证：缓存里仍是陈旧的 true").isTrue();

                return controller.getForm(formId);
            });
            assertThat(resp.isFrozen())
                    .as("DB 已解冻，必须报 false；恒返回 true 同样是错的").isFalse();
        } finally {
            dropForm(formId);
        }
    }

    /**
     * 顺带钉住一个事实：写端点<b>走不到</b> formToResponse —— 冻结表先被守卫 400 拒。
     *
     * <p>这解释了 P0-3 为什么只在读端点显形：updateForm / deleteBySource /
     * setSourceGroup / importRecords 都先调 requireWritable，冻结表在那里就 400。
     * 所以陈旧 frozen 只可能从 GET / listForms 漏出去。
     */
    @Test
    void 冻结表的写端点被守卫拒绝() {
        Long formId = newForm("stale-write-" + System.nanoTime());
        newContest(formId, "archived");
        try {
            // 冻结与写端点调用**分处两个事务**：updateForm 自带 @Transactional，
            // 在外层事务里捕获它抛的 ApiException 会把外层标成 rollback-only，
            // 提交时抛 UnexpectedRollbackException 盖掉真正的断言。
            tx.executeWithoutResult(t -> guard.freeze(formId));

            FormUpdate payload = new FormUpdate();
            payload.setName("改名-" + System.nanoTime());
            assertThatThrownBy(() -> controller.updateForm(formId, payload))
                    .isInstanceOf(com.contesthelper.exception.ApiException.class)
                    .hasMessageContaining("冻结");
        } finally {
            dropForm(formId);
        }
    }
}
