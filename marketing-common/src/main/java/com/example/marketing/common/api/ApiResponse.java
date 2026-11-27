package com.example.marketing.common.api;

import com.example.marketing.common.error.ErrorCode;
import com.example.marketing.common.trace.TraceIds;
import com.fasterxml.jackson.annotation.JsonIgnore;

/**
 * Unified response envelope for every HTTP API: {@code code = 0} means success.
 */
public record ApiResponse<T>(int code, String message, T data, String traceId) {

    public static final int SUCCESS_CODE = 0;
    public static final String SUCCESS_MESSAGE = "OK";

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(SUCCESS_CODE, SUCCESS_MESSAGE, data, TraceIds.current());
    }

    public static ApiResponse<Void> ok() {
        return ok(null);
    }

    public static <T> ApiResponse<T> error(ErrorCode errorCode, String message, T data) {
        String resolved = message == null || message.isBlank() ? errorCode.defaultMessage() : message;
        return new ApiResponse<>(errorCode.code(), resolved, data, TraceIds.current());
    }

    public static ApiResponse<Void> error(ErrorCode errorCode) {
        return error(errorCode, null, null);
    }

    @JsonIgnore
    public boolean isSuccess() {
        return code == SUCCESS_CODE;
    }
}
