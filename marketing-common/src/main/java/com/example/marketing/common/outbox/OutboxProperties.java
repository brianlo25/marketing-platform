package com.example.marketing.common.outbox;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code mkt.outbox.*} settings (ADR-0001, docs/design/04-mq.md section 6). Disabled unless a service turns it on
 * and has the {@code outbox_message} table.
 *
 * @param enabled      whether the outbox writer and relay are created
 * @param initialDelay how long a new record waits before the scanner may pick it up; the after-commit send
 *                     normally handles it first
 * @param scanInterval delay between scans for due records
 * @param batchSize    records per scan
 * @param lease        claim lease while a relay sends a record
 * @param maxRetries   failed attempts before a record becomes {@code FAILED}
 * @param maxBackoff   upper bound of the exponential retry delay
 * @param sendTimeout  RocketMQ send timeout
 * @param retention    how long {@code SENT} records are kept
 */
@ConfigurationProperties("mkt.outbox")
public record OutboxProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("3s") Duration initialDelay,
        @DefaultValue("1s") Duration scanInterval,
        @DefaultValue("200") int batchSize,
        @DefaultValue("30s") Duration lease,
        @DefaultValue("10") int maxRetries,
        @DefaultValue("60s") Duration maxBackoff,
        @DefaultValue("3s") Duration sendTimeout,
        @DefaultValue("3d") Duration retention) {
}
