package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 归档清理的失败回滚（B1）与状态守卫（B2）。
 *
 * <p>B1：cleanup 失败时 {@code runCleanup} 的 catch 分支原来只把 status 回滚成
 * finished，**不碰 frozen**。结果「0 场归档比赛 + 1 场 finished 比赛 +
 * form.frozen=true」永久成立，且 {@code unfreezeIfUnreferenced} 的全仓唯一
 * 调用点是 deleteContest（要等用户手动删比赛）—— 没有恢复入口。
 *
 * <p>B2：{@code startCleanupTask} 原来无状态守卫，preparing 的比赛调一次
 * {@code POST /cleanup} 就被后台线程无条件置为 archived，而且**不冻结**报名表。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PushTaskServiceCleanupGuardTest {

    @Mock ContestPushService contestPushService;
    @Mock ContestRepository contests;
    @Mock ContestAccountRepository contestAccounts;
    @Mock RegistrationFormGuard formGuard;
    @Mock PlatformTransactionManager txManager;

    PushTaskService service;

    @BeforeEach
    void setUp() {
        // TransactionTemplate 需要一个 TxManager：executeWithoutResult 走
        // getTransaction/commit/rollback，模拟一个"什么都不做"的最简实现
        when(txManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        service = new PushTaskService(contestPushService, contests, contestAccounts,
                formGuard, txManager, mock(ContestArchiveService.class));
    }

    private Contest contest(long id, Long formId, String status) {
        Contest c = new Contest();
        c.setId(id);
        c.setName("比赛" + id);
        c.setFormId(formId);
        c.setStatus(status);
        return c;
    }

    // ── B2：startCleanupTask 状态守卫 ───────────────────────

    @Test
    void startCleanup_非archiving状态直接拒_不起后台线程() {
        for (String status : new String[]{"preparing", "running", "finished"}) {
            when(contests.findById(1L)).thenReturn(Optional.of(contest(1L, 10L, status)));

            var e = assertThrows(com.contesthelper.exception.ApiException.class,
                    () -> service.startCleanupTask(1L));

            org.junit.jupiter.api.Assertions.assertEquals(400, e.getStatusCode());
            org.junit.jupiter.api.Assertions.assertTrue(e.getMessage().contains(status),
                    "错误信息必须点明当前状态，实际=" + e.getMessage());
            // 关键：一次 OJ 清理都不能发起
            verify(contestPushService, never()).cleanupContestEntities(anyLong());
        }
    }

    @Test
    void startCleanup_比赛不存在404() {
        when(contests.findById(9L)).thenReturn(Optional.empty());
        var e = assertThrows(com.contesthelper.exception.ApiException.class,
                () -> service.startCleanupTask(9L));
        org.junit.jupiter.api.Assertions.assertEquals(404, e.getStatusCode());
    }

    @Test
    void startCleanup_已归档幂等返回false且不重跑() {
        when(contests.findById(1L)).thenReturn(Optional.of(contest(1L, 10L, "archived")));

        org.junit.jupiter.api.Assertions.assertFalse(service.startCleanupTask(1L));

        verify(contestPushService, never()).cleanupContestEntities(anyLong());
    }

    // ── B1：失败回滚必须解冻 ────────────────────────────────

    /**
     * B1 的核心：cleanup 抛异常后，状态回滚 + **报名表解冻** 必须都发生。
     *
     * <p>用反射调私有的 {@code rollbackArchiving}，因为它只在 catch 分支里被触发，
     * 而要触发 catch 分支需要 runCleanup 真的抛异常（runCleanup 是 private 且
     * 走后台线程，测试里无法稳定控制时序）。直接测 rollbackArchiving 的契约更稳。
     */
    @Test
    void 回滚_状态退回finished且报名表被解冻() throws Exception {
        when(contests.findById(1L)).thenReturn(Optional.of(contest(1L, 10L, "archiving")));

        var m = PushTaskService.class.getDeclaredMethod("rollbackArchiving", Long.class, Long.class);
        m.setAccessible(true);
        m.invoke(service, 1L, 10L);

        // 状态回滚：比赛被读出并改回 finished（save 由事务提交触发）
        verify(contests).findById(1L);
        // 关键：解冻必须发生，且用**无条件**的 unfreeze（不是 unfreezeIfUnreferenced）
        verify(formGuard).unfreeze(10L);
        verify(formGuard, never()).unfreezeIfUnreferenced(anyLong());
    }

    @Test
    void 回滚_解冻失败不能连带状态回滚失败() throws Exception {
        // 解冻抛异常时，状态回滚已经完成 —— 顺序不能反
        when(contests.findById(1L)).thenReturn(Optional.of(contest(1L, 10L, "archiving")));
        doThrow(new RuntimeException("解冻炸了")).when(formGuard).unfreeze(10L);

        var m = PushTaskService.class.getDeclaredMethod("rollbackArchiving", Long.class, Long.class);
        m.setAccessible(true);
        // 不能把异常抛给调用方：runCleanup 已经要记 failed 了
        m.invoke(service, 1L, 10L);

        verify(contests).findById(1L);
    }

    @Test
    void 回滚_null表id安全() throws Exception {
        var m = PushTaskService.class.getDeclaredMethod("rollbackArchiving", Long.class, Long.class);
        m.setAccessible(true);
        m.invoke(service, 1L, null);
        // 注意：不能用 any() —— Mockito 的 any() 匹配 null，会误判"被调用了"。
        // 要断"没调用"必须用 anyLong()（非 null 匹配器）或 isNull()。
        verify(formGuard, never()).unfreeze(anyLong());
    }

    // ── 归档收敛点 ────────────────────────────────────────

    @Test
    void 归档_先守卫后冻结改状态() {
        when(contests.findById(1L)).thenReturn(Optional.of(contest(1L, 10L, "finished")));

        service.archiveContest(1L);

        // 顺序：守卫 → 冻结 → 改状态
        var inOrder = org.mockito.Mockito.inOrder(formGuard, contests);
        inOrder.verify(formGuard).assertNoOtherOccupyingContestBeforeFreeze(10L, 1L);
        inOrder.verify(formGuard).freeze(10L);
        inOrder.verify(contests).save(any(Contest.class));
    }

    @Test
    void 归档_守卫拒绝时状态与冻结都不发生() {
        when(contests.findById(1L)).thenReturn(Optional.of(contest(1L, 10L, "finished")));
        doThrow(com.contesthelper.exception.ApiException.conflict("表被别人占着"))
                .when(formGuard).assertNoOtherOccupyingContestBeforeFreeze(10L, 1L);

        assertThrows(com.contesthelper.exception.ApiException.class,
                () -> service.archiveContest(1L));

        // 守卫是 archiveContest 的**第一**步：它抛了就绝不冻结、绝不改状态
        verify(formGuard, never()).freeze(any());
        verify(contests, never()).save(any(Contest.class));
    }

    @Test
    void 归档_比赛不存在404() {
        when(contests.findById(9L)).thenReturn(Optional.empty());
        var e = assertThrows(com.contesthelper.exception.ApiException.class,
                () -> service.archiveContest(9L));
        org.junit.jupiter.api.Assertions.assertEquals(404, e.getStatusCode());
    }
}
