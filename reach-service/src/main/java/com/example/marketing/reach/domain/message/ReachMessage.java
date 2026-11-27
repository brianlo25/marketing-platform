package com.example.marketing.reach.domain.message;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;
import lombok.Builder;
import lombok.Getter;

/**
 * One message to one user (docs/design/02-erd.md section 3.5). The rendered content is stored: in-app messages
 * are read from it, other channels keep it for audit and retries.
 */
@Getter
@Builder(toBuilder = true)
public class ReachMessage {

    private final Long id;
    private final Long taskId;
    private final Long executionId;
    private final String dedupKey;
    private final Long userId;
    private final Channel channel;
    private final MessageStatus status;
    private final SkipReason skipReason;
    private final String failReason;
    private final String title;
    private final String content;
    private final String link;
    private final Instant planSendAt;
    private final Instant expireAt;
    private final Instant deferredUntil;
    private final boolean freqCounted;
    private final java.time.LocalDate freqBizDate;
    private final boolean converted;
    private final int retryCount;
    private final Instant nextRetryAt;
    private final String providerMsgId;
    private final Instant sentAt;
    private final Instant deliveredAt;
    private final Instant openedAt;
    private final Instant clickedAt;
    private final Instant readAt;
    private final Instant createdAt;
    private final Instant updatedAt;

    /** {@code B:{executionId}:{userId}}: one message per user and execution (PRD 6.14 rule 1). */
    public static String batchDedupKey(long executionId, long userId) {
        return "B:" + executionId + ":" + userId;
    }

    public boolean expired(Instant now) {
        return !now.isBefore(expireAt);
    }
}
