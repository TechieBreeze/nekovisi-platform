package com.contesthelper.service;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 无时区输入的时区解释（评审报告 P1 #11 + #14 / commit 87de0e0）
 *
 * 两条修复的回归测试：
 *   #14 web=true 时 zone name 必须是 Asia/Shanghai，不依赖 JVM systemDefault
 *   #11 catch(Exception) 静默吞异常 → 现在至少要能识别「格式不可解析」并原样透传
 *
 * 关键点：这些测试**故意把 JVM 默认时区设成 UTC**（与生产容器 TZ 无关），
 * 来证明结果与 systemDefault 解耦 —— 如果代码还在用 ZoneId.systemDefault()，
 * 本测试文件会红。
 */
class DomjudgeContestServiceTimezoneTest {

    private static TimeZone originalTz;
    private DomjudgeContestService service;

    @BeforeAll
    static void forceUtc() {
        originalTz = TimeZone.getDefault();
        // 故意设成 UTC：若实现依赖 systemDefault，输出就会变成 +00:00 而非 +08:00
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
    }

    @AfterAll
    static void restore() {
        // 必须恢复：污染全局时区会让后续测试类（共享同一 JVM）出现难查的偶发失败
        TimeZone.setDefault(originalTz);
    }

    @BeforeEach
    void setUp() {
        service = new DomjudgeContestService(null, null, null, null);
    }

    @Test
    void dj_naiveLocalTime_用上海时区而非JVM默认() {
        // JVM 默认已是 UTC；正确实现仍必须输出 +08:00
        assertEquals("2026-12-01T09:00:00+08:00", service.formatTimeForDj("2026-12-01 09:00:00"));
    }

    @Test
    void web_naiveLocalTime_zoneName固定为上海() {
        String r = service.formatTimeForWeb("2026-12-01 09:00:00");
        assertEquals("2026-12-01 09:00:00 Asia/Shanghai", r);
        assertTrue(r.endsWith("Asia/Shanghai"),
                "web 输出必须标注 Asia/Shanghai，实际=" + r);
    }

    @Test
    void dj_显式时区输入保持原偏移() {
        // 显式带时区的输入不受 SHANGHAI 影响
        assertEquals("2026-12-01T01:00:00+00:00", service.formatTimeForDj("2026-12-01T01:00:00Z"));
    }

    @Test
    void 无效输入原样透传且不抛异常() {
        // 修复前的行为：静默返回原值。现在行为不变（不抛），但已加日志。
        // 这条测试锁住「不抛」这个契约 —— 改坏成抛异常会打断整个建赛流程。
        assertEquals("tomorrow 9am", service.formatTimeForDj("tomorrow 9am"));
        assertEquals("tomorrow 9am", service.formatTimeForWeb("tomorrow 9am"));
    }

    @Test
    void null与空白返回null() {
        assertNull(service.formatTimeForDj(null));
        assertNull(service.formatTimeForWeb("   "));
    }
}
