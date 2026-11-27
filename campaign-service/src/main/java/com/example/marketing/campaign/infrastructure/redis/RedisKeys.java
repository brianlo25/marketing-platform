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

    /** HASH userId → participations, TTL endAt + 7 days. */
    public static String userTotal(long campaignId) {
        return PREFIX + "user-total:{" + campaignId + "}";
    }

    /** HASH userId → participations on the business day ({@code yyyyMMdd}), TTL 48 hours. */
    public static String userDaily(long campaignId, String dateKey) {
        return PREFIX + "user-daily:{" + campaignId + "}:" + dateKey;
    }

    /** HASH participationId → deduction entry until persisted (ADR-0002). */
    public static String journal(long campaignId) {
        return PREFIX + "journal:{" + campaignId + "}";
    }

    /** ZSET participationId by deduction time, for reconciliation scans. */
    public static String journalIndex(long campaignId) {
        return PREFIX + "journal-idx:{" + campaignId + "}";
    }

    /** STRING {@code PROCESSING} or the stored outcome, TTL 24 hours. */
    public static String idempotency(long userId, String key) {
        return PREFIX + "idem:" + userId + ":" + key;
    }

    /** STRING request count of one second, TTL 2 seconds. */
    public static String rate(long campaignId, long userId, long epochSecond) {
        return PREFIX + "rate:" + campaignId + ":" + userId + ":" + epochSecond;
    }

    /** STRING campaignId holding the user's slot in a mutex group, TTL 366 days. */
    public static String mutex(String group, long userId) {
        return PREFIX + "mutex:" + group + ":" + userId;
    }

    /** ZSET value → expiry epoch ms (permanent = +inf); resident. */
    public static String blacklist(String type) {
        return PREFIX + "blacklist:" + type;
    }

    /** Staging key for rebuilding {@link #blacklist}, TTL 5 minutes. */
    public static String blacklistStaging(String type) {
        return PREFIX + "blacklist-tmp:" + type;
    }

    /** Redisson lock of a scheduled job, e.g. {@code status-job}. */
    public static String jobLock(String jobName) {
        return PREFIX + "lock:" + jobName;
    }

    /** Redisson lock of one campaign's reconciliation (scheduled and manual runs exclude each other). */
    public static String reconcileLock(long campaignId) {
        return PREFIX + "lock:reconcile:" + campaignId;
    }
}
