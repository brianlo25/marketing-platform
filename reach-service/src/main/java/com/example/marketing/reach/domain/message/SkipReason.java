package com.example.marketing.reach.domain.message;

/**
 * Why a message was not sent (PRD 6.11; {@code TASK_CANCELLED} from design README C6).
 */
public enum SkipReason {
    FREQ_CAPPED,
    QUIET_HOURS,
    DUPLICATE,
    UNSUBSCRIBED,
    NO_CONTACT,
    EXPIRED,
    MISSING_VARIABLE,
    AUDIENCE_MISMATCH,
    TASK_CANCELLED
}
