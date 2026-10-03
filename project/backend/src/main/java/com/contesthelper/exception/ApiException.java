package com.contesthelper.exception;

import lombok.Getter;

/**
 * API 业务异常 — 对应 FastAPI 的 HTTPException。
 * 错误响应体保持兼容：{"detail": "..."}
 */
@Getter
public class ApiException extends RuntimeException {

    private final int statusCode;

    public ApiException(int statusCode, String detail) {
        super(detail);
        this.statusCode = statusCode;
    }

    public static ApiException notFound(String detail) {
        return new ApiException(404, detail);
    }

    public static ApiException badRequest(String detail) {
        return new ApiException(400, detail);
    }

    public static ApiException conflict(String detail) {
        return new ApiException(409, detail);
    }

    public static ApiException unauthorized(String detail) {
        return new ApiException(401, detail);
    }

    /**
     * 上游 OJ 不可用时的 502。
     *
     * <p>刻意**不**把 {@code e.getMessage()} 放进响应体：宽泛 catch 到的 IOException 消息形如
     * {@code Connection refused: /127.0.0.1:8080} 或 {@code HTTP 401 from https://internal-judge.corp/...}，
     * 经 GlobalExceptionHandler 原样返回给客户端就等于泄露内网地址与内部主机名。
     * 完整信息只进服务端日志。
     */
    public static ApiException badGateway(Exception e, org.slf4j.Logger log) {
        log.warn("OJ 远程调用失败，转 502: {}", e.toString(), e);
        return new ApiException(502, "OJ 服务不可用，请检查网络与 OJ 配置后重试");
    }
}
