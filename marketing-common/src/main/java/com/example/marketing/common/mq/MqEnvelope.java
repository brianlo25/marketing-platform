package com.example.marketing.common.mq;

import java.time.Instant;

/**
 * Body of every RocketMQ message (docs/design/04-mq.md section 4.1). Trace context travels in the
 * {@code traceparent} user property, not in the body.
 *
 * @param eventId       globally unique event id (Snowflake; the outbox record id for outbox events)
 * @param eventType     business event type, e.g. {@code CAMPAIGN_STATUS_CHANGED}
 * @param occurredAt    when the business event happened
 * @param source        producing service, e.g. {@code campaign-service}
 * @param schemaVersion payload schema version; bumped only for breaking changes
 * @param payload       event-specific payload record
 */
public record MqEnvelope<T>(Long eventId, String eventType, Instant occurredAt, String source, int schemaVersion,
                            T payload) {

    public static final int CURRENT_SCHEMA_VERSION = 1;
}
