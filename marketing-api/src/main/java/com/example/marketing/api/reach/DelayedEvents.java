package com.example.marketing.api.reach;

import java.time.Instant;

/**
 * Payloads of {@code MKT_REACH_DELAYED} besides {@link SendRetryEvent} (docs/design/04-mq.md section 4.2).
 */
public final class DelayedEvents {

    public static final String DEFERRED_SEND = "DEFERRED_SEND";
    public static final String CART_CHECK = "CART_CHECK";

    private DelayedEvents() {
    }

    /** Quiet-hour deferral is over. Keys: {@code messageId}. */
    public record DeferredSend(Long messageId) {
    }

    /** CART_ADD + N minutes: check whether the user paid. Keys: {@code {taskId}:{userId}:{cartAddAt}}. */
    public record CartCheck(Long taskId, Long userId, Instant cartAddAt, String skuId) {
    }
}
