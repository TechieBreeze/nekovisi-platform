package com.contesthelper.dto;

import com.contesthelper.model.Contest;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * exportFields：实体 List&lt;Object&gt;（JSON 列）→ DTO List&lt;String&gt;（评审报告 P1 #8 / commit 03af604）
 *
 * 修复前：{@code o.toString()} 对嵌套结构会拍平成 "{type=school}"（Java Map 语法），
 * 既不是合法 JSON 也不是前端能用的字段名，且**全程无报错**，脏数据一路流到导出文件。
 *
 * 修复后：非标量显式抛 IllegalArgumentException，脏数据炸在读取侧。
 */
class ContestResponseExportFieldsTest {

    private Contest contestWith(List<Object> fields) {
        Contest c = new Contest();
        c.setId(1L);
        c.setName("t");
        c.setPrefix("PFX");
        c.setExportFields(fields);
        return c;
    }

    @Test
    void 纯字符串原样透传() {
        List<Object> in = new ArrayList<>(Arrays.asList("rank", "school", "name"));
        ContestResponse r = ContestResponse.fromContest(contestWith(in));
        assertEquals(List.of("rank", "school", "name"), r.getExportFields());
    }

    @Test
    void 数字与布尔转字符串() {
        List<Object> in = new ArrayList<>(Arrays.asList(1, 2.5, true, false));
        ContestResponse r = ContestResponse.fromContest(contestWith(in));
        assertEquals(List.of("1", "2.5", "true", "false"), r.getExportFields());
    }

    @Test
    void null元素保留为null() {
        List<Object> in = new ArrayList<>(Arrays.asList("a", null, "b"));
        ContestResponse r = ContestResponse.fromContest(contestWith(in));
        assertEquals(3, r.getExportFields().size());
        assertNull(r.getExportFields().get(1));
    }

    @Test
    void null列表得到空列表() {
        Contest c = contestWith(null);
        ContestResponse r = ContestResponse.fromContest(c);
        assertNotNull(r.getExportFields());
        assertTrue(r.getExportFields().isEmpty());
    }

    /** 核心回归：嵌套 Map 必须抛异常，而不是 toString 拍平。 */
    @Test
    void 嵌套Map抛异常而非静默拍平() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("type", "school");
        List<Object> in = new ArrayList<>(Arrays.asList("rank", nested));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ContestResponse.fromContest(contestWith(in)));
        assertTrue(e.getMessage().contains("标量"), "异常信息应说明只接受标量，实际=" + e.getMessage());
    }

    @Test
    void 嵌套List抛异常() {
        List<Object> in = new ArrayList<>(Arrays.asList(List.of("a", "b")));
        assertThrows(IllegalArgumentException.class,
                () -> ContestResponse.fromContest(contestWith(in)));
    }
}
