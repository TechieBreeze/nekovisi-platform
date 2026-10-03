package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * 报名表冻结守卫（V6 + V7/V8 收口）。
 *
 * 覆盖三条规则：冻结后拒写、解冻条件、一表一比赛。
 *
 * <p><b>为什么每处 stub 都用 {@code eq(OCCUPYING)} 而不是 any()</b>：
 * {@code OCCUPYING} 是「算占用的状态集合」= {preparing, running, finished, archiving}。
 * 用 any() 匹配这个参数时，"生产代码把排除列表改成包含全部状态"（= 一表一比赛规则
 * 完全失效）这类 bug 在测试里 100% 照绿 —— 历史上就是这么漏的。精确断言让
 * 语义变更必须同时改测试，改不动就是红的。
 *
 * <p>自检法：把 {@link RegistrationFormGuard#OCCUPYING_STATUSES} 临时改成
 * {@code List.of("preparing","running","finished","archiving","archived")}
 * 或 {@code List.of()}，本类所有 stub 不再匹配 → Mockito 返回空 List →
 * ① ② ⑤ 这些"应被拒"的测试会红。改回来即绿。
 */
@ExtendWith(MockitoExtension.class)
class RegistrationFormGuardTest {

    @Mock RegistrationFormRepository forms;
    @Mock ContestRepository contests;
    RegistrationFormGuard guard;

    /**
     * 占用的比赛状态集合。本意就是用它做 eq() 精确断言。
     * （历史 bug：这个常量曾声明为 {@code List.of("finished","archived")} 且
     * 从未被引用 —— 六处 stub 全写 any()，等于零断言保护。）
     */
    private static final List<String> OCCUPYING =
            List.of("preparing", "running", "finished", "archiving");

    @BeforeEach
    void setUp() {
        guard = new RegistrationFormGuard(forms, contests);
    }

    /**
     * 占用集合本身的一条独立测试。
     *
     * <p>刻意**不放**在 {@code @BeforeEach} 里：放 setUp 的话，任何生产代码的
     * 集合变更会让 27 条测试全部以同一句 "常量不一致" 报错，把真正靠
     * {@code eq(OCCUPYING)} stub 抓到问题的那些用例淹没掉 —— 那样就看不出
     * "零断言保护"到底被哪几条测试挡住了。单独一条才看得清。
     */
    @Test
    void 占用集合_就是preparing_running_finished_archiving() {
        assertEquals(List.of("preparing", "running", "finished", "archiving"),
                RegistrationFormGuard.OCCUPYING_STATUSES,
                "占用状态集合被改动：归档比赛的历史数据保护范围随之改变，必须同步改测试并说明理由");
        // archived 必须**不**占用，否则归档比赛解冻后别人能立刻抢走它的表
        assertFalse(RegistrationFormGuard.OCCUPYING_STATUSES.contains("archived"),
                "archived 不算占用");
    }

    private RegistrationForm form(long id, boolean frozen) {
        RegistrationForm f = new RegistrationForm();
        f.setId(id);
        f.setName("表" + id);
        f.setFrozen(frozen);
        return f;
    }

    private Contest contest(long id, String name) {
        return contest(id, name, "preparing");
    }

    private Contest contest(long id, String name, String status) {
        Contest c = new Contest();
        c.setId(id);
        c.setName(name);
        c.setStatus(status);
        return c;
    }

    // ── 冻结后拒写 ──

    @Test
    void 冻结表_写操作被拒() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, true)));
        // 守卫读的是 DB 真值（findFrozenFlag），不是实体上的 isFrozen()
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.TRUE);

        ApiException e = assertThrows(ApiException.class, () -> guard.requireWritable(1L));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("冻结"), "错误信息应说明是冻结导致：" + e.getMessage());
    }

    @Test
    void 未冻结表_写操作放行() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.FALSE);
        assertEquals(1L, guard.requireWritable(1L).getId());
    }

    /**
     * 关键：实体缓存说"没冻"、DB 说"冻了"时，守卫必须按 DB 真值拒写。
     * 定向 UPDATE 不同步一级缓存，这个交错真实存在。
     */
    @Test
    void 实体缓存说未冻结但DB已冻结_仍拒写() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));  // 陈旧缓存
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.TRUE);            // DB 真值
        ApiException e = assertThrows(ApiException.class, () -> guard.requireWritable(1L));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("冻结"), e.getMessage());
    }

    @Test
    void 表不存在_404() {
        when(forms.findById(anyLong())).thenReturn(Optional.empty());
        ApiException e = assertThrows(ApiException.class, () -> guard.requireWritable(9L));
        assertEquals(404, e.getStatusCode());
    }

    // ── 冻结 / 解冻 ──
    //
    // 注意：freeze/unfreeze 走的是**定向 UPDATE**（RegistrationFormRepository
    // 的 @Modifying @Query），不是 forms.save() —— 因为 RegistrationForm 无 @Version，
    // save(detached) 是全列 merge，能静默撤销别人的冻结（见 B4）。
    // 所以这里断言的是 freezeIfNotFrozen 被调用 + 实体的 frozen 被置位，
    // 真实持久化行为由 RegistrationFormFreezeIntegrationTest 覆盖。

    @Test
    void freeze_调用定向冻结并置位内存实体() {
        RegistrationForm f = form(1L, false);
        when(forms.findById(1L)).thenReturn(Optional.of(f));
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.FALSE);  // 尚未冻结
        when(forms.freezeIfNotFrozen(eq(1L), any(LocalDateTime.class))).thenReturn(1);

        guard.freeze(1L);

        // 不能用 forms.save —— 见 B4。定向 UPDATE 的返回值才是"真的冻上了"的证据。
        verify(forms).freezeIfNotFrozen(eq(1L), any(LocalDateTime.class));
        verify(forms, never()).save(any());
    }

    @Test
    void freeze_已冻结则前置短路_连定向UPDATE都不发() {
        // 幂等靠"先读 DB 真值，已冻就返回"实现，连一次多余的 UPDATE 都不发。
        // （原实现每次都发 UPDATE、只靠 WHERE frozen=false 命中 0 行，浪费一次写。）
        RegistrationForm f = form(1L, true);
        when(forms.findById(1L)).thenReturn(Optional.of(f));
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.TRUE);

        guard.freeze(1L);

        verify(forms, never()).freezeIfNotFrozen(anyLong(), any());
        verify(forms, never()).save(any());
    }

    @Test
    void freeze_定向UPDATE返回0行_视为并发已冻结且不重试() {
        // 两个请求都读到"未冻结"，都发 UPDATE；后到的那个拿到 0 行 —— 幂等。
        RegistrationForm f = form(1L, false);
        when(forms.findById(1L)).thenReturn(Optional.of(f));
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.FALSE);
        when(forms.freezeIfNotFrozen(eq(1L), any(LocalDateTime.class))).thenReturn(0);

        guard.freeze(1L);

        // 只发一次，不重试（重试也还是 0 行）
        verify(forms, times(1)).freezeIfNotFrozen(eq(1L), any(LocalDateTime.class));
        verify(forms, never()).save(any());
    }

    @Test
    void freeze_null安全() {
        assertDoesNotThrow(() -> guard.freeze(null));
        verifyNoInteractions(forms);
    }

    @Test
    void freeze_表不存在时不炸也不静默_有WARN路径() {
        when(forms.findById(1L)).thenReturn(Optional.empty());

        guard.freeze(1L);

        // 表不存在不能建一条冻结记录，也不能调定向 UPDATE
        verify(forms, never()).freezeIfNotFrozen(anyLong(), any());
        verify(forms, never()).save(any());
    }

    @Test
    void 解冻_无占用比赛时成功() {
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.TRUE);
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING))).thenReturn(List.of());
        when(forms.unfreezeIfFrozen(1L)).thenReturn(1);

        guard.unfreezeIfUnreferenced(1L);

        // eq(OCCUPYING)：如果生产代码把占用集合改成"含全部状态"（含 archived），
        // 这里 stub 就不匹配 → Mockito 返回空 List → 这条测试反而会红/绿不定，
        // 关键在 ② 那条"仍被占用则保持冻结"的测试会红。
        verify(contests).findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING));
        verify(forms).unfreezeIfFrozen(1L);
        verify(forms, never()).save(any());
    }

    @Test
    void 解冻_仍被占用比赛引用则保持冻结() {
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.TRUE);
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING)))
                .thenReturn(List.of(contest(2L, "还在用的比赛", "finished")));

        guard.unfreezeIfUnreferenced(1L);

        verify(forms, never()).unfreezeIfFrozen(anyLong());
        verify(forms, never()).save(any());
    }

    @Test
    void 解冻_未冻结的表不做任何事() {
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.FALSE);

        guard.unfreezeIfUnreferenced(1L);

        // 连"查有没有占用者"都不该做
        verifyNoInteractions(contests);
        verify(forms, never()).unfreezeIfFrozen(anyLong());
        verify(forms, never()).save(any());
    }

    @Test
    void 解冻_null安全() {
        assertDoesNotThrow(() -> guard.unfreezeIfUnreferenced(null));
        verifyNoInteractions(forms, contests);
    }

    // ── 归档失败回滚的强制解冻（B1）──

    @Test
    void 强制解冻_无条件执行且不查占用者() {
        // B1 场景：归档失败回滚时，这张表仍被本场 finished 比赛引用着。
        // 若这里走 unfreezeIfUnreferenced，必然查到自己 → 拒绝解冻 → 表永久锁死。
        // unfreeze() 连 entities.findById 都不调：定向 UPDATE 的 WHERE frozen=true
        // 本身就幂等，不需要先读后判。
        when(forms.unfreezeIfFrozen(1L)).thenReturn(1);

        guard.unfreeze(1L);

        verify(forms).unfreezeIfFrozen(1L);
        // 关键：**不查**占用者，否则又会卡在"自己引用自己"
        verifyNoInteractions(contests);
        verify(forms, never()).findById(anyLong());
    }

    @Test
    void 强制解冻_null安全() {
        assertDoesNotThrow(() -> guard.unfreeze(null));
        verifyNoInteractions(forms, contests);
    }

    @Test
    void 强制解冻_未冻结的表不产生写入() {
        // WHERE frozen = true 不匹配 → 0 行
        when(forms.unfreezeIfFrozen(1L)).thenReturn(0);

        guard.unfreeze(1L);

        verify(forms).unfreezeIfFrozen(1L);
        // 0 行不是错误：表本来就没冻结
        verifyNoInteractions(contests);
    }

    // ── 一表一比赛 ──

    @Test
    void 建赛_表未被占用_放行() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING))).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.assertNotUsedByOccupyingContest(1L, null));
    }

    @Test
    void 建赛_表已被占用_拒绝并指出是谁() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING)))
                .thenReturn(List.of(contest(7L, "第一届")));

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNotUsedByOccupyingContest(1L, null));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("第一届"), "错误信息应指出占用者：" + e.getMessage());
        assertTrue(e.getMessage().contains("7"), "错误信息应带上占用者 id：" + e.getMessage());
    }

    @Test
    void 建赛_排除自身_不算冲突() {
        // selfContestId 非 null 是**契约层面**的保护：ContestUpdate 一旦加了
        // formId 字段就能直接复用（改绑时把正在用的表再设一次不该被拒）。
        // 保留这条测试锁住契约；当前生产代码的唯一调用点（createContest）
        // 固定传 null，其自身路径由上面的建赛_* 用例覆盖。
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING)))
                .thenReturn(List.of(contest(7L, "自己")));
        assertDoesNotThrow(() -> guard.assertNotUsedByOccupyingContest(1L, 7L));
    }

    @Test
    void 建赛_引用冻结表被拒() {
        // 冻结表是归档比赛的历史快照。新比赛挂上去会得到一个"什么也做不了"的比赛：
        // 建赛放行但录报名全被冻结守卫拒。必须在建赛时就挡住。
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, true)));
        when(forms.findFrozenFlag(1L)).thenReturn(Boolean.TRUE);

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNotUsedByOccupyingContest(1L, null));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("冻结"), "错误信息应说明是冻结表：" + e.getMessage());
    }

    @Test
    void 建赛_引用未冻结但已被占用的表_仍按一表一比赛拒绝() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING)))
                .thenReturn(List.of(contest(7L, "第一届")));

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNotUsedByOccupyingContest(1L, null));
        assertEquals(400, e.getStatusCode());
    }

    @Test
    void 一表一比赛_null表id直接放行() {
        assertDoesNotThrow(() -> guard.assertNotUsedByOccupyingContest(null, 1L));
        verifyNoInteractions(contests);
    }

    /** finished 现在**算占用** —— 这条锁住 B3 的语义修正。 */
    @Test
    void 建赛_finished比赛仍占用报名表_新赛被拒() {
        // 历史 bug：排除列表是 {finished, archived}，finished 不算占用 →
        // A(finished) 与 B(preparing) 能共用一张表 → A 归档冻结时把 B 冻死。
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING)))
                .thenReturn(List.of(contest(7L, "上届", "finished")));

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNotUsedByOccupyingContest(1L, null));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("上届"), e.getMessage());
        assertTrue(e.getMessage().contains("finished"),
                "错误信息应带上占用者的状态，便于定位：" + e.getMessage());
    }

    // ── 归档前冻结守卫（B3）──

    @Test
    void 归档守卫_无其他占用者时放行() {
        when(contests.findOtherOccupyingContests(eq(1L), eq(7L))).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.assertNoOtherOccupyingContestBeforeFreeze(1L, 7L));
    }

    @Test
    void 归档守卫_其他未归档比赛占用时拒绝并指出是哪一场() {
        when(contests.findOtherOccupyingContests(eq(1L), eq(7L)))
                .thenReturn(List.of(contest(8L, "还活着的比赛", "preparing")));

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNoOtherOccupyingContestBeforeFreeze(1L, 7L));
        assertEquals(409, e.getStatusCode(), "冻结会冻死别的比赛，是冲突不是参数错误");
        assertTrue(e.getMessage().contains("还活着的比赛"), e.getMessage());
        assertTrue(e.getMessage().contains("8"), e.getMessage());
    }

    @Test
    void 归档守卫_null表id放行() {
        assertDoesNotThrow(() -> guard.assertNoOtherOccupyingContestBeforeFreeze(null, 7L));
        verifyNoInteractions(contests);
    }

    // ── 查占用者（deleteForm 用）──

    @Test
    void 查占用者_传占用集合并原样返回() {
        List<Contest> owners = List.of(contest(3L, "A", "running"), contest(4L, "B", "finished"));
        when(contests.findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING))).thenReturn(owners);

        assertEquals(owners, guard.findOccupyingContests(1L));
        verify(contests).findByFormIdAndStatusIn(eq(1L), eq(OCCUPYING));
    }

    @Test
    void 查占用者_null表id返回空() {
        assertTrue(guard.findOccupyingContests(null).isEmpty());
        verifyNoInteractions(contests);
    }

    @Test
    void 描述_多场冲突逐个列出() {
        String desc = guard.describe(List.of(contest(3L, "A", "running"), contest(4L, "B", "finished")));
        assertTrue(desc.contains("3「A」(running)"), desc);
        assertTrue(desc.contains("4「B」(finished)"), desc);
    }
}
