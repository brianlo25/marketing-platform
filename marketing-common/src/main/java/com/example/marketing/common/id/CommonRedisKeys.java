package com.example.marketing.common.id;

/**
 * Redis keys owned by marketing-common (docs/design/05-redis-keys.md section 5).
 */
public final class CommonRedisKeys {

    private CommonRedisKeys() {
    }

    /**
     * {@code mkt:common:worker:{service}:{workerId}} – Snowflake worker ID lease, TTL 60s.
     */
    public static String workerLease(String service, int workerId) {
        return "mkt:common:worker:" + service + ":" + workerId;
    }
}
