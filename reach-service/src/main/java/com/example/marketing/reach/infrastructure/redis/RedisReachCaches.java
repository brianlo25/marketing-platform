package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.reach.domain.port.ReachCaches;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Redis implementation of {@link ReachCaches}; a Redis failure falls back to the loader.
 */
@Component
public class RedisReachCaches implements ReachCaches {

    static final Duration REPORT_TTL = Duration.ofSeconds(30);
    static final Duration SETTING_TTL = Duration.ofSeconds(60);
    private static final Logger log = LoggerFactory.getLogger(RedisReachCaches.class);

    private final StringRedisTemplate redis;

    public RedisReachCaches(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public String report(long taskId, Supplier<String> loader) {
        String key = RedisKeys.report(taskId);
        String cached = get(key);
        if (cached != null) {
            return cached;
        }
        String loaded = loader.get();
        put(key, loaded, REPORT_TTL);
        return loaded;
    }

    @Override
    public Optional<String> setting(String settingKey, Supplier<Optional<String>> loader) {
        String key = RedisKeys.setting(settingKey);
        String cached = get(key);
        if (cached != null) {
            return Optional.of(cached);
        }
        Optional<String> loaded = loader.get();
        loaded.ifPresent(value -> put(key, value, SETTING_TTL));
        return loaded;
    }

    @Override
    public void evictSetting(String settingKey) {
        try {
            redis.delete(RedisKeys.setting(settingKey));
        } catch (DataAccessException e) {
            log.warn("Cannot evict setting {}; it expires within {}", settingKey, SETTING_TTL, e);
        }
    }

    private String get(String key) {
        try {
            return redis.opsForValue().get(key);
        } catch (DataAccessException e) {
            log.warn("Cache read failed for {}: {}", key, e.toString());
            return null;
        }
    }

    private void put(String key, String value, Duration ttl) {
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (DataAccessException e) {
            log.warn("Cache write failed for {}: {}", key, e.toString());
        }
    }
}
