package com.example.marketing.audience.infrastructure.redis;

/**
 * All audience-service Redis keys (docs/design/05-redis-keys.md section 2).
 */
public final class RedisKeys {

    private static final String PREFIX = "mkt:audience:";

    private RedisKeys() {
    }

    /** HASH memberLevel / registerAt / totalOrderCount for eligibility, TTL 60 seconds. */
    public static String userBasic(long userId) {
        return PREFIX + "user-basic:" + userId;
    }

    /** STRING rule tree JSON of an immutable version, TTL 1 hour. */
    public static String rule(long audienceId, int versionNo) {
        return PREFIX + "rule:" + audienceId + ":" + versionNo;
    }

    /**
     * STRING {@code 1}/{@code 0} match result, TTL 60 seconds (PRD 6.9.6 rule 2).
     *
     * @param ref {@code v{versionNo}} or {@code s{snapshotId}}
     */
    public static String match(long audienceId, String ref, long userId) {
        return PREFIX + "match:" + audienceId + ":" + ref + ":" + userId;
    }

    /** Redisson lock of a scheduled job ({@code snapshot-scan-job}, {@code user-sync-job}, …). */
    public static String jobLock(String jobName) {
        return PREFIX + "lock:" + jobName;
    }

    /** Redisson lock of one snapshot computation. */
    public static String snapshotLock(long snapshotId) {
        return PREFIX + "lock:snapshot:" + snapshotId;
    }
}
