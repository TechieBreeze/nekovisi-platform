package com.contesthelper.exception;

import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import jakarta.validation.ConstraintViolationException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.util.LinkedHashSet;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GlobalExceptionHandler 状态码映射测试。
 *
 * <p>覆盖目标：任何"本该 4xx 却 500"的漏洞，根因都是异常类型没有被 handler 接住，
 * 于是掉进 {@code handleGeneric}。本测试直接调用各 handler，断言状态码与响应体。
 *
 * <p>响应体断言全部要求**不泄露内部细节**：只允许固定文案或业务可读信息，
 * 不得出现异常原文（堆栈、SQL、内网地址）。
 */
class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    private static Map<String, String> bodyOf(ResponseEntity<Map<String, String>> r) {
        assertNotNull(r.getBody(), "响应体不应为 null");
        return r.getBody();
    }

    // ==================== V4: IllegalArgumentException → 400 ====================

    @Test
    @DisplayName("V4: ContestResponse 脏数据守卫抛的 IllegalArgumentException → 400 而非 500")
    void illegalArgumentMapsTo400() {
        IllegalArgumentException e = new IllegalArgumentException("exportFields 只接受字符串/数字/布尔等标量");
        ResponseEntity<Map<String, String>> r = handler.handleIllegalArgument(e);
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode(),
                "读取侧脏数据守卫必须映射成 400；映射缺失时整个 GET 会 500");
        assertEquals("exportFields 只接受字符串/数字/布尔等标量", bodyOf(r).get("detail"));
    }

    @Test
    @DisplayName("V4: 异常无 message 时给固定文案（不返回 null detail 触发 Map.of NPE）")
    void illegalArgumentWithoutMessageGetsFallback() {
        ResponseEntity<Map<String, String>> r = handler.handleIllegalArgument(new IllegalArgumentException());
        assertEquals(HttpStatus.BAD_REQUEST, r.getStatusCode());
        assertEquals("请求参数不合法", bodyOf(r).get("detail"));
    }

    @Test
    @DisplayName("V4: detail 里不能出现 Java 栈帧/类名等内部细节")
    void illegalArgumentDetailIsClean() {
        String msg = "比赛不存在";
        String detail = bodyOf(handler.handleIllegalArgument(new IllegalArgumentException(msg))).get("detail");
        assertFalse(detail.contains("com.contesthelper"), "不应泄露包名");
        assertFalse(detail.contains(".java:"), "不应泄露行号");
        assertEquals(msg, detail);
    }

    // ==================== 防御性: ConstraintViolationException → 422 ====================

    @Test
    @DisplayName("防御性: ConstraintViolationException → 422（当前无调用方，等 @RequestParam @NotNull 时生效）")
    void constraintViolationMapsTo422() {
        // 当前项目里还没有 @RequestParam/@PathVariable 上的约束，属于防御性补全：
        // 一旦有人加上，Spring 抛的是 ConstraintViolationException，
        // 没有这个 handler 就会掉进兜底变成 500。
        try (jakarta.validation.ValidatorFactory factory =
                     jakarta.validation.Validation.buildDefaultValidatorFactory()) {
            var violations = factory.getValidator().validate(new Probe());
            assertFalse(violations.isEmpty(), "探针类本身应违规（page=0 < @Min(1)），否则测的不是 handler");

            ConstraintViolationException e = new ConstraintViolationException(new LinkedHashSet<>(violations));
            ResponseEntity<Map<String, String>> r = handler.handleConstraintViolation(e);
            assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, r.getStatusCode(),
                    "方法参数级约束失败应是 422，不是兜底 500");
            assertNotNull(bodyOf(r).get("detail"));
        }
    }

    /** 供 ConstraintViolationException 构造用的探针类 */
    public static class Probe {
        @jakarta.validation.constraints.Min(1)
        private int page = 0;
    }

    // ==================== 乐观锁 → 409 ====================

    @Test
    @DisplayName("RegistrationForm 加 @Version 后：OptimisticLockException → 409 而非 500")
    void optimisticLockMapsTo409() {
        OptimisticLockException e = new OptimisticLockException("Row was updated or deleted by another transaction");
        ResponseEntity<Map<String, String>> r = handler.handleOptimisticLock(e);
        assertEquals(HttpStatus.CONFLICT, r.getStatusCode(),
                "并发写冲突是 409，不是 500；fix B4 加 @Version 后一定会走到这里");
        assertTrue(bodyOf(r).get("detail").contains("刷新"), "应提示用户刷新重试");
    }

    @Test
    @DisplayName("Spring 包装的 ObjectOptimisticLockingFailureException 同样 → 409")
    void springOptimisticLockWrapperMapsTo409() {
        var e = new ObjectOptimisticLockingFailureException("RegistrationForm", 7L);
        assertEquals(HttpStatus.CONFLICT, handler.handleOptimisticLock(e).getStatusCode());
    }

    @Test
    @DisplayName("Hibernate flush 时包成 RollbackException(OptimisticLockException) → 仍必须 409")
    void rollbackWrappingOptimisticLockMapsTo409() {
        // 这是 JPA 最常见的实际抛出形态：flush 阶段的 OptimisticLockException 被包进 RollbackException。
        // 若只注册 @ExceptionHandler(OptimisticLockException.class)，这条路径仍会 500。
        RollbackException e = new RollbackException("flush failed",
                new OptimisticLockException("stale row"));
        ResponseEntity<Map<String, String>> r = handler.handleRollback(e);
        assertEquals(HttpStatus.CONFLICT, r.getStatusCode(),
                "包着乐观锁的 RollbackException 必须被识别成 409");
    }

    @Test
    @DisplayName("非乐观锁的 RollbackException 仍回 500（不能把真实故障吞成 409）")
    void plainRollbackStillMapsTo500() {
        RollbackException e = new RollbackException("db gone",
                new java.sql.SQLException("connection reset"));
        ResponseEntity<Map<String, String>> r = handler.handleRollback(e);
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, r.getStatusCode());
        assertEquals("Internal Server Error", bodyOf(r).get("detail"),
                "500 也必须用固定文案，不泄露 SQL");
    }

    // ==================== DataIntegrityViolationException ====================

    @Test
    @DisplayName("NOT NULL 违例仍回 500，但 detail 是固定文案（不把列名/SQL 泄露给客户端）")
    void dataIntegrityStays500WithFixedDetail() {
        DataIntegrityViolationException e = new DataIntegrityViolationException(
                "could not execute statement",
                new org.springframework.dao.DataIntegrityViolationException("null value in column \"form_id\""));
        ResponseEntity<Map<String, String>> r = handler.handleDataIntegrity(e);
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, r.getStatusCode());
        String detail = bodyOf(r).get("detail");
        assertEquals("Internal Server Error", detail);
        assertFalse(detail.contains("form_id"), "响应体不得包含数据库列名");
        assertFalse(detail.contains("SQL"), "响应体不得包含 SQL 细节");
    }

    // ==================== 兜底 handler 不回归 ====================

    @Test
    @DisplayName("兜底 handler 仍返回固定文案（不泄露堆栈）")
    void genericHandlerLeaksNothing() {
        ResponseEntity<Map<String, String>> r = handler.handleGeneric(new RuntimeException("boom at com.contesthelier.X:12"));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, r.getStatusCode());
        assertEquals("Internal Server Error", bodyOf(r).get("detail"));
    }

    @Test
    @DisplayName("ApiException 状态码原样透传（已有行为不能被新 handler 改掉）")
    void apiExceptionUnchanged() {
        assertEquals(502, handler.handleApiException(new ApiException(502, "OJ 服务不可用")).getStatusCode().value());
        assertEquals(404, handler.handleApiException(ApiException.notFound("x")).getStatusCode().value());
    }
}
