package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.reach.domain.port.EventState;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link EventState}; every key has a TTL.
 */
@Component
public class RedisEventState implements EventState {

    static final Duration LAST_PAID_TTL = Duration.ofHours(25);
    /** SET the value when it is larger than the stored one, and refresh the TTL. */
    private static final DefaultRedisScript<Long> SET_MAX = new DefaultRedisScript<>(
            "local current = tonumber(redis.call('GET', KEYS[1]) or '0') "
                    + "if tonumber(ARGV[1]) > current then redis.call('SET', KEYS[1], ARGV[1]) end "
                    + "redis.call('PEXPIRE', KEYS[1], ARGV[2]) return 1", Long.class);

    private final StringRedisTemplate redis;

    public RedisEventState(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public boolean markCartPending(long taskId, long userId, Instant cartAddAt, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(RedisKeys.cartPending(taskId, userId),
                Long.toString(cartAddAt.toEpochMilli()), ttl));
    }

    @Override
    public void clearCartPending(long taskId, long userId) {
        redis.delete(RedisKeys.cartPending(taskId, userId));
    }

    @Override
    public void recordPaid(long userId, Instant paidAt) {
        redis.execute(SET_MAX, List.of(RedisKeys.lastPaid(userId)), Long.toString(paidAt.toEpochMilli()),
                Long.toString(LAST_PAID_TTL.toMillis()));
    }

    @Override
    public Optional<Instant> lastPaid(long userId) {
        String value = redis.opsForValue().get(RedisKeys.lastPaid(userId));
        return value == null ? Optional.empty() : Optional.of(Instant.ofEpochMilli(Long.parseLong(value)));
    }

    @Override
    public boolean startCooldown(long taskId, long userId, Duration cooldown, String owner) {
        String key = RedisKeys.cooldown(taskId, userId);
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key, owner, cooldown))) {
            return true;
        }
        return owner.equals(redis.opsForValue().get(key));
    }

    @Override
    public void clearCooldown(long taskId, long userId) {
        redis.delete(RedisKeys.cooldown(taskId, userId));
    }
}
