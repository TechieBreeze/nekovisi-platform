package com.contesthelper.service;

import com.contesthelper.exception.ApiException;
import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.ContestAccountRepository;
import com.contesthelper.repository.ContestRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.repository.RegistrationRepository;
import com.contesthelper.repository.SeatAssignmentRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ContestAccountService.generateContestAccounts 结构性错误抛 ApiException 测试。
 *
 * 业务可恢复错误（部分账号生成失败等）走 errors list，不抛异常。
 * 结构性错误（比赛/报名表不存在）必须抛 ApiException 4xx，让 HTTP 层映射为 404。
 */
class ContestAccountServiceTest {

    private final ContestRepository contests = mock(ContestRepository.class);
    private final RegistrationFormRepository forms = mock(RegistrationFormRepository.class);
    private final RegistrationRepository registrations = mock(RegistrationRepository.class);
    private final SeatAssignmentRepository seatAssignments = mock(SeatAssignmentRepository.class);
    private final ContestAccountRepository contestAccounts = mock(ContestAccountRepository.class);

    private ContestAccountService newService() {
        return new ContestAccountService(
            contests, forms, registrations, seatAssignments, contestAccounts, mock(PushTaskService.class));
    }

    @Test
    void generateContestAccountsContestNotFoundThrows404() {
        when(contests.findLockedById(99L)).thenReturn(Optional.empty());
        ContestAccountService svc = newService();
        ApiException ex = assertThrows(ApiException.class,
            () -> svc.generateContestAccounts(99L));
        assertEquals(404, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("比赛不存在"));
    }

    @Test
    void generateContestAccountsFormNotFoundThrows404() {
        Contest c = new Contest();
        c.setId(1L);
        c.setFormId(7L);
        when(contests.findLockedById(1L)).thenReturn(Optional.of(c));
        when(forms.findById(7L)).thenReturn(Optional.empty());

        ContestAccountService svc = newService();
        ApiException ex = assertThrows(ApiException.class,
            () -> svc.generateContestAccounts(1L));
        assertEquals(404, ex.getStatusCode());
        assertTrue(ex.getMessage().contains("报名表"));
    }
}