package com.example.marketing.common.outbox;

/**
 * Delivers one outbox record to the broker. Throws on failure; the relay then schedules a retry.
 */
public interface OutboxSender {

    void send(OutboxMessage message, OutboxPayload payload) throws Exception;
}
