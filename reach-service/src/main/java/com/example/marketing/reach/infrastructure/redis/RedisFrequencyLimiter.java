package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.common.time.BusinessClock;
import com.example.marketing.reach.domain.port.FrequencyLimiter;
import com.example.marketing.reach.domain.setting.FrequencyCap;
import com.example.marketing.reach.domain.template.Channel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Frequency counts in a Redis hash per user and business day, changed only by Lua scripts
 * ({@code lua/freq-acquire.lua}, {@code lua/freq-release.lua}); keys expire after 48 hours. Message markers are
 * stored as {@code m:<dedupKey>} fields of the same hash.
 */
@Component
public class RedisFrequencyLimiter implements FrequencyLimiter {

    static final Duration TTL = Duration.ofHours(48);
    static final String TOTAL = "TOTAL";
    static final String MARKER_PREFIX = "m:";
    /** Commands per pipeline: the whole reply must arrive within one command timeout (500 ms). */
    static final int PIPELINE_SIZE = 100;
    private static final Logger log = LoggerFactory.getLogger(RedisFrequencyLimiter.class);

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
    public Result acquire(long userId, Channel channel, LocalDate bizDate, FrequencyCap cap, String marker) {
        String result = redis.execute(acquire, List.of(RedisKeys.frequency(userId, BusinessClock.dateKey(bizDate))),
                channel.name(), Integer.toString(cap.global()), Integer.toString(cap.cap(channel)),
                channel.countsTowardGlobalCap() ? "1" : "0", Long.toString(TTL.toSeconds()), marker(marker));
        return Result.valueOf(result);
    }

    /**
     * The same script per user, pipelined in groups of {@link #PIPELINE_SIZE} (each key stays atomic and the keys
     * need not share a slot). A group that fails (e.g. its reply times out) is checked again one by one: with
     * markers a message counted by the failed group is not counted twice.
     */
    @Override
    public Map<Long, Result> acquireAll(Map<Long, String> markers, Channel channel, LocalDate bizDate,
                                        FrequencyCap cap) {
        Map<Long, Result> results = new HashMap<>(markers.size() * 2);
        List<Map.Entry<Long, String>> entries = new ArrayList<>(markers.entrySet());
        for (int from = 0; from < entries.size(); from += PIPELINE_SIZE) {
            List<Map.Entry<Long, String>> group = entries.subList(from, Math.min(from + PIPELINE_SIZE,
                    entries.size()));
            try {
                results.putAll(pipelined(group, channel, bizDate, cap));
            } catch (DataAccessException e) {
                log.warn("Frequency pipeline of {} users failed, checking them one by one: {}", group.size(),
                        e.toString());
                for (Map.Entry<Long, String> entry : group) {
                    results.put(entry.getKey(), acquire(entry.getKey(), channel, bizDate, cap, entry.getValue()));
                }
            }
        }
        return results;
    }

    private Map<Long, Result> pipelined(List<Map.Entry<Long, String>> group, Channel channel, LocalDate bizDate,
                                        FrequencyCap cap) {
        String date = BusinessClock.dateKey(bizDate);
        byte[] script = acquire.getScriptAsString().getBytes(StandardCharsets.UTF_8);
        byte[][] args = {
            bytes(channel.name()), bytes(Integer.toString(cap.global())), bytes(Integer.toString(cap.cap(channel))),
            bytes(channel.countsTowardGlobalCap() ? "1" : "0"), bytes(Long.toString(TTL.toSeconds()))};
        List<Object> raw = redis.executePipelined((RedisCallback<Object>) connection -> {
            for (Map.Entry<Long, String> entry : group) {
                byte[][] keysAndArgs = new byte[2 + args.length][];
                keysAndArgs[0] = bytes(RedisKeys.frequency(entry.getKey(), date));
                System.arraycopy(args, 0, keysAndArgs, 1, args.length);
                keysAndArgs[keysAndArgs.length - 1] = bytes(marker(entry.getValue()));
                connection.scriptingCommands().eval(script, ReturnType.VALUE, 1, keysAndArgs);
            }
            return null;
        });
        Map<Long, Result> results = new HashMap<>(group.size() * 2);
        for (int i = 0; i < group.size(); i++) {
            Object value = raw.get(i);
            String text = value instanceof byte[] b ? new String(b, StandardCharsets.UTF_8) : String.valueOf(value);
            results.put(group.get(i).getKey(), Result.valueOf(text));
        }
        return results;
    }

    @Override
    public void release(long userId, Channel channel, LocalDate bizDate, String marker) {
        redis.execute(release, List.of(RedisKeys.frequency(userId, BusinessClock.dateKey(bizDate))), channel.name(),
                channel.countsTowardGlobalCap() ? "1" : "0", marker(marker));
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
        raw.forEach((field, value) -> {
            if (!field.toString().startsWith(MARKER_PREFIX)) {
                counts.put(field.toString(), Integer.parseInt(value.toString()));
            }
        });
        return counts;
    }

    private static String marker(String marker) {
        return marker == null ? "" : marker;
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
