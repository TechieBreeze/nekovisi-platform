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
}
