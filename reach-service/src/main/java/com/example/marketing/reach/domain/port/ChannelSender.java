package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.template.Channel;

/**
 * External channel providers (mock-service), each call with a 3 s timeout and a circuit breaker per channel
 * (PRD 6.18).
 */
public interface ChannelSender {

    SendResult send(Channel channel, Outgoing message);

    record Outgoing(long messageId, String recipient, String title, String content, String link) {
    }

    sealed interface SendResult {
    }

    /** Accepted; the delivery receipt follows. */
    record Accepted(String providerMsgId) implements SendResult {
    }

    /** Permanent error (invalid recipient, content too long): FAILED without retry. */
    record Rejected(String reason) implements SendResult {
    }

    /** Timeout, provider rate limit or 5xx: retried with backoff. */
    record Retryable(String reason) implements SendResult {
    }

    /** Circuit open: postponed without using a retry (PRD 6.18 rule 3). */
    record CircuitOpen(String reason) implements SendResult {
    }
}
