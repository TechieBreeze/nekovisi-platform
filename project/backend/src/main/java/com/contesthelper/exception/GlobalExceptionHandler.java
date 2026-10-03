package com.contesthelper.exception;

import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.RollbackException;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.Map;

/**
 * 全局异常处理 — 将业务异常与 Spring 标准异常统一转换为 FastAPI 兼容的错误响应格式。
 *
 * <p>错误语义对齐 FastAPI：
 * <ul>
 *   <li>业务异常 ApiException → 原状态码（400/401/404/409/...）</li>
 *   <li>请求体/参数校验失败 → 422（对应 FastAPI RequestValidationError）</li>
 *   <li>方法不允许 → 405（对应 FastAPI 405）</li>
 *   <li>无匹配资源 → 404（对应 FastAPI 404）</li>
 *   <li>请求体不可读/类型不匹配 → 400/422</li>
 *   <li>其余未知异常 → 500（仅此处打 ERROR 日志）</li>
 * </ul>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, String>> handleApiException(ApiException e) {
        return ResponseEntity.status(e.getStatusCode())
                .body(Map.of("detail", e.getMessage()));
    }

    /**
     * 方法级参数校验失败（Spring 6.1+）— 同样是 422。
     *
     * <p>与 {@link MethodArgumentNotValidException} 的区别：后者只在参数带
     * {@code @Valid} 且校验的是**对象**时抛出；而像
     * {@code updateContestRooms(@RequestBody List<@NotNull Long> roomIds)} 这种
     * 对**容器元素**做约束的场景，Spring 抛的是 HandlerMethodValidationException。
     * 本项目 Spring 6.2，不处理它就会掉进兜底的 Exception handler → 500。
     * 实测：PUT /api/contests/{id}/rooms 传 [1, null] 原返回 500。
     */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<Map<String, String>> handleMethodValidation(HandlerMethodValidationException e) {
        String detail = e.getAllValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream())
                .map(err -> err.getDefaultMessage() == null ? "参数校验失败" : err.getDefaultMessage())
                .findFirst()
                .orElse("参数校验失败");
        return ResponseEntity.status(422).body(Map.of("detail", detail));
    }

    /** @Valid 请求体校验失败 — FastAPI 语义 422 */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> handleValidation(MethodArgumentNotValidException e) {
        String detail = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .findFirst()
                .orElse("请求参数校验失败");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(Map.of("detail", detail));
    }

    /** 缺少必填请求参数 — FastAPI query 参数缺失语义 422 */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, String>> handleMissingParam(MissingServletRequestParameterException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(Map.of("detail", "缺少必填参数: " + e.getParameterName()));
    }

    /** 路径参数类型不匹配 — FastAPI 路径参数校验语义 422 */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> handleTypeMismatch(MethodArgumentTypeMismatchException e) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                .body(Map.of("detail", "参数 '" + e.getName() + "' 类型不合法: " + e.getValue()));
    }

    /** 请求方法不允许 — FastAPI 语义 405 */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, String>> handleMethodNotAllowed(HttpRequestMethodNotSupportedException e) {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED)
                .body(Map.of("detail", "方法不允许: " + e.getMethod()));
    }

    /** 无匹配路由或静态资源 — FastAPI 语义 404（/api/* 路径不再回落 SPA 兜底） */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, String>> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("detail", "资源不存在: " + e.getResourcePath()));
    }

    /** 请求体不可读（空体 / JSON 语法错误） — FastAPI 语义 400 */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> handleNotReadable(HttpMessageNotReadableException e) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("detail", "请求体格式错误或为空"));
    }

    /**
     * 业务层用 IllegalArgumentException 表达"入参/状态不合法" → 400。
     *
     * <p>为什么必须加：这些 throw 点都在 @RestController 方法体内**没有** try/catch 兜住，
     * 原来一律掉进 {@link #handleGeneric} 变成 500：
     * <ul>
     *   <li>{@code ContestResponse.exportFieldToString} —— 读取侧的脏数据守卫；</li>
     *   <li>{@code ResolverService} / {@code EventFeedService} 的"比赛不存在/OJ 未关联"等 4 处；</li>
     *   <li>{@code RoomsController} 的"结束编号不能小于起始编号"等。
     * </ul>
     * 其中 ContestResponse 那条最要命：{@code contests.export_fields} 是 NOT NULL 列，
     * 03af604 之前用 Map 结构写入的存量脏数据会让**每一次读取该比赛的 GET 都 500**。
     *
     * <p>注意：ContestsController:800/859/885 已有自己的
     * {@code catch (IllegalArgumentException e) -> badRequest}，本 handler 不影响它们；
     * 而 {@link DomjudgeClient.HttpStatusException} 继承 RuntimeException 不是
     * IllegalArgumentException，proxy 链路的 4xx 状态码透传也不受影响。
     *
     * <p>R11-C-008 防御：本 handler 的输入 e.getMessage() 来自业务文案（RoomsController
     * / EventFeedService / ContestResponse 均经人工 review），不暴露数据库列名/路径。
     * 但 IAE 也可来自 Spring 框架内部（罕见）。这里做长度限制与多行收敛：
     * 仅取**首行**且 ≤ 200 字符，避免任何调用方把异常栈链透传到前端。
     */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, String>> handleIllegalArgument(IllegalArgumentException e) {
        String msg = sanitize(e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(Map.of("detail", msg));
    }

    /** R11-C-008 防御：截到首行且 ≤ 200 字符 */
    private static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "请求参数不合法";
        }
        String firstLine = raw.split("\\r?\\n", 2)[0];
        if (firstLine.length() > 200) {
            firstLine = firstLine.substring(0, 200) + "...";
        }
        return firstLine;
    }

    /**
     * 方法参数级约束校验失败（@RequestParam / @PathVariable 上的 @NotNull / @Min 等，
     * 非 @Valid 请求体的场景）→ 422。
     *
     * <p>当前项目里还没有这样的参数（防御性）：一旦有人给某个
     * {@code @RequestParam Long formId} 补上 @NotNull，Spring 6.1+ 抛的是
     * ConstraintViolationException（而非 HandlerMethodValidationException），
     * 没有这个 handler 就会变 500。
     */
    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Map<String, String>> handleConstraintViolation(ConstraintViolationException e) {
        String detail = e.getConstraintViolations().stream()
                .map(v -> {
                    String path = v.getPropertyPath() == null ? "" : v.getPropertyPath().toString();
                    return (path.isEmpty() ? "" : path + ": ") + v.getMessage();
                })
                .findFirst()
                .orElse("参数校验失败");
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY).body(Map.of("detail", detail));
    }

    /**
     * 乐观锁冲突（实体加了 @Version 后的并发写）→ 409。
     *
     * <p>RegistrationForm 正在加 @Version，届时并发 PUT 同一张表会抛
     * {@code jakarta.persistence.OptimisticLockException}（JPA）或
     * {@code org.springframework.orm.ObjectOptimisticLockingFailureException}（Spring 包装）。
     * 两者都是**并发冲突**而非服务器故障，回 409 让前端提示"请重试"，
     * 否则并发下用户会看到一个毫无线索的 500。
     *
     * <p>JPA 层的 OptimisticLockException 在 flush 时可能包成
     * {@code jakarta.persistence.RollbackException}，这里一并处理。
     */
    @ExceptionHandler({OptimisticLockException.class, ObjectOptimisticLockingFailureException.class})
    public ResponseEntity<Map<String, String>> handleOptimisticLock(Exception e) {
        log.warn("乐观锁冲突（并发修改同一资源）: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of("detail", "资源已被其他用户修改，请刷新后重试"));
    }

    @ExceptionHandler(RollbackException.class)
    public ResponseEntity<Map<String, String>> handleRollback(RollbackException e) {
        // Hibernate 在 flush 时把 OptimisticLockException 包进 RollbackException 再抛，
        // 这里必须先探测再决定 409/500，否则并发写依然会看到 500。
        Throwable cause = rootCauseOf(e);
        if (cause instanceof OptimisticLockException) {
            log.warn("乐观锁冲突（RollbackException 包装，事务回滚）: {}", e.getMessage());
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("detail", "资源已被其他用户修改，请刷新后重试"));
        }
        log.error("事务回滚异常（root cause: {}）", cause == null ? "unknown" : cause.getClass().getName(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("detail", "Internal Server Error"));
    }

    private static Throwable rootCauseOf(Throwable t) {
        Throwable cur = t;
        while (cur != null) {
            if (cur instanceof OptimisticLockException) {
                return cur;
            }
            Throwable next = cur.getCause();
            if (next == null || next == cur) {
                return null;
            }
            cur = next;
        }
        return null;
    }

    /**
     * 数据库约束冲突（NOT NULL / 唯一键 / 外键）→ 仍返回 500，但**单独打一条带根因的 ERROR**。
     *
     * <p>为什么保留 500 而不是映射成 4xx：出现 DataIntegrityViolationException 说明
     * 某条写入路径漏了校验，属于服务端 bug，语义上就是 500。之所以要单独 handler，
     * 是因为兜底 handler 只打 `log.error("Unhandled exception", e)`，而 Spring 包装后的
     * 异常栈里根因（"null value in column \"form_id\""）埋得很深。这里显式抽出
     * 最可能的根因消息，让这类漏网之鱼在日志里一眼可见。
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<Map<String, String>> handleDataIntegrity(DataIntegrityViolationException e) {
        Throwable root = e.getMostSpecificCause();
        log.error("数据库约束冲突（最可能原因: {}）: {}",
                root.getClass().getSimpleName(),
                root.getMessage(),
                e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("detail", "Internal Server Error"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleGeneric(Exception e) {
        log.error("Unhandled exception", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("detail", "Internal Server Error"));
    }
}
