package com.example.marketing.audience.domain;

import com.example.marketing.common.error.ErrorCode;

/**
 * audience-service error codes (2xxxx), see docs/design/03-api.md section 6.2.
 */
public enum AudienceErrorCode implements ErrorCode {

    TAG_NOT_FOUND(20001, "Tag not found", 404),
    TAG_CODE_DUPLICATED(20002, "Tag code already exists", 409),
    RULE_TREE_INVALID(20003, "Rule tree is invalid", 400),
    BUILTIN_TAG_IMMUTABLE(20004, "Built-in tags can only change name and description", 409),
    TAG_VALUE_INVALID(20005, "Tag value does not match the tag type", 400),
    AUDIENCE_NOT_FOUND(20010, "Audience not found", 404),
    AUDIENCE_DISABLED(20011, "Audience is disabled", 409),
    AUDIENCE_REFERENCED(20012, "Audience is referenced and cannot be deleted", 409),
    AUDIENCE_VERSION_NOT_FOUND(20013, "Audience version not found", 404),
    AUDIENCE_TYPE_MISMATCH(20014, "Operation not available for this audience type", 409),
    SNAPSHOT_NOT_FOUND(20020, "Snapshot not found", 404),
    SNAPSHOT_NOT_READY(20021, "No completed snapshot", 409),
    SNAPSHOT_SIZE_EXCEEDED(20022, "Snapshot exceeds the size limit", 409),
    IMPORT_FILE_INVALID(20030, "Import file is invalid", 400),
    BATCH_SIZE_EXCEEDED(20031, "Batch size exceeded", 400),
    SYNC_JOB_RUNNING(20040, "A user sync job is already running", 409);

    private final int code;
    private final String defaultMessage;
    private final int httpStatus;

    AudienceErrorCode(int code, String defaultMessage, int httpStatus) {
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
