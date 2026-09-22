package com.contesthelper.service;

import com.contesthelper.model.Contest;
import com.contesthelper.model.ContestAccount;
import com.contesthelper.model.Registration;
import com.contesthelper.repository.*;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * ContestPushService 纯函数与期望态计算单测。
 */
class ContestPushServiceTest {

    private final ContestPushService service = new ContestPushService(
            mock(ContestRepository.class), mock(OjConfigRepository.class),
            mock(RegistrationFormRepository.class), mock(RegistrationRepository.class),
            mock(ContestAccountRepository.class), mock(ContestOjEntityRepository.class),
            mock(GroupRoomMappingRepository.class), mock(DomjudgeClient.class),
            mock(DomjudgeWebClientFactory.class));

    // ==================== slugify ====================

    @Test
    void slugifyKeepsChineseAndAscii() {
        assertEquals("北京大学", ContestPushService.slugify("北京大学"));
        assertEquals("Team-A1", ContestPushService.slugify("Team-A1!@#"));
    }

    @Test
    void slugifyStripsPunctuationAndSpaces() {
        // 空格/标点被整体删除（slug 为连续字符串）
        assertEquals("helloworld", ContestPushService.slugify("hello world!"));
        assertEquals("abc", ContestPushService.slugify("a.b,c"));
    }

    @Test
    void slugifyEmptyReturnsUnknown() {
        assertEquals("unknown", ContestPushService.slugify(""));
        assertEquals("unknown", ContestPushService.slugify("!!!"));
    }

    @Test
    void slugifyTruncatesOver50() {
        String longText = "a".repeat(100);
        assertEquals(50, ContestPushService.slugify(longText).length());
    }

    // ==================== asciiSlugify ====================

    @Test
    void asciiSlugifyKeepsAsciiAndDashes() {
        assertEquals("Team-A_1", ContestPushService.asciiSlugify("Team-A_1"));
    }

    @Test
    void asciiSlugifyConvertsSpaceToDash() {
        assertEquals("hello-world", ContestPushService.asciiSlugify("hello world"));
    }

    @Test
    void asciiSlugifyEncodesChineseToHex() {
        String out = ContestPushService.asciiSlugify("中");
        assertTrue(out.matches("^[0-9a-f]{6}$"), "中文应按 UTF-8 hex 编码，实际: " + out);
    }

    @Test
    void asciiSlugifyEmptyReturnsUnknown() {
        assertEquals("unknown", ContestPushService.asciiSlugify(""));
    }

    @Test
    void asciiSlugifyTruncatesOver80() {
        String longText = "a".repeat(100);
        assertEquals(80, ContestPushService.asciiSlugify(longText).length());
    }

    // ==================== findSchoolKey ====================

    @Test
    void findSchoolKeyByLabel() {
        List<Object> fields = new ArrayList<>();
        fields.add(Map.of("key", "school", "label", "学校", "type", "text"));
        assertEquals("school", ContestPushService.findSchoolKey(fields));
    }

    @Test
    void findSchoolKeyByKeyName() {
        List<Object> fields = new ArrayList<>();
        fields.add(Map.of("key", "学校", "label", "学校名称", "type", "text"));
        assertEquals("学校", ContestPushService.findSchoolKey(fields));
    }

    @Test
    void findSchoolKeyNotFoundReturnsNull() {
        List<Object> fields = new ArrayList<>();
        fields.add(Map.of("key", "name", "label", "姓名", "type", "text"));
        assertNull(ContestPushService.findSchoolKey(fields));
        assertNull(ContestPushService.findSchoolKey(null));
        assertNull(ContestPushService.findSchoolKey(new ArrayList<>()));
    }

    // ==================== computeExpectedOrgs ====================

    @Test
    void computeExpectedOrgsUsesReposAndSchoolKey() {
        // 用 mock 注入可观察依赖的实例
        ContestAccountRepository accRepo = mock(ContestAccountRepository.class);
        RegistrationRepository regRepo = mock(RegistrationRepository.class);
        ContestPushService svc = new ContestPushService(
                mock(ContestRepository.class), mock(OjConfigRepository.class),
                mock(RegistrationFormRepository.class), regRepo,
                accRepo, mock(ContestOjEntityRepository.class),
                mock(GroupRoomMappingRepository.class), mock(DomjudgeClient.class),
                mock(DomjudgeWebClientFactory.class));

        Contest contest = Contest.builder().id(1L).prefix("NWU").build();
        List<Object> fields = new ArrayList<>();
        fields.add(Map.of("key", "school", "label", "学校"));

        ContestAccount acc = new ContestAccount();
        acc.setRegistrationId(100L);
        Registration reg = new Registration();
        reg.setId(100L);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("school", "西北大学");
        reg.setData(data);

        when(accRepo.findByContestId(1L)).thenReturn(List.of(acc));
        when(regRepo.findById(100L)).thenReturn(Optional.of(reg));

        Map<String, String> orgs = svc.computeExpectedOrgs(contest, fields);
        assertTrue(orgs.containsKey("NWU" + ContestPushService.slugify("西北大学")));
        assertEquals("西北大学", orgs.get("NWU" + ContestPushService.slugify("西北大学")));
    }

    @Test
    void computeExpectedOrgsSkipsNullSchool() {
        ContestAccountRepository accRepo = mock(ContestAccountRepository.class);
        RegistrationRepository regRepo = mock(RegistrationRepository.class);
        ContestPushService svc = new ContestPushService(
                mock(ContestRepository.class), mock(OjConfigRepository.class),
                mock(RegistrationFormRepository.class), regRepo,
                accRepo, mock(ContestOjEntityRepository.class),
                mock(GroupRoomMappingRepository.class), mock(DomjudgeClient.class),
                mock(DomjudgeWebClientFactory.class));

        Contest contest = Contest.builder().id(1L).prefix("NWU").build();
        List<Object> fields = new ArrayList<>();
        fields.add(Map.of("key", "school", "label", "学校"));

        ContestAccount acc = new ContestAccount();
        acc.setRegistrationId(100L);
        Registration reg = new Registration();
        reg.setId(100L);
        reg.setData(Map.of("school", "")); // 空学校 → 跳过

        when(accRepo.findByContestId(1L)).thenReturn(List.of(acc));
        when(regRepo.findById(100L)).thenReturn(Optional.of(reg));

        assertTrue(svc.computeExpectedOrgs(contest, fields).isEmpty());
    }

    @Test
    void computeExpectedOrgsSkipsWhenNoSchoolField() {
        ContestAccountRepository accRepo = mock(ContestAccountRepository.class);
        ContestPushService svc = new ContestPushService(
                mock(ContestRepository.class), mock(OjConfigRepository.class),
                mock(RegistrationFormRepository.class), mock(RegistrationRepository.class),
                accRepo, mock(ContestOjEntityRepository.class),
                mock(GroupRoomMappingRepository.class), mock(DomjudgeClient.class),
                mock(DomjudgeWebClientFactory.class));

        Contest contest = Contest.builder().id(1L).prefix("NWU").build();
        List<Object> fields = new ArrayList<>();
        fields.add(Map.of("key", "name", "label", "姓名"));

        when(accRepo.findByContestId(1L)).thenReturn(List.of(new ContestAccount()));

        assertTrue(svc.computeExpectedOrgs(contest, fields).isEmpty());
    }
}
