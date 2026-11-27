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

    /** Redisson lock of a scheduled job. */
    public static String jobLock(String jobName) {
        return PREFIX + "lock:" + jobName;
    }

    /** Redisson lock of the shard creation of one execution. */
    public static String executionLock(long executionId) {
        return PREFIX + "lock:execution:" + executionId;
    }
}
