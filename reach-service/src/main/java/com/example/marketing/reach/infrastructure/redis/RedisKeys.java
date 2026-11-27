package com.example.marketing.reach.infrastructure.redis;

import com.example.marketing.reach.domain.template.Channel;

/**
 * All reach-service Redis keys (docs/design/05-redis-keys.md section 3).
 */
public final class RedisKeys {

    private static final String PREFIX = "mkt:reach:";

    private RedisKeys() {
    }

    /** STRING report JSON of a task, TTL 30 seconds. */
    public static String report(long taskId) {
        return PREFIX + "report:" + taskId;
    }

    /** STRING setting JSON, TTL 60 seconds; deleted when an admin changes the setting. */
    public static String setting(String settingKey) {
        return PREFIX + "settings:" + settingKey;
    }

    /** Redisson RRateLimiter of a channel (resident; rate updated with {@code setRate}). */
    public static String channelLimiter(Channel channel) {
        return PREFIX + "channel-limiter:" + channel.name();
    }

    /** HASH daily frequency counts ({@code TOTAL} and per channel), TTL 48 hours (PRD 6.12). */
    public static String frequency(long userId, String yyyyMMdd) {
        return PREFIX + "freq:" + userId + ":" + yyyyMMdd;
    }

    /** STRING event-task cooldown, TTL = cooldown (PRD 6.14 rule 2). */
    public static String cooldown(long taskId, long userId) {
        return PREFIX + "cooldown:" + taskId + ":" + userId;
    }

    /** STRING pending cart check, TTL = delay + 10 minutes (PRD 6.16.3). */
    public static String cartPending(long taskId, long userId) {
        return PREFIX + "cart-pending:" + taskId + ":" + userId;
    }

    /** STRING last paid time (epoch ms), TTL 25 hours. */
    public static String lastPaid(long userId) {
        return PREFIX + "last-paid:" + userId;
    }

    /** Redisson lock of a scheduled job. */
    public static String jobLock(String jobName) {
        return PREFIX + "lock:" + jobName;
    }

    /** Redisson lock of the shard creation of one execution. */
    public static String executionLock(long executionId) {
        return PREFIX + "lock:execution:" + executionId;
    }
}
