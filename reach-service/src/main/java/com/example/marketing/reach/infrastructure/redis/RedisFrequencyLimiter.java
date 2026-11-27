package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.domain.port.FrequencyLimiter;
import com.example.marketing.reach.domain.setting.FrequencyCap;
import com.example.marketing.reach.domain.template.Channel;
import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Frequency counts in a Redis hash per user and business day, changed only by Lua scripts
 * ({@code lua/freq-acquire.lua}, {@code lua/freq-release.lua}); keys expire after 48 hours.
 */
@Component
public class RedisFrequencyLimiter implements FrequencyLimiter {

    static final Duration TTL = Duration.ofHours(48);
    static final String TOTAL = "TOTAL";

    private final StringRedisTemplate redis;
    private final DefaultRedisScript<String> acquire;
    private final DefaultRedisScript<Long> release;

    public RedisFrequencyLimiter(StringRedisTemplate redis) {
        this.redis = redis;
        this.acquire = new DefaultRedisScript<>();
        this.acquire.setLocation(new ClassPathResource("lua/freq-acquire.lua"));
        this.acquire.setResultType(String.class);
        this.release = new DefaultRedisScript<>();
        this.release.setLocation(new ClassPathResource("lua/freq-release.lua"));
        this.release.setResultType(Long.class);
    }

    @Override
    public Result acquire(long userId, Channel channel, LocalDate bizDate, FrequencyCap cap) {
        String result = redis.execute(acquire, List.of(RedisKeys.frequency(userId, BusinessClock.dateKey(bizDate))),
                channel.name(), Integer.toString(cap.global()), Integer.toString(cap.cap(channel)),
                channel.countsTowardGlobalCap() ? "1" : "0", Long.toString(TTL.toSeconds()));
        return Result.valueOf(result);
    }

    @Override
    public void release(long userId, Channel channel, LocalDate bizDate) {
        redis.execute(release, List.of(RedisKeys.frequency(userId, BusinessClock.dateKey(bizDate))), channel.name(),
                channel.countsTowardGlobalCap() ? "1" : "0");
    }

    @Override
    public Map<String, Integer> counts(long userId, LocalDate bizDate) {
        Map<Object, Object> raw = redis.opsForHash().entries(RedisKeys.frequency(userId,
                BusinessClock.dateKey(bizDate)));
        Map<String, Integer> counts = new LinkedHashMap<>();
        counts.put(TOTAL, 0);
        for (Channel channel : Channel.values()) {
            counts.put(channel.name(), 0);
        }
        raw.forEach((field, value) -> counts.put(field.toString(), Integer.parseInt(value.toString())));
        return counts;
    }
}
