package com.contesthelper.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Round 9 fix 测试：DomjudgeContestService.formatTimeForDj 必须带时区后缀。
 *
 * 历史 bug：输入 "2026-12-01 09:00:00" 无时区时，输出 "2026-12-01T09:00:00"（无 tz 后缀），
 * DJ API 9.0 报 400 "Can not parse start_time"。修复后必须带 +08:00。
 */
class DomjudgeContestServiceFormatTimeTest {

    private DomjudgeContestService service;

    @BeforeEach
    void setUp() {
        // 强制 JVM 默认时区为 Asia/Shanghai 模拟服务器环境
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        // 直接 new service 不需要注入（只测 format 方法）
        service = new DomjudgeContestService(null, null, null, null);
    }

    @Test
    void formatTimeForDj_naiveLocalTime_addsOffset() {
        // 之前会输出 "2026-12-01T09:00:00" → DJ 拒
        String result = service.formatTimeForDj("2026-12-01 09:00:00");
        assertEquals("2026-12-01T09:00:00+08:00", result);
    }

    @Test
    void formatTimeForDj_isoWithT_naive_addsOffset() {
        String result = service.formatTimeForDj("2026-12-01T09:00:00");
        assertEquals("2026-12-01T09:00:00+08:00", result);
    }

    @Test
    void formatTimeForDj_isoWithZ_usesUTC() {
        String result = service.formatTimeForDj("2026-12-01T01:00:00Z");
        // UTC 1:00 = Shanghai 9:00
        assertEquals("2026-12-01T01:00:00+00:00", result);
    }

    @Test
    void formatTimeForDj_isoWithOffset_preservesOffset() {
        String result = service.formatTimeForDj("2026-12-01T09:00:00+08:00");
        assertEquals("2026-12-01T09:00:00+08:00", result);
    }

    @Test
    void formatTimeForDj_compactOffset_addsColon() {
        // "+0800" → "+08:00"
        String result = service.formatTimeForDj("2026-12-01T09:00:00+0800");
        assertEquals("2026-12-01T09:00:00+08:00", result);
    }

    @Test
    void formatTimeForDj_null_returnsNull() {
        assertNull(service.formatTimeForDj(null));
    }

    @Test
    void formatTimeForDj_blank_returnsNull() {
        assertNull(service.formatTimeForDj(""));
        assertNull(service.formatTimeForDj("   "));
    }

    @Test
    void formatTimeForDj_invalid_returnsOriginal() {
        // 解析失败时 fallback 原值，不抛异常
        assertEquals("garbage", service.formatTimeForDj("garbage"));
    }

    @Test
    void formatTimeForWeb_naiveLocalTime_appendsZoneName() {
        // Web 端接受 "yyyy-MM-dd HH:mm:ss Asia/Shanghai"
        String result = service.formatTimeForWeb("2026-12-01 09:00:00");
        assertEquals("2026-12-01 09:00:00 Asia/Shanghai", result);
    }

    @Test
    void formatTimeForWeb_isoWithOffset_appendsZoneName() {
        // 带 offset 的也按 Asia/Shanghai 输出（web 编辑页统一时区）
        String result = service.formatTimeForWeb("2026-12-01T09:00:00+08:00");
        assertEquals("2026-12-01 09:00:00 Asia/Shanghai", result);
    }
}