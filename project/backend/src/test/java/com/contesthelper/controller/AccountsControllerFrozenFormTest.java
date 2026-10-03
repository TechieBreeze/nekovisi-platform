package com.contesthelper.controller;

import com.contesthelper.dto.GenerateRequest;
import com.contesthelper.exception.ApiException;
import com.contesthelper.model.AccountBatch;
import com.contesthelper.model.RegistrationForm;
import com.contesthelper.repository.AccountBatchRepository;
import com.contesthelper.repository.AccountRepository;
import com.contesthelper.repository.OjConfigRepository;
import com.contesthelper.repository.RegistrationFormRepository;
import com.contesthelper.service.AccountGenerator;
import com.contesthelper.service.DomjudgeClient;
import com.contesthelper.service.DomjudgeWebClientFactory;
import com.contesthelper.service.RegistrationFormGuard;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * E2E 阶段 5 ADV37 的修复验收。
 *
 * <p><b>缺陷</b>：{@code POST /api/accounts/generate} 是唯一按 formId 直连、
 * 却没接 {@link RegistrationFormGuard} 的写入口。同一张被归档比赛冻结的报名表上，
 * {@code POST /api/registrations/forms/{id}/records} 和 {@code /import} 都正确 400，
 * 比赛级 generate-accounts 也正确 400（ContestAccountService 的 finished/archived 守卫），
 * 只有这里漏了 —— 绕过归档冻结批量造账号，造完还能继续 push 到 OJ。
 *
 * <p>修复前这个端点只做 {@code forms.existsById(formId)} 存在性校验，
 * 冻结表照样能造出 batch 并落库。
 *
 * <p>关键断言不只是状态码：<b>必须断言 batch 没被写库</b>
 * （{@code verify(batches, never()).save(any())}）。只断 400 的话，
 * 把守卫挪到 {@code batches.save()} 之后也能过，而那时脏数据已经落库了。
 */
class AccountsControllerFrozenFormTest {

    private record Harness(MockMvc mvc, AccountBatchRepository batches,
                            RegistrationFormGuard guard, AccountGenerator generator) {
    }

    private static Harness harness() {
        OjConfigRepository ojConfigs = mock(OjConfigRepository.class);
        AccountBatchRepository batches = mock(AccountBatchRepository.class);
        AccountRepository accounts = mock(AccountRepository.class);
        RegistrationFormRepository forms = mock(RegistrationFormRepository.class);
        AccountGenerator generator = mock(AccountGenerator.class);
        DomjudgeClient domjudge = mock(DomjudgeClient.class);
        DomjudgeWebClientFactory factory = mock(DomjudgeWebClientFactory.class);
        RegistrationFormGuard guard = mock(RegistrationFormGuard.class);

        AccountsController controller = new AccountsController(
                ojConfigs, batches, accounts, forms, generator, domjudge, factory, guard);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new com.contesthelper.exception.GlobalExceptionHandler())
                .setValidator(new org.springframework.validation.beanvalidation.LocalValidatorFactoryBean())
                .setMessageConverters(snakeCaseJsonConverter())
                .build();
        return new Harness(mvc, batches, guard, generator);
    }

    private static org.springframework.http.converter.HttpMessageConverter<?> snakeCaseJsonConverter() {
        com.fasterxml.jackson.databind.ObjectMapper mapper =
                com.fasterxml.jackson.databind.json.JsonMapper.builder()
                        .propertyNamingStrategy(
                                com.fasterxml.jackson.databind.PropertyNamingStrategies.SNAKE_CASE)
                        .addModule(new com.fasterxml.jackson.datatype.jsr310.JavaTimeModule())
                        .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                        .build();
        return new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(mapper);
    }

    @Test
    @DisplayName("冻结表 generate-accounts → 400，且 batch 绝不落库")
    void frozenFormRejectedAndNothingPersisted() throws Exception {
        Harness h = harness();
        when(h.guard().requireWritable(anyLong())).thenThrow(
                ApiException.badRequest("报名表已随比赛归档冻结，不可编辑。如需修改请复制该表新建一张"));

        h.mvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":88,\"prefix\":\"ARC\",\"password_length\":8}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("冻结")));

        // 守卫抛异常后不得有任何写库副作用
        verify(h.batches(), never()).save(any());
    }

    @Test
    @DisplayName("守卫必须真的被调用（防止有人绕过它退回 existsById）")
    void guardIsActuallyConsulted() throws Exception {
        Harness h = harness();
        when(h.guard().requireWritable(anyLong())).thenThrow(
                ApiException.badRequest("报名表已随比赛归档冻结"));

        h.mvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":88,\"prefix\":\"ARC\"}"))
                .andExpect(status().isBadRequest());

        verify(h.guard()).requireWritable(88L);
    }

    @Test
    @DisplayName("报名表不存在 → 404，且不落库")
    void missingFormRejected() throws Exception {
        Harness h = harness();
        when(h.guard().requireWritable(anyLong())).thenThrow(ApiException.notFound("报名表不存在"));

        h.mvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":999999,\"prefix\":\"ARC\"}"))
                .andExpect(status().isNotFound());

        verify(h.batches(), never()).save(any());
    }

    @Test
    @DisplayName("回归保护：未冻结表仍能正常生成（别把正常路径也堵死）")
    void nonFrozenFormStillWorks() throws Exception {
        Harness h = harness();
        RegistrationForm form = new RegistrationForm();
        form.setId(88L);
        when(h.guard().requireWritable(anyLong())).thenReturn(form);

        AccountBatch batch = new AccountBatch();
        batch.setId(5L);
        batch.setFormId(88L);
        batch.setPrefix("ARC");
        batch.setPasswordLength(8);
        batch.setCreatedAt(LocalDateTime.now());
        batch.setUpdatedAt(LocalDateTime.now());
        when(h.batches().save(any())).thenReturn(batch);

        h.mvc().perform(post("/api/accounts/generate")
                        .contentType("application/json")
                        .content("{\"form_id\":88,\"prefix\":\"ARC\",\"password_length\":8}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.form_id").value(88));

        verify(h.batches()).save(any());
        // 存在性由守卫一次解决，不再单独 existsById 查一次
        verify(h.guard()).requireWritable(88L);
    }
}
