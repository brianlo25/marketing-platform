package com.example.marketing.common.outbox;

/**
 * Outbox record status: {@code NEW → SENT}, or {@code FAILED} after too many send failures.
 */
public enum OutboxStatus {
    NEW,
    SENT,
    FAILED
}
