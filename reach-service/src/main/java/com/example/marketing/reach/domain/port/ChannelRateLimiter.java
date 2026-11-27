package com.example.marketing.reach.domain.port;

import com.example.marketing.reach.domain.template.Channel;
import java.time.Duration;
import java.util.Map;

/**
 * Cluster-wide send rate per channel (PRD RCH-008, 6.18), shared by every replica.
 */
public interface ChannelRateLimiter {

    /**
     * Waits at most {@code maxWait} for {@code permits} permits.
     *
     * @return {@code false} if they were not available in time
     */
    boolean tryAcquire(Channel channel, int permits, Duration maxWait);

    /** Applies new rates (permits per second). */
    void apply(Map<Channel, Integer> ratesPerSecond);

    /** Applies the rates only where none is set yet (start-up). */
    void initialize(Map<Channel, Integer> ratesPerSecond);
}
