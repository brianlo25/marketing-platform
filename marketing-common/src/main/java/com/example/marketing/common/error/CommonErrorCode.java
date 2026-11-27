package com.example.marketing.common.error;

/**
 * Platform-wide error codes (9xxxx), see docs/design/03-api.md section 6.
 */
public enum CommonErrorCode implements ErrorCode {

    BAD_REQUEST(90000, "Invalid request", 400),
    UNAUTHORIZED(90001, "Unauthorized", 401),
    FORBIDDEN(90002, "Forbidden", 403),
    NOT_FOUND(90003, "Resource not found", 404),
    METHOD_NOT_ALLOWED(90004, "Method not allowed", 405),
    TOO_MANY_REQUESTS(90005, "Too many requests", 429),
    VERSION_CONFLICT(90006, "Data has been modified, please reload", 409),
    DEPENDENCY_UNAVAILABLE(90007, "Dependent service unavailable", 503),
    IDEMPOTENCY_KEY_INVALID(90008, "Invalid Idempotency-Key", 400),
    IDEMPOTENT_REQUEST_PROCESSING(90009, "Request with the same Idempotency-Key is processing", 409),
    DLQ_MESSAGE_NOT_FOUND(90010, "Dead letter message not found", 404),
    DLQ_MESSAGE_ALREADY_HANDLED(90011, "Dead letter message already handled", 409),
    ES_INDEX_NOT_FOUND(90012, "Index does not belong to this service", 404),
    ES_REBUILD_RUNNING(90013, "A rebuild of this index is already running", 409),
    ES_REBUILD_JOB_NOT_FOUND(90014, "Rebuild job not found", 404),
    INTERNAL_ERROR(99999, "Internal server error", 500);

    private final int code;
    private final String defaultMessage;
    private final int httpStatus;

    CommonErrorCode(int code, String defaultMessage, int httpStatus) {
        this.code = code;
        this.defaultMessage = defaultMessage;
        this.httpStatus = httpStatus;
    }

    @Override
    public int code() {
        return code;
    }

    @Override
    public String defaultMessage() {
        return defaultMessage;
    }

    @Override
    public int httpStatus() {
        return httpStatus;
    }
}
