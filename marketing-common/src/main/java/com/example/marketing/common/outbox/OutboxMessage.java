package com.example.marketing.common.outbox;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code outbox_message} (docs/design/02-erd.md section 0.1).
 */
@Getter
@Setter
public class OutboxMessage {

    private Long id;
    private String topic;
    private String tag;
    private String msgKey;
    /** {@link OutboxPayload} as JSON: propagation headers plus the {@code MqEnvelope} body. */
    private String payload;
    private OutboxStatus status;
    private int retryCount;
    private Instant nextRetryAt;
    private Instant sentAt;
    private Instant createdAt;
}
