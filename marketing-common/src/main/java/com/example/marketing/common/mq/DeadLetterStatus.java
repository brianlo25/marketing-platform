package com.example.marketing.common.mq;

/**
 * DLQ record status: {@code NEW → RESENT / IGNORED}.
 */
public enum DeadLetterStatus {
    NEW,
    RESENT,
    IGNORED
}
