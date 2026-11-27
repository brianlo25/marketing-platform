package com.example.marketing.campaign.infrastructure.redis;

/**
 * All campaign-service Redis keys (docs/design/05-redis-keys.md section 1). {@code {campaignId}} is a literal
 * hash tag so every key of one campaign lands in the same cluster slot for Lua scripts.
 */
public final class RedisKeys {

    private static final String PREFIX = "mkt:campaign:";

    private RedisKeys() {
    }

    /** HASH, TTL endAt + 7 days. */
    public static String meta(long campaignId) {
        return PREFIX + "meta:{" + campaignId + "}";
    }

    /** STRING remaining stock, TTL endAt + 7 days. */
    public static String stock(long campaignId, long prizeId) {
        return PREFIX + "stock:{" + campaignId + "}:" + prizeId;
    }

    /** STRING remaining budget in cents, TTL endAt + 7 days; absent when the campaign has no budget. */
    public static String budget(long campaignId) {
        return PREFIX + "budget:{" + campaignId + "}";
    }

    /** Redisson lock of a scheduled job, e.g. {@code status-job}. */
    public static String jobLock(String jobName) {
        return PREFIX + "lock:" + jobName;
    }
}
