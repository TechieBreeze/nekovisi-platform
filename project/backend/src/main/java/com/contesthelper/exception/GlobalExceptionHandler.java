package com.contesthelper.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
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

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> handleGeneric(Exception e) {
        log.error("Unhandled exception", e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("detail", "Internal Server Error"));
    }
}
