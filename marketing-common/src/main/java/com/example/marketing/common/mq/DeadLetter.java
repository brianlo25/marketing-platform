package com.example.marketing.common.mq;

import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code mq_dead_letter} (docs/design/02-erd.md section 0.1).
 */
@Getter
@Setter
public class DeadLetter {

    private Long id;
    private String consumerGroup;
    private String topic;
    private String tag;
    private String msgId;
    private String msgKey;
    private String payload;
    private String errorMessage;
    private int reconsumeTimes;
    private DeadLetterStatus status;
    private Instant resentAt;
    private String resentBy;
    private Instant createdAt;
    private Instant updatedAt;
    private int version;
}
