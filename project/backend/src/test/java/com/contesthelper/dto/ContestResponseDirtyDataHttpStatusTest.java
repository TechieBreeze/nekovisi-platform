package com.contesthelper.dto;

import com.contesthelper.exception.GlobalExceptionHandler;
import com.contesthelper.model.Contest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * V4 端到端：存量脏 export_fields 让读取侧抛 IllegalArgumentException 时，
 * 响应必须是 **400**，不是 500。
 *
 * <p>为什么要有这个测试：{@link ContestResponseExportFieldsTest} 已经锁住
 * "读取侧要抛异常"，但**抛了异常之后会变成什么 HTTP 状态码**取决于
 * {@link GlobalExceptionHandler}。那个 handler 缺失时异常掉进兜底 → 500，
 * 比赛详情页直接打不开。两条断言必须同时成立才算修好。
 *
 * <p>用 standaloneSetup 装一个"内嵌 controller"，它复现真实的
 * ContestResponseAssembler.assemble ← controller 的调用形状，
 * 不需要连数据库就能证明 HTTP 层面的行为。
 */
class ContestResponseDirtyDataHttpStatusTest {

    /** 复现 ContestsController 的 GET /{contestId} 形状：assemble → 序列化 */
    @RestController
    static class FakeContestsController {
        @GetMapping("/api/contests/{id}")
        Map<String, Object> get(@PathVariable Long id) {
            Contest c = new Contest();
            c.setId(id);
            c.setName("脏数据比赛");
            c.setPrefix("DIRTY");
            c.setExportFields(dirtyFields());
            return Map.of("contest", ContestResponse.fromContest(c));
        }

        /** 03af604 之前用 Map 结构写入的 export_fields（历史脏数据形态） */
        private List<Object> dirtyFields() {
            Map<String, Object> nested = new LinkedHashMap<>();
            nested.put("type", "school");
            return new ArrayList<>(Arrays.asList("rank", nested));
        }
    }

    @Test
    @DisplayName("V4: 脏 export_fields 的 GET 返回 400，不是 500（比赛详情页不能打不开）")
    void dirtyExportFieldsReturns400Not500() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new FakeContestsController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        String body = mvc.perform(get("/api/contests/1"))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertNotNull(body);
        assertFalse(body.contains("Internal Server Error"),
                "必须是 400；返回 500 说明 IllegalArgumentException handler 缺失: " + body);
        // detail 是业务可读的说明（哪列数据不合法），不是栈
        assertTrue(body.contains("exportFields") || body.contains("标量"),
                "detail 应说明 exportFields 数据不合法，实际=" + body);
        assertFalse(body.contains("com.contesthelper.dto.ContestResponse"),
                "响应体不得包含 Java 类名: " + body);
    }

    @Test
    @DisplayName("V4: 干净数据（标量数组）不受影响，仍 200 —— 不能把合法请求一起拒掉")
    void cleanExportFieldsStillWorks() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CleanContestsController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(get("/api/contests/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contest.export_fields[0]").value("rank"))
                .andExpect(jsonPath("$.contest.export_fields[1]").value("school"));
    }

    @RestController
    static class CleanContestsController {
        @GetMapping("/api/contests/{id}")
        Map<String, Object> get(@PathVariable Long id) {
            Contest c = new Contest();
            c.setId(id);
            c.setName("正常比赛");
            c.setPrefix("OK");
            c.setExportFields(new ArrayList<>(Arrays.asList("rank", "school")));
            return Map.of("contest", ContestResponse.fromContest(c));
        }
    }
}
