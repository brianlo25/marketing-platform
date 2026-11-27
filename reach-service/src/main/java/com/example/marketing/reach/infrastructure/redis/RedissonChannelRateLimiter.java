package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.reach.domain.port.ChannelRateLimiter;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Duration;
import java.util.Map;
import org.redisson.api.RRateLimiter;
import org.redisson.api.RateType;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

/**
 * Cluster-wide channel rate limits with Redisson {@code RRateLimiter} (PRD 6.18; docs/design/05-redis-keys.md).
 * The limiter keys are resident (no TTL): they hold the configured rate.
 */
@Component
public class RedissonChannelRateLimiter implements ChannelRateLimiter {

    private static final Duration INTERVAL = Duration.ofSeconds(1);

    private final RedissonClient redisson;

    public RedissonChannelRateLimiter(RedissonClient redisson) {
        this.redisson = redisson;
    }

    @Override
    public boolean tryAcquire(Channel channel, int permits, Duration maxWait) {
        return limiter(channel).tryAcquire(permits, maxWait);
    }

    @Override
    public void apply(Map<Channel, Integer> ratesPerSecond) {
        ratesPerSecond.forEach((channel, rate) -> limiter(channel).setRate(RateType.OVERALL, rate, INTERVAL));
    }

    @Override
    public void initialize(Map<Channel, Integer> ratesPerSecond) {
        ratesPerSecond.forEach((channel, rate) -> limiter(channel).trySetRate(RateType.OVERALL, rate, INTERVAL));
    }

    private RRateLimiter limiter(Channel channel) {
        return redisson.getRateLimiter(RedisKeys.channelLimiter(channel));
    }
}
