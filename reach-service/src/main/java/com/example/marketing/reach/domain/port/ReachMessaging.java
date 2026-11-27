package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.message.ReceiptType;
import java.time.Instant;

/**
 * Direct (non-outbox) RocketMQ sends of reach-service. Callers send only after their DB change has committed
 * (CLAUDE.md section 7); compensation jobs cover a send that fails after the commit (ADR-0003).
 */
public interface ReachMessaging {

    /** {@code MKT_REACH_DELAYED:SEND_RETRY} delivered at {@code deliverAt}. */
    void sendRetry(long messageId, int attempt, Instant deliverAt);

    /** {@code MKT_REACH_RECEIPT} for an open or click reported by the app. */
    void receipt(long messageId, ReceiptType type, Instant occurredAt);
}
