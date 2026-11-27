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
}
