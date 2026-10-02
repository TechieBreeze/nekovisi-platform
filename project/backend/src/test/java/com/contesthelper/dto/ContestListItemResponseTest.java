package com.contesthelper.dto;

import com.contesthelper.model.Contest;
import com.contesthelper.model.RegistrationForm;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ContestListItemResponse 单测 — Round 7 m2 回归保护。
 *
 * 验证 listContests 返回字段与前端 types/contest.ts ContestListItem 严格对齐。
 */
class ContestListItemResponseTest {

    private Contest newContest(Long id, String name) {
        Contest c = new Contest();
        c.setId(id);
        c.setName(name);
        c.setStatus("preparing");
        return c;
    }

    @Test
    void fromContestMapsBasicFields() {
        Contest c = newContest(3L, "测试赛");
        ContestListItemResponse r = ContestListItemResponse.fromContest(c, "2025金马五校", 52L);
        assertEquals(3L, r.getId());
        assertEquals("测试赛", r.getName());
        assertEquals("preparing", r.getStatus());
        assertEquals("2025金马五校", r.getFormName());
        assertEquals(52L, r.getRegistrationCount());
    }

    @Test
    void nullFormNameDefaultsToEmptyString() {
        Contest c = newContest(1L, "赛");
        // formName null 时前端收到 ""（避免 undefined → JSON null 触发 schema 警告）
        ContestListItemResponse r = ContestListItemResponse.fromContest(c, null, 0L);
        assertEquals("", r.getFormName());
    }

    @Test
    void registrationCountZeroIsPreserved() {
        Contest c = newContest(1L, "赛");
        ContestListItemResponse r = ContestListItemResponse.fromContest(c, "form", 0L);
        assertEquals(0L, r.getRegistrationCount());
    }
}