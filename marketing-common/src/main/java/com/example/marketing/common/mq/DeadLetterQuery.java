package com.example.marketing.common.mq;

import java.time.Instant;

/**
 * DLQ list filters; {@code null} means no filter.
 */
public record DeadLetterQuery(String consumerGroup, DeadLetterStatus status, Instant from, Instant to) {
}
