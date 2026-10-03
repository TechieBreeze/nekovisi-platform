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
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

/**
 * 报名表冻结守卫（V6）。
 *
 * 覆盖三条规则：冻结后拒写、解冻条件、一表一比赛。
 */
@ExtendWith(MockitoExtension.class)
class RegistrationFormGuardTest {

    @Mock RegistrationFormRepository forms;
    @Mock ContestRepository contests;
    RegistrationFormGuard guard;

    private static final List<String> TERMINAL = List.of("finished", "archived");

    @BeforeEach
    void setUp() {
        guard = new RegistrationFormGuard(forms, contests);
    }

    private RegistrationForm form(long id, boolean frozen) {
        RegistrationForm f = new RegistrationForm();
        f.setId(id);
        f.setName("表" + id);
        f.setFrozen(frozen);
        return f;
    }

    private Contest contest(long id, String name) {
        Contest c = new Contest();
        c.setId(id);
        c.setName(name);
        return c;
    }

    // ── 冻结后拒写 ──

    @Test
    void 冻结表_写操作被拒() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, true)));

        ApiException e = assertThrows(ApiException.class, () -> guard.requireWritable(1L));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("冻结"), "错误信息应说明是冻结导致：" + e.getMessage());
    }

    @Test
    void 未冻结表_写操作放行() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        assertEquals(1L, guard.requireWritable(1L).getId());
    }

    @Test
    void 表不存在_404() {
        when(forms.findById(anyLong())).thenReturn(Optional.empty());
        ApiException e = assertThrows(ApiException.class, () -> guard.requireWritable(9L));
        assertEquals(404, e.getStatusCode());
    }

    // ── 冻结 / 解冻 ──

    @Test
    void freeze_设置frozen与frozenAt() {
        RegistrationForm f = form(1L, false);
        when(forms.findById(1L)).thenReturn(Optional.of(f));

        guard.freeze(1L);

        assertTrue(f.isFrozen());
        assertNotNull(f.getFrozenAt());
        verify(forms).save(f);
    }

    @Test
    void freeze_幂等_已冻结不重复写() {
        RegistrationForm f = form(1L, true);
        when(forms.findById(1L)).thenReturn(Optional.of(f));

        guard.freeze(1L);

        verify(forms, never()).save(any());
    }

    @Test
    void freeze_null安全() {
        assertDoesNotThrow(() -> guard.freeze(null));
        verifyNoInteractions(forms);
    }

    @Test
    void 解冻_无其他非终态比赛引用时成功() {
        RegistrationForm f = form(1L, true);
        when(forms.findById(1L)).thenReturn(Optional.of(f));
        when(contests.findByFormIdAndStatusNotIn(eq(1L), any())).thenReturn(List.of());

        guard.unfreezeIfUnreferenced(1L);

        assertFalse(f.isFrozen());
        assertNull(f.getFrozenAt());
        verify(forms).save(f);
    }

    @Test
    void 解冻_仍被非终态比赛引用则保持冻结() {
        RegistrationForm f = form(1L, true);
        when(forms.findById(1L)).thenReturn(Optional.of(f));
        when(contests.findByFormIdAndStatusNotIn(eq(1L), any()))
                .thenReturn(new ArrayList<>(List.of(contest(2L, "还在用的比赛"))));

        guard.unfreezeIfUnreferenced(1L);

        assertTrue(f.isFrozen(), "还有比赛在用时不能解冻，否则那张比赛的历史会被改坏");
        verify(forms, never()).save(any());
    }

    @Test
    void 解冻_未冻结的表不做任何事() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));

        guard.unfreezeIfUnreferenced(1L);

        verify(forms, never()).save(any());
    }

    // ── 一表一比赛 ──

    @Test
    void 建赛_表未被占用_放行() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusNotIn(eq(1L), any())).thenReturn(List.of());
        assertDoesNotThrow(() -> guard.assertNotUsedByActiveContest(1L, null));
    }

    @Test
    void 建赛_表已被占用_拒绝并指出是谁() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusNotIn(eq(1L), any()))
                .thenReturn(List.of(contest(7L, "第一届")));

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNotUsedByActiveContest(1L, null));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("第一届"), "错误信息应指出占用者：" + e.getMessage());
    }

    @Test
    void 建赛_改绑自己的表_不算冲突() {
        // 排除自身：把自己正在用的表再设一次不应该被拒
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusNotIn(eq(1L), any()))
                .thenReturn(List.of(contest(7L, "自己")));
        assertDoesNotThrow(() -> guard.assertNotUsedByActiveContest(1L, 7L));
    }

    @Test
    void 建赛_引用冻结表被拒() {
        // 冻结表是归档比赛的历史快照。新比赛挂上去会得到一个"什么也做不了"的比赛：
        // 建赛放行但录报名全被冻结守卫拒。必须在建赛时就挡住。
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, true)));

        ApiException e = assertThrows(ApiException.class,
                () -> guard.assertNotUsedByActiveContest(1L, null));
        assertEquals(400, e.getStatusCode());
        assertTrue(e.getMessage().contains("冻结"), "错误信息应说明是冻结表：" + e.getMessage());
    }

    @Test
    void 建赛_引用未冻结但已被占用的表_仍按一表一比赛拒绝() {
        when(forms.findById(1L)).thenReturn(Optional.of(form(1L, false)));
        when(contests.findByFormIdAndStatusNotIn(eq(1L), any()))
                .thenReturn(List.of(contest(7L, "第一届")));

        assertThrows(ApiException.class, () -> guard.assertNotUsedByActiveContest(1L, null));
    }

    @Test
    void 一表一比赛_null表id直接放行() {
        assertDoesNotThrow(() -> guard.assertNotUsedByActiveContest(null, 1L));
        verifyNoInteractions(contests);
    }
}
