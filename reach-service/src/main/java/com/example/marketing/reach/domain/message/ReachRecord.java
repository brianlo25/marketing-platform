package com.example.marketing.reach.domain.message;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Instant;

/**
 * One message as listed by the detail queries (PRD RCH-011, RCH-027); no contact data.
 */
public record ReachRecord(Long messageId, Long taskId, Long executionId, Long userId, Channel channel,
                          MessageStatus status, SkipReason skipReason, String failReason, Instant planSendAt,
                          Instant sentAt, Instant deliveredAt, Instant openedAt, Instant clickedAt,
                          Instant createdAt) {

    public static ReachRecord of(ReachMessage m) {
        return new ReachRecord(m.getId(), m.getTaskId(), m.getExecutionId(), m.getUserId(), m.getChannel(),
                m.getStatus(), m.getSkipReason(), m.getFailReason(), m.getPlanSendAt(), m.getSentAt(),
                m.getDeliveredAt(), m.getOpenedAt(), m.getClickedAt(), m.getCreatedAt());
    }
}
