package com.example.marketing.common.error;

/**
 * Exception carrying a business {@link ErrorCode}; translated to {@code ApiResponse} by the web layer.
 */
public class BizException extends RuntimeException {

    private final transient ErrorCode errorCode;
    private final transient Object data;

    public BizException(ErrorCode errorCode) {
        this(errorCode, errorCode.defaultMessage(), null, null);
    }

    public BizException(ErrorCode errorCode, String message) {
        this(errorCode, message, null, null);
    }

    public BizException(ErrorCode errorCode, String message, Object data) {
        this(errorCode, message, data, null);
    }

    public BizException(ErrorCode errorCode, String message, Object data, Throwable cause) {
        super(message == null ? errorCode.defaultMessage() : message, cause);
        this.errorCode = errorCode;
        this.data = data;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    /**
     * Optional structured detail, e.g. a list of {@link FieldViolation}.
     */
    public Object getData() {
        return data;
    }
}
