package com.example.marketing.mock.channel;

import java.math.BigDecimal;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/**
 * Row of {@code mock_channel_config}.
 */
@Getter
@Setter
public class ChannelConfig {

    private String channel;
    private int latencyMs;
    private BigDecimal failureRate;
    private BigDecimal deliveryFailureRate;
    private int qpsLimit;
    private int receiptMaxDelayMs;
    private Instant updatedAt;
}
