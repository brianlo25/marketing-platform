package com.example.marketing.reach.domain;

import com.example.marketing.common.error.ErrorCode;

/**
 * reach-service error codes (3xxxx), see docs/design/03-api.md section 6.2.
 */
public enum ReachErrorCode implements ErrorCode {

    TEMPLATE_NOT_FOUND(30001, "Template not found", 404),
    TEMPLATE_VARIABLE_INVALID(30002, "Template variable syntax or name is invalid", 400),
    TEMPLATE_CONTENT_TOO_LONG(30003, "Template exceeds the channel length limit", 400),
    TEMPLATE_IN_USE(30004, "Template is used by an unfinished task", 409),
    TEMPLATE_INVALID(30005, "Template is invalid", 400),
    TASK_NOT_FOUND(30010, "Task not found", 404),
    TASK_STATUS_INVALID(30011, "Operation not allowed in the current task status", 409),
    SCHEDULE_TIME_INVALID(30012, "Schedule time must be at least 1 minute from now", 400),
    TASK_CONFIG_INVALID(30013, "Task configuration is invalid", 400),
    CHANNEL_TEMPLATE_MISMATCH(30014, "Template channel differs from the task channel", 400),
    GOAL_CAMPAIGN_INVALID(30015, "Conversion goal campaign does not exist", 400),
    AUDIENCE_INVALID(30016, "Audience cannot be used", 400),
    MESSAGE_NOT_FOUND(30020, "Message not found", 404),
    SETTING_INVALID(30030, "Setting is invalid", 400),
    DEPENDENCY_UNAVAILABLE(30040, "A dependent service is unavailable; retry later", 503);

    private final int code;
    private final String defaultMessage;
    private final int httpStatus;

    ReachErrorCode(int code, String defaultMessage, int httpStatus) {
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
