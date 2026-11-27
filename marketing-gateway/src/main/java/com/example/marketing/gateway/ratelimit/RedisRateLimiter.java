package com.example.marketing.gateway.ratelimit;

import com.example.marketing.gateway.config.GatewayProperties.KeyType;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Mono;

/**
 * Fixed one-second windows in Redis, shared by every gateway replica (docs/design/05-redis-keys.md section 4):
 * {@code mkt:gateway:rate:{rule}:{ip|user|admin}:{value}:{epochSecond}}, 2-second TTL. Redis failures let the
 * request through (counted in {@code mkt_gateway_rate_limit_errors_total}): the services keep their own limits.
 */
public class RedisRateLimiter {

    static final Duration TIMEOUT = Duration.ofMillis(200);
    private static final RedisScript<Long> INCREMENT = RedisScript.of("""
            local count = redis.call('INCR', KEYS[1])
            if count == 1 then
              redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return count
            """, Long.class);
    private static final Logger log = LoggerFactory.getLogger(RedisRateLimiter.class);

    private final ReactiveStringRedisTemplate redis;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    public RedisRateLimiter(ReactiveStringRedisTemplate redis, MeterRegistry meterRegistry, Clock clock) {
        this.redis = redis;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    public static String key(String rule, KeyType type, String value, long epochSecond) {
        return "mkt:gateway:rate:" + rule + ":" + type.name().toLowerCase() + ":" + value + ":" + epochSecond;
    }

    /**
     * @return whether the request is within {@code permitsPerSecond} for this second
     */
    public Mono<Boolean> tryAcquire(String rule, KeyType type, String value, int permitsPerSecond) {
        String key = key(rule, type, value, clock.instant().getEpochSecond());
        return redis.execute(INCREMENT, List.of(key), List.of("2"))
                .next()
                .timeout(TIMEOUT)
                .map(count -> {
                    boolean allowed = count <= permitsPerSecond;
                    if (!allowed) {
                        meterRegistry.counter("mkt_gateway_rate_limited_total", "rule", rule).increment();
                    }
                    return allowed;
                })
                .onErrorResume(e -> {
                    log.warn("Rate limit {} unavailable, letting the request through: {}", rule, e.toString());
                    meterRegistry.counter("mkt_gateway_rate_limit_errors_total", "rule", rule).increment();
                    return Mono.just(true);
                })
                .defaultIfEmpty(true);
    }
}
